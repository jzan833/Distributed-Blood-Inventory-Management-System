# Synthetic-only T06 verification. Never points at V1, Aiven or the retained T04/T05 schemas.
param([ValidateSet('Test','Check')][string]$Action = 'Test')
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
Set-Location -LiteralPath $repoRoot
$mapping = @(& docker port redhope-mysql-test)
if ($LASTEXITCODE -ne 0 -or $mapping.Count -ne 1 -or $mapping[0].Trim() -ne '3306/tcp -> 127.0.0.1:13306') { throw 'Loopback-only Docker mapping required.' }
$writers = @('SELECT COUNT(*) FROM information_schema.processlist WHERE DB=''redhope_t06_test'' AND ID<>CONNECTION_ID();' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
if ($LASTEXITCODE -ne 0 -or $writers.Count -ne 1 -or $writers[0].Trim() -ne '0') { throw 'Other T06 target connections exist or cannot be verified.' }
if ($Action -eq 'Check') { Write-Host 'T06 loopback mapping and zero active target connections confirmed; no writes performed.'; return }
foreach ($config in @('.mvn/maven.config','.mvn/jvm.config','.mvn/extensions.xml')) { if (Test-Path -LiteralPath $config) { throw 'Maven configuration requires review.' } }
# Create only the dedicated target if absent. No reset, DROP, clean or overwrite is supported.
'CREATE DATABASE IF NOT EXISTS redhope_t06_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch'
if ($LASTEXITCODE -ne 0) { throw 'Dedicated T06 target setup failed.' }
& docker exec redhope-mysql-test sh -c 'set -eu; umask 077; export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; backup=$(mktemp /tmp/redhope-t06-before-test-XXXXXXXX.sql); mysqldump -uroot --single-transaction --no-tablespaces --skip-lock-tables --set-gtid-purged=OFF redhope_t06_test > "$backup"; sha256sum "$backup"'
if ($LASTEXITCODE -ne 0) { throw 'Protected T06 backup failed; tests not started.' }
Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|V2_|DB_|MAIL_|REDHOPE_|SERVER_|LOGGING_|FLYWAY_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$|JAVA_OPTS$|CLASSPATH$|DEBUG$)' } | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name, $null, 'Process') }
$secretLines = @(& docker exec redhope-mysql-test printenv MYSQL_ROOT_PASSWORD)
if ($LASTEXITCODE -ne 0 -or $secretLines.Count -ne 1 -or [string]::IsNullOrWhiteSpace($secretLines[0])) { throw 'Local credential unavailable.' }
$env:V2_DATABASE_PASSWORD = $secretLines[0]
$env:V2_DATABASE_USER = 'root'
$env:V2_DATABASE_URL = 'jdbc:mariadb://127.0.0.1:13306/redhope_t06_test?allowPublicKeyRetrieval=true'
$env:SPRING_CONFIG_LOCATION = 'classpath:/application.yml,classpath:/application-v2.yml'
$env:SPRING_PROFILES_ACTIVE = 'v2'
$env:SPRING_FLYWAY_ENABLED = 'true'
$env:SPRING_SQL_INIT_MODE = 'never'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'validate'
$env:SPRING_MAIL_HOST = 'sandbox.smtp.mailtrap.io'
$env:SPRING_MAIL_PORT = '2525'
$env:SPRING_MAIL_USERNAME = 'unused-sandbox-placeholder'
$env:SPRING_MAIL_PASSWORD = 'unused-sandbox-placeholder'
$env:DB_PASSWORD = 'unused-local-placeholder'
$env:MAIL_PASSWORD = 'unused-sandbox-placeholder'
$env:LOGGING_LEVEL_ORG_HIBERNATE_SQL = 'OFF'
$env:LOGGING_LEVEL_ORG_HIBERNATE_TYPE_DESCRIPTOR_SQL_BASICBINDER = 'OFF'
$env:REDHOPE_T06_VERIFY = 'true'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_PORT = '0'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-23'
& 'C:\apache-maven-3.9.10\bin\mvn.cmd' -o '-Dtest=T06LocalDatabaseIntegrationTest' test
if ($LASTEXITCODE -ne 0) { throw 'T06 local verification failed. Preserve the log privately; do not paste credentials or medical content.' }
Write-Host 'Synthetic T06 records and backup retained. Mail was mocked; no inbox delivery is established.'
