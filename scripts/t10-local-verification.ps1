# Retained synthetic fixtures only on the already authorized local V2 target. No database creation/reset/restore.
param([ValidateSet('Check','Test','Sandbox')][string]$Action='Test')
$ErrorActionPreference='Stop'
$taskRoot=[IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
Set-Location -LiteralPath $taskRoot
$mapping=@(& docker port redhope-mysql-test)
if($LASTEXITCODE -ne 0 -or $mapping.Count -ne 1 -or $mapping[0].Trim() -ne '3306/tcp -> 127.0.0.1:13306') { throw 'Loopback-only local Docker mapping was not verified.' }
$checks=@('SELECT COUNT(*) FROM information_schema.schemata WHERE SCHEMA_NAME=''redhope_V2_test''; SELECT COUNT(*) FROM information_schema.processlist WHERE DB=''redhope_V2_test'' AND ID<>CONNECTION_ID(); SELECT COUNT(*) FROM redhope_V2_test.flyway_schema_history WHERE success=0;' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
if($LASTEXITCODE -ne 0 -or $checks.Count -ne 3 -or $checks[0].Trim() -ne '1' -or $checks[1].Trim() -ne '0' -or $checks[2].Trim() -ne '0') { throw 'Existing authorized V2 target, zero other connections and successful migration history are required.' }
if($Action -eq 'Check') { Write-Output 'Authorized V2 target, loopback mapping and zero other target connections confirmed; no writes.';return }
foreach($config in @('.mvn/maven.config','.mvn/jvm.config','.mvn/extensions.xml')) { if(Test-Path -LiteralPath $config) { throw 'Project Maven configuration requires review.' } }
# Preserve the complete pre-migration schema/data/history with private container permissions. Never restore over retained data.
& docker exec redhope-mysql-test sh -c 'set -eu; umask 077; export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; backup=$(mktemp /tmp/redhope-t10-before-test-XXXXXXXX.sql); mysqldump -uroot --single-transaction --no-tablespaces --skip-lock-tables --set-gtid-purged=OFF redhope_V2_test > "$backup"; test -s "$backup"; sha256sum "$backup"'
if($LASTEXITCODE -ne 0) { throw 'Protected local backup failed. No migration or tests started.' }
Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|V2_|DB_|MAIL_|REDHOPE_|SERVER_|LOGGING_|FLYWAY_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$|JAVA_OPTS$|CLASSPATH$|DEBUG$)' } | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name,$null,'Process') }
$secretLines=@(& docker exec redhope-mysql-test printenv MYSQL_ROOT_PASSWORD)
if($LASTEXITCODE -ne 0 -or $secretLines.Count -ne 1 -or [string]::IsNullOrWhiteSpace($secretLines[0])) { throw 'Local Docker credential unavailable.' }
$env:V2_DATABASE_PASSWORD=$secretLines[0]
$env:V2_DATABASE_USER='root'
$env:V2_DATABASE_URL='jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true'
$env:SPRING_CONFIG_LOCATION='classpath:/application.yml,classpath:/application-v2.yml'
$env:SPRING_PROFILES_ACTIVE='v2'
$env:SPRING_FLYWAY_ENABLED='true'
$env:SPRING_SQL_INIT_MODE='never'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO='validate'
$env:SPRING_MAIL_HOST='sandbox.smtp.mailtrap.io'
$env:SPRING_MAIL_PORT='2525'
$env:SPRING_MAIL_USERNAME='unused-sandbox-placeholder'
$env:SPRING_MAIL_PASSWORD='unused-sandbox-placeholder'
$env:SPRING_MAIL_FROM_ADDRESS='synthetic@example.test'
$env:DB_PASSWORD='unused-local-placeholder'
$env:MAIL_PASSWORD='unused-sandbox-placeholder'
$env:REDHOPE_NOTIFICATIONS_WORKER_ENABLED='false'
$env:REDHOPE_PUBLIC_BASE_URL='http://127.0.0.1:18081'
$env:LOGGING_LEVEL_ORG_HIBERNATE_SQL='OFF'
$env:LOGGING_LEVEL_ORG_HIBERNATE_TYPE_DESCRIPTOR_SQL_BASICBINDER='OFF'
$env:SERVER_ADDRESS='127.0.0.1'
$env:SERVER_PORT='0'
$env:REDHOPE_T10_VERIFY='true'
$env:JAVA_HOME='C:/Program Files/Java/jdk-23'
if($Action -eq 'Sandbox') {
    # Reuse, never initialize/replace, the existing same-user DPAPI credential and protected ACL.
    $privateDir=Join-Path $taskRoot '.redhope-local'
    $credentialFile=Join-Path $privateDir 'mailtrap-sandbox.clixml'
    $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User
    foreach($privatePath in @($privateDir,$credentialFile)) {
        if(-not (Test-Path -LiteralPath $privatePath)) { throw 'Existing same-user Sandbox credential is unavailable.' }
        if(((Get-Item -LiteralPath $privatePath -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Private credential paths cannot be links.' }
        $acl=Get-Acl -LiteralPath $privatePath
        if($acl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $sid) { throw 'Private credential owner is not this Windows user.' }
        if($privatePath -eq $privateDir -and -not $acl.AreAccessRulesProtected) { throw 'Private directory ACL is not protected.' }
        foreach($rule in $acl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
            if($rule.AccessControlType -eq [Security.AccessControl.AccessControlType]::Allow -and $rule.IdentityReference -ne $sid) { throw 'Private credential path grants another identity access.' }
        }
    }
    try { $credential=Import-Clixml -LiteralPath $credentialFile } catch { throw 'Existing Sandbox credential cannot be decrypted by this Windows user.' }
    if(-not ($credential -is [Management.Automation.PSCredential]) -or [string]::IsNullOrWhiteSpace($credential.UserName) -or $credential.Password.Length -eq 0) { throw 'Stored Sandbox credential is invalid.' }
    $env:SPRING_MAIL_USERNAME=$credential.UserName
    $env:SPRING_MAIL_PASSWORD=$credential.GetNetworkCredential().Password
    $env:REDHOPE_T10_SANDBOX='true'
}
Write-Output 'Effective T10 configuration: authorized loopback V2 target, v2/classpath config, versioned Flyway, no SQL initialization, Hibernate validation, workers disabled, Sandbox-only SMTP.'
& C:/apache-maven-3.9.10/bin/mvn.cmd -o '-Dmaven.repo.local=C:/Users/User/.m2/repository' '-Dtest=T10LocalDatabaseIntegrationTest' test
if($LASTEXITCODE -ne 0) { throw 'T10 verification failed; preserve synthetic records and inspect the private local log.' }
Write-Output 'Synthetic records and pre-migration backup retained. Restore-overwrite, Flyway clean and production access were not performed.'
if($Action -eq 'Sandbox') { Write-Output 'SMTP acceptance must be followed by independent Sandbox inbox inspection; no inbox receipt/read claim is established.' }
