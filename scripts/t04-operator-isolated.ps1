# Dedicated synthetic operator verification. Never use with a real-data database.
param([Parameter(Mandatory=$true)][ValidateSet('Migrate','Operator','Application')][string]$Action)
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
Set-Location -LiteralPath $repoRoot
& powershell.exe -NoProfile -File (Join-Path $PSScriptRoot 'redhope-local.ps1') -Action Check
if ($LASTEXITCODE -ne 0) { throw 'Local mapping or private credential check failed.' }
$credentialPath = Join-Path $repoRoot '.redhope-local\mailtrap-sandbox.clixml'
$credential = Import-Clixml -LiteralPath $credentialPath
Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|V2_|DB_|MAIL_|REDHOPE_|SERVER_|LOGGING_|FLYWAY_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$|JAVA_OPTS$|CLASSPATH$|DEBUG$)' } | ForEach-Object {
    [Environment]::SetEnvironmentVariable($_.Name, $null, 'Process')
}
$env:V2_DATABASE_USER = 'root'
$env:V2_DATABASE_URL = 'jdbc:mariadb://127.0.0.1:13306/redhope_t04_operator_test?allowPublicKeyRetrieval=true'
$passwordLines = @(& docker exec redhope-mysql-test printenv MYSQL_ROOT_PASSWORD)
if ($LASTEXITCODE -ne 0 -or $passwordLines.Count -ne 1 -or [string]::IsNullOrWhiteSpace($passwordLines[0])) { throw 'Local Docker database credential unavailable.' }
$env:V2_DATABASE_PASSWORD = $passwordLines[0]
$env:SPRING_CONFIG_LOCATION = 'classpath:/application.yml,classpath:/application-v2.yml'
$env:SPRING_PROFILES_ACTIVE = 'v2'
$env:SPRING_FLYWAY_ENABLED = if ($Action -eq 'Migrate') { 'true' } else { 'false' }
$env:SPRING_SQL_INIT_MODE = 'never'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'validate'
$env:SPRING_MAIL_HOST = 'sandbox.smtp.mailtrap.io'
$env:SPRING_MAIL_PORT = '2525'
$env:SPRING_MAIL_USERNAME = $credential.UserName
$env:SPRING_MAIL_PASSWORD = $credential.GetNetworkCredential().Password
$env:SPRING_MAIL_FROM_ADDRESS = 'synthetic@example.test'
$env:REDHOPE_PUBLIC_BASE_URL = 'http://127.0.0.1:18082'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_PORT = '18082'
$env:DB_PASSWORD = 'unused-local-placeholder'
$env:MAIL_PASSWORD = 'unused-sandbox-placeholder'
$env:LOGGING_LEVEL_ORG_HIBERNATE_SQL = 'OFF'
$java = 'C:\Program Files\Java\jdk-23\bin\java.exe'
$jar = Join-Path $repoRoot 'target\t04-tests-5630ca300af0479cabdead89285ee2d7\target\redhope-0.1.0.jar'
if (-not (Test-Path -LiteralPath $java -PathType Leaf) -or -not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw 'Reviewed Java or clean-build JAR unavailable.' }
if ($Action -eq 'Migrate') {
    $count = @('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=CHAR(114,101,100,104,111,112,101,95,116,48,52,95,111,112,101,114,97,116,111,114,95,116,101,115,116);' |
        & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
    if ($LASTEXITCODE -ne 0 -or $count.Count -ne 1 -or $count[0].Trim() -ne '0') { throw 'Migration requires the specifically authorized empty schema.' }
}
if ($Action -eq 'Operator') { & $java -jar $jar --operator }
else { & $java -jar $jar }
if ($LASTEXITCODE -ne 0) { throw 'Isolated application or operator exited unsuccessfully.' }
