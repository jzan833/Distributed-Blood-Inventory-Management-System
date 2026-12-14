# Reusable, local-only REDHOPE configuration. Run in a new PowerShell process.
# Mailtrap credentials remain protected by Windows DPAPI for the initializing user.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)]
    [ValidateSet('Initialize','Check','FixtureReview','Inspect','Test','Build','LocalTest','MailtrapHandler','ReminderSandbox','T04Workflow','Application','Operator','MigrationTest','ReleaseTest')]
    [string]$Action,
    [string]$TestClass,
    [switch]$IncludeSandboxMail
)
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$privateDir = Join-Path $repoRoot '.redhope-local'
$credentialFile = Join-Path $privateDir 'mailtrap-sandbox.clixml'
Set-Location -LiteralPath $repoRoot
function Assert-PrivateDirectory {
    if (-not (Test-Path -LiteralPath $privateDir -PathType Container)) { throw 'Private configuration is missing. Run Initialize as the intended Windows user.' }
    $item = Get-Item -LiteralPath $privateDir -Force
    if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Private configuration cannot be a junction or symbolic link.' }
    $acl = Get-Acl -LiteralPath $privateDir
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    if (-not $acl.AreAccessRulesProtected -or $acl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $sid) { throw 'Private configuration ACL is not protected for this user.' }
    foreach ($rule in $acl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
        if ($rule.AccessControlType -eq [Security.AccessControl.AccessControlType]::Allow -and $rule.IdentityReference -ne $sid) {
            throw 'Private configuration grants access to another identity.'
        }
    }
}
function Assert-LocalDocker {
    $mapping = @(& docker port redhope-mysql-test)
    if ($LASTEXITCODE -ne 0 -or $mapping.Count -ne 1 -or $mapping[0].Trim() -ne '3306/tcp -> 127.0.0.1:13306') {
        throw 'Local test Docker port mapping was not confirmed.'
    }
}
function Read-SandboxCredential {
    Assert-PrivateDirectory
    if (-not (Test-Path -LiteralPath $credentialFile -PathType Leaf)) { throw 'Sandbox credential is missing. Run Initialize as the intended Windows user.' }
    $item = Get-Item -LiteralPath $credentialFile -Force
    if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Sandbox credential cannot be a symbolic link.' }
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $fileAcl = Get-Acl -LiteralPath $credentialFile
    if ($fileAcl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $sid) { throw 'Sandbox credential owner is not the current user.' }
    foreach ($rule in $fileAcl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
        if ($rule.AccessControlType -eq [Security.AccessControl.AccessControlType]::Allow -and $rule.IdentityReference -ne $sid) {
            throw 'Sandbox credential grants access to another identity.'
        }
    }
    try { $credential = Import-Clixml -LiteralPath $credentialFile } catch { throw 'Sandbox credential cannot be read by this Windows user.' }
    if (-not ($credential -is [Management.Automation.PSCredential]) -or [string]::IsNullOrWhiteSpace($credential.UserName) -or $credential.Password.Length -eq 0) {
        throw 'Stored sandbox credential is invalid for this Windows user.'
    }
    return $credential
}
function Configure-LocalEnvironment([bool]$NeedMail) {
    Assert-LocalDocker
    # Remove overrides which could redirect Spring, JDBC, Maven or the JVM. This process is disposable.
    Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|V2_|DB_|MAIL_|REDHOPE_|SERVER_|LOGGING_|FLYWAY_|MYSQL_PWD$|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$|JAVA_OPTS$|CLASSPATH$|DEBUG$)' } | ForEach-Object {
        [Environment]::SetEnvironmentVariable($_.Name, $null, 'Process')
    }
    $env:V2_DATABASE_USER = 'root'
    $env:V2_DATABASE_URL = 'jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true'
    $databasePasswordLines = @(& docker exec redhope-mysql-test printenv MYSQL_ROOT_PASSWORD)
    if ($LASTEXITCODE -ne 0 -or $databasePasswordLines.Count -ne 1 -or [string]::IsNullOrWhiteSpace($databasePasswordLines[0])) { throw 'The local Docker database credential is unavailable.' }
    $env:V2_DATABASE_PASSWORD = $databasePasswordLines[0]
    $env:SPRING_CONFIG_LOCATION = 'classpath:/application.yml,classpath:/application-v2.yml'
    $env:SPRING_PROFILES_ACTIVE = 'v2'
    $env:SPRING_FLYWAY_ENABLED = 'false'
    $env:SPRING_SQL_INIT_MODE = 'never'
    $env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'validate'
    $env:SPRING_MAIL_HOST = 'sandbox.smtp.mailtrap.io'
    $env:SPRING_MAIL_PORT = '2525'
    $env:SPRING_MAIL_FROM_ADDRESS = 'synthetic@example.test'
    # Browser/account setup may send new Sandbox password links, while retained workflow
    # notifications stay queued until a separate delivery check is deliberately requested.
    $env:REDHOPE_NOTIFICATIONS_WORKFLOW_WORKER_ENABLED = 'false'
    $env:REDHOPE_PUBLIC_BASE_URL = 'http://127.0.0.1:18081'
    $env:SERVER_ADDRESS = '127.0.0.1'
    $env:SERVER_PORT = '0'
    $env:DB_PASSWORD = 'unused-local-placeholder'
    $env:MAIL_PASSWORD = 'unused-sandbox-placeholder'
    $env:LOGGING_LEVEL_ORG_HIBERNATE_SQL = 'OFF'
    $env:LOGGING_LEVEL_ORG_HIBERNATE_TYPE_DESCRIPTOR_SQL_BASICBINDER = 'OFF'
    if ($NeedMail) {
        . (Join-Path $repoRoot 'scripts/redhope-account-key.ps1')
        $env:REDHOPE_NOTIFICATIONS_ACCOUNT_KEY = Get-RedHopeAccountKey
        $credential = Read-SandboxCredential
        $env:SPRING_MAIL_USERNAME = $credential.UserName
        $env:SPRING_MAIL_PASSWORD = $credential.GetNetworkCredential().Password
    } else {
        $env:SPRING_MAIL_USERNAME = 'unused-sandbox-placeholder'
        $env:SPRING_MAIL_PASSWORD = 'unused-sandbox-placeholder'
    }
    if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-23\bin\javac.exe')) { $env:JAVA_HOME = 'C:\Program Files\Java\jdk-23' }
    if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { throw 'JAVA_HOME must identify an installed JDK.' }
}
function Find-Maven {
    foreach ($config in @('.mvn/maven.config','.mvn/jvm.config','.mvn/extensions.xml')) {
        if (Test-Path -LiteralPath (Join-Path $repoRoot $config)) { throw 'A project Maven configuration requires safety review before local testing.' }
    }
    $maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($maven) { return $maven.Source }
    if (Test-Path -LiteralPath 'C:\apache-maven-3.9.10\bin\mvn.cmd') { return 'C:\apache-maven-3.9.10\bin\mvn.cmd' }
    throw 'Maven was not found.'
}
function Invoke-T11DatabaseQuery([string]$Query) {
    $env:MYSQL_PWD = $env:V2_DATABASE_PASSWORD
    try {
        $result = @(& docker exec --env MYSQL_PWD redhope-mysql-test mysql --user=root --database=redhope_V2_test --batch --skip-column-names --execute=$Query 2>$null)
        if ($LASTEXITCODE -ne 0) { throw 'The isolated local database preflight query failed.' }
        return $result
    } finally { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
}
function Assert-T11DatabaseAndBackup {
    Assert-PrivateDirectory
    if ($env:V2_DATABASE_URL -ne 'jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true') { throw 'T11 verification requires the authorized loopback V2 test target.' }
    $database = (Invoke-T11DatabaseQuery 'SELECT DATABASE()').Trim()
    if ($database -ne 'redhope_V2_test') { throw 'T11 verification selected an unexpected database.' }
    $otherConnections = [int](Invoke-T11DatabaseQuery "SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND ID<>CONNECTION_ID()")
    if ($otherConnections -ne 0) { throw 'T11 verification stopped because another connection is using the V2 test database.' }
    $hasHistory = (Invoke-T11DatabaseQuery "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='flyway_schema_history'").Trim()
    if ($hasHistory -ne '1') { throw 'T11 verification requires an existing versioned V2 test schema.' }
    $versionText = (Invoke-T11DatabaseQuery 'SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1').Trim()
    $version = [int]$versionText
    if ($version -gt 19) { throw 'T11 verification stopped because the local schema is newer than this launcher.' }

    if ((Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM flyway_schema_history WHERE success=0').Trim() -ne '0') { throw 'Failed migration requires review.' }
    $leaf = 'redhope-t11-before-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + ([guid]::NewGuid().ToString('N').Substring(0,8)) + '.sql'
    $containerBackup = '/tmp/' + $leaf
    $backup = Join-Path $privateDir $leaf
    $env:MYSQL_PWD = $env:V2_DATABASE_PASSWORD
    try {
        & docker exec --env MYSQL_PWD redhope-mysql-test mysqldump --user=root --single-transaction --routines --triggers --events --databases redhope_V2_test --result-file=$containerBackup 2>$null
        if ($LASTEXITCODE -ne 0) { throw 'A private pre-migration database backup could not be created.' }
        & docker cp ("redhope-mysql-test:" + $containerBackup) $backup 2>$null
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $backup -PathType Leaf) -or (Get-Item -LiteralPath $backup).Length -lt 1024) { throw 'The pre-migration backup could not be verified.' }
    } finally {
        & docker exec redhope-mysql-test rm -f -- $containerBackup 2>$null | Out-Null
        Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    }
    $otherConnections = [int](Invoke-T11DatabaseQuery "SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND ID<>CONNECTION_ID()")
    if ($otherConnections -ne 0) { throw 'T11 verification stopped because another connection appeared after backup.' }
    $hash = (Get-FileHash -LiteralPath $backup -Algorithm SHA256).Hash
    Write-Host ("T11 preflight passed: loopback V2 test target, schema V" + $version + ", no other database connections; private backup " + $leaf + " SHA-256 " + $hash)
}
if ($Action -eq 'Initialize') {
    if (Test-Path -LiteralPath $credentialFile) { throw 'A credential already exists; it was not overwritten.' }
    if (-not (Test-Path -LiteralPath $privateDir)) {
        $directory = New-Item -ItemType Directory -Path $privateDir
        $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
        $acl = New-Object Security.AccessControl.DirectorySecurity
        $acl.SetAccessRuleProtection($true,$false)
        $acl.SetOwner($sid)
        $rule = New-Object Security.AccessControl.FileSystemAccessRule($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
        $acl.AddAccessRule($rule)
        Set-Acl -LiteralPath $directory.FullName -AclObject $acl
    }
    Assert-PrivateDirectory
    if ($env:SPRING_MAIL_USERNAME -and $env:SPRING_MAIL_PASSWORD) {
        $username = $env:SPRING_MAIL_USERNAME
        $password = ConvertTo-SecureString $env:SPRING_MAIL_PASSWORD -AsPlainText -Force
    } else {
        $username = [Net.NetworkCredential]::new('', (Read-Host 'Existing Email Testing Sandbox SMTP username' -AsSecureString)).Password
        $password = Read-Host 'Existing Email Testing Sandbox SMTP password' -AsSecureString
    }
    if ([string]::IsNullOrWhiteSpace($username) -or $password.Length -eq 0) { throw 'Sandbox credentials cannot be empty.' }
    $credential = [Management.Automation.PSCredential]::new($username,$password)
    $credential | Export-Clixml -LiteralPath $credentialFile -NoClobber
    Write-Host 'Existing sandbox credential stored for this Windows user with DPAPI and a private ACL.'
    return
}
if ($Action -eq 'Check') {
    Assert-LocalDocker
    $credential = Read-SandboxCredential
    Write-Host 'Local Docker mapping and same-user protected sandbox credential are available.'
    Write-Host 'No SMTP connection, migration or database write was performed.'
    return
}
if ($Action -eq 'LocalTest') {
    if ($TestClass -notmatch '^[A-Za-z][A-Za-z0-9]*(#[A-Za-z][A-Za-z0-9]*)?$') { throw 'LocalTest requires a single test class or class#method.' }
    if (-not ($TestClass -eq 'MailtrapSandboxDeliveryTest#syntheticWorkflowSamples' -and $IncludeSandboxMail) -and
        ($TestClass -like 'T04SandboxWorkflowIntegrationTest*' -or $TestClass -like 'MailtrapSandboxDeliveryTest*')) { throw 'Use the dedicated sandbox test actions.' }
} elseif ($TestClass -or $IncludeSandboxMail) { throw 'TestClass and IncludeSandboxMail are only supported for LocalTest.' }
Configure-LocalEnvironment (($Action -in @('MailtrapHandler','ReminderSandbox','T04Workflow','Application','Operator')) -or (($Action -eq 'LocalTest') -and $IncludeSandboxMail))
if ($Action -in @('MigrationTest','ReleaseTest')) {
    . (Join-Path $PSScriptRoot 't15-release.ps1')
    return
}
if ($Action -eq 'FixtureReview') {
    Write-Host 'Unclassified hospital IDs / accounts / inventory / requests / donations / urgent needs / photos / directory links'
    Invoke-T11DatabaseQuery @"
SELECT h.id,
 (SELECT COUNT(*) FROM users WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM blood_inventory WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM blood_requests WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM blood_donations WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM urgent_needs WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM hospital_photos WHERE hospital_id=h.id),
 (SELECT COUNT(*) FROM public_facilities WHERE partner_hospital_id=h.id OR id=h.directory_facility_id)
FROM hospitals h ORDER BY h.id
"@
    return
}
if ($Action -eq 'Inspect') {
    Write-Host 'Read-only inspection: authorized loopback V2 test database only.'
    Write-Host ('Schema version: ' + (Invoke-T11DatabaseQuery 'SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1').Trim())
    Write-Host ('Failed migrations: ' + (Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM flyway_schema_history WHERE success=0').Trim())
    Write-Host ('Other database connections: ' + (Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND ID<>CONNECTION_ID()').Trim())
    Write-Host 'Role / active account count:'
    Invoke-T11DatabaseQuery "SELECT role_id,COUNT(*) FROM users WHERE status='ACTIVE' GROUP BY role_id"
    Write-Host 'Synthetic active login candidates (ID / role / email / hospital ID):'
    Invoke-T11DatabaseQuery "SELECT u.id,u.role_id,u.email,COALESCE(u.hospital_id,0) FROM users u LEFT JOIN hospitals h ON h.id=u.hospital_id WHERE u.status='ACTIVE' AND u.email REGEXP '^[A-Za-z0-9._+-]+@example[.]test$' AND (u.role_id<>'ROLE_HOSPITAL_ADMIN' OR h.status='ACTIVE') ORDER BY FIELD(u.role_id,'ROLE_SUPER_ADMIN','ROLE_HOSPITAL_ADMIN','ROLE_USER'),u.id LIMIT 12"
    Write-Host ('Pending account emails: ' + (Invoke-T11DatabaseQuery "SELECT COUNT(*) FROM account_mail_outbox WHERE delivery_state='PENDING'").Trim())
    Write-Host ('Pending workflow emails: ' + (Invoke-T11DatabaseQuery "SELECT COUNT(*) FROM notifications WHERE delivery_state='PENDING'").Trim())
    return
}
if ($Action -eq 'Application' -or $Action -eq 'Operator') {
    $jar = Join-Path $repoRoot 'target/redhope-0.1.0.jar'
    if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw 'Build the application JAR in the workspace before launching.' }
    Assert-T11DatabaseAndBackup
    if ((Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM flyway_schema_history WHERE version=12 AND success=1').Trim() -ne '1') { throw 'Apply and verify V12 on the local V2 target before starting this application.' }
    if ($Action -eq 'Application' -and (Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM flyway_schema_history WHERE version=15 AND success=1').Trim() -ne '1') { throw 'Apply and verify V15 hospital language and photo storage before starting this application.' }
    $java = Join-Path $env:JAVA_HOME 'bin/java.exe'
    if ($Action -eq 'Application') { $env:SERVER_PORT = '18081'; & $java -jar $jar }
    else { & $java -jar $jar --operator }
    if ($LASTEXITCODE -ne 0) { throw 'Local application or operator command failed.' }
    return
}
$mavenPath = Find-Maven
$previousErrorActionPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
if ($Action -eq 'Test') {
    & $mavenPath -o test
} elseif ($Action -eq 'Build') {
    $buildDirectory = Join-Path $repoRoot ('target/local-build-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $buildDirectory -ErrorAction Stop | Out-Null
    Copy-Item -LiteralPath (Join-Path $repoRoot 'pom.xml') -Destination $buildDirectory -ErrorAction Stop
    Copy-Item -LiteralPath (Join-Path $repoRoot 'src') -Destination $buildDirectory -Recurse -ErrorAction Stop
    Push-Location -LiteralPath $buildDirectory
    try { & $mavenPath -o clean package; $buildExit = $LASTEXITCODE }
    finally { Pop-Location }
    if ($buildExit -ne 0) { throw 'The isolated clean build failed; workspace artifacts were preserved.' }
    Copy-Item -LiteralPath (Join-Path $buildDirectory 'target/redhope-0.1.0.jar') -Destination (Join-Path $repoRoot 'target/redhope-0.1.0.jar') -ErrorAction Stop
    Write-Host ('Clean source and reports retained at ' + $buildDirectory)
    $global:LASTEXITCODE = $buildExit
} elseif ($Action -eq 'LocalTest') {
    if ($TestClass -eq 'MailtrapSandboxDeliveryTest#syntheticWorkflowSamples' -and $IncludeSandboxMail) {
        $env:REDHOPE_SANDBOX_VERIFY = 'true'
        $env:REDHOPE_WORKFLOW_SAMPLE = 'true'
    }
    $env:REDHOPE_LOCAL_DB_VERIFY = 'true'
    if ($TestClass -like 'T04LocalDatabaseIntegrationTest*') { Assert-T11DatabaseAndBackup }
    if ($TestClass -match '^(T06|T07|T08|T10)LocalDatabaseIntegrationTest(#|$)') {
        $gate = $Matches[1]
        Assert-T11DatabaseAndBackup
        if ((Invoke-T11DatabaseQuery 'SELECT COUNT(*) FROM flyway_schema_history WHERE version=19 AND success=1').Trim() -ne '1') { throw 'Existing V19 required.' }
        Set-Item -Path "Env:REDHOPE_${gate}_VERIFY" -Value 'true'
    }
    if ($TestClass -eq 'DashboardTransferLocalTest') {
        Assert-T11DatabaseAndBackup
        $env:REDHOPE_DASHBOARD_TRANSFER_VERIFY = 'true'
    }
    if ($TestClass -eq 'T14LocalDatabaseIntegrationTest') {
        Assert-T11DatabaseAndBackup
        $env:REDHOPE_T14_VERIFY = 'true'
    }
    if ($TestClass -eq 'T11AdminAcceptanceTest' -or $TestClass -like 'T11LocalDatabaseIntegrationTest*' -or $TestClass -like 'T11UserPagesLocalTest*') {
        Assert-T11DatabaseAndBackup
        if ($TestClass -like 'T11UserPagesLocalTest*') { $env:REDHOPE_USER_PAGES_VERIFY = 'true' }
        else { $env:REDHOPE_T11_VERIFY = 'true' }
    }
    & $mavenPath -o ("-Dtest=" + $TestClass) test
} elseif ($Action -eq 'ReminderSandbox') {
    $env:REDHOPE_SANDBOX_VERIFY = 'true'
    $env:REDHOPE_REMINDER_VERIFY = 'true'
    & $mavenPath -o '-Dtest=MailtrapSandboxDeliveryTest#syntheticReminder' test
} elseif ($Action -eq 'MailtrapHandler') {
    $env:REDHOPE_SANDBOX_VERIFY = 'true'
    & $mavenPath -o '-Dtest=MailtrapSandboxDeliveryTest' test
} elseif ($Action -eq 'T04Workflow') {
    $env:REDHOPE_T04_WORKFLOW_VERIFY = 'true'
    & $mavenPath -o '-Dtest=T04SandboxWorkflowIntegrationTest' test
}
$mavenExitCode = $LASTEXITCODE
$ErrorActionPreference = $previousErrorActionPreference
if ($mavenExitCode -ne 0) { throw 'Local verification failed. Do not share credentials, addresses, email bodies or links.' }
if ($Action -eq 'MailtrapHandler' -or $Action -eq 'T04Workflow' -or $IncludeSandboxMail) { Write-Host 'Inspect the Email Testing Sandbox inbox; SMTP acceptance alone is not proof of arrival.' }
