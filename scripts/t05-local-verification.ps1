# Synthetic-only verification. This targets only the separately authorized T05 test schema.
param(
    [Parameter(Mandatory=$true)][ValidateSet('Migrate','Upgrade','Test')][string]$Action,
    [ValidatePattern('^T05LocalDatabaseIntegrationTest(#[A-Za-z][A-Za-z0-9]*)?$')]
    [string]$TestClass = 'T05LocalDatabaseIntegrationTest'
)
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
Set-Location -LiteralPath $repoRoot
$mapping = @(& docker port redhope-mysql-test)
if ($LASTEXITCODE -ne 0 -or $mapping.Count -ne 1 -or $mapping[0].Trim() -ne '3306/tcp -> 127.0.0.1:13306') { throw 'Local Docker mapping not confirmed.' }
Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|V2_|DB_|MAIL_|REDHOPE_|SERVER_|LOGGING_|FLYWAY_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|MAVEN_OPTS$|MAVEN_ARGS$|JAVA_OPTS$|CLASSPATH$|DEBUG$)' } | ForEach-Object {
    [Environment]::SetEnvironmentVariable($_.Name, $null, 'Process')
}
$env:V2_DATABASE_USER = 'root'
$env:V2_DATABASE_URL = if ($Action -eq 'Upgrade') { 'jdbc:mariadb://127.0.0.1:13306/redhope_t05_upgrade?allowPublicKeyRetrieval=true' } else { 'jdbc:mariadb://127.0.0.1:13306/redhope_t05_test?allowPublicKeyRetrieval=true' }
$secretLines = @(& docker exec redhope-mysql-test printenv MYSQL_ROOT_PASSWORD)
if ($LASTEXITCODE -ne 0 -or $secretLines.Count -ne 1 -or [string]::IsNullOrWhiteSpace($secretLines[0])) { throw 'Local database credential unavailable.' }
$env:V2_DATABASE_PASSWORD = $secretLines[0]
$env:SPRING_CONFIG_LOCATION = 'classpath:/application.yml,classpath:/application-v2.yml'
$env:SPRING_PROFILES_ACTIVE = 'v2'
$env:SPRING_FLYWAY_ENABLED = if ($Action -eq 'Migrate' -or $Action -eq 'Upgrade') { 'true' } else { 'false' }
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
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_PORT = '18083'
$env:REDHOPE_PUBLIC_BASE_URL = 'http://127.0.0.1:18083'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-23'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
if ($Action -eq 'Migrate' -or $Action -eq 'Upgrade') {
  if ($Action -eq 'Migrate') {
    $count = @('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=CHAR(114,101,100,104,111,112,101,95,116,48,53,95,116,101,115,116);' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
    if ($LASTEXITCODE -ne 0 -or $count.Count -ne 1 -or $count[0].Trim() -ne '0') { throw 'Migration requires the explicitly authorized empty T05 schema.' }
  } else {
    $counts = @('SELECT COUNT(*), SUM(success=0), SUM(version=CHAR(53)) FROM redhope_t05_upgrade.flyway_schema_history WHERE type=CHAR(83,81,76);' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
    if ($LASTEXITCODE -ne 0 -or $counts.Count -ne 1 -or $counts[0].Trim() -ne "4`t0`t0") { throw 'Upgrade requires the authorized V4 synthetic schema and no failed or V5 migrations.' }
  }
    $jar = Join-Path $repoRoot 'target\t05-final-a9c865b61ff847169410430f860d075c\target\redhope-0.1.0.jar'
    if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw 'Reviewed build unavailable.' }
    & (Join-Path $env:JAVA_HOME 'bin\java.exe') -jar $jar
} else {
    # Tests retain synthetic records. Refuse competing writers and preserve a fresh backup.
    $checks = @('SELECT COUNT(*) FROM information_schema.processlist WHERE DB=''redhope_t05_test'' AND ID<>CONNECTION_ID(); SELECT COUNT(*), SUM(success=0) FROM redhope_t05_test.flyway_schema_history WHERE type=''SQL'';' | & docker exec -i redhope-mysql-test sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --skip-column-names')
    if ($LASTEXITCODE -ne 0 -or $checks.Count -ne 2 -or $checks[0].Trim() -ne '0' -or $checks[1].Trim() -ne "5`t0") { throw 'T05 tests require V1-V5 and no other database connections.' }
    & docker exec redhope-mysql-test sh -c 'set -eu; umask 077; export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; backup=$(mktemp /tmp/redhope-t05-acceptance-XXXXXXXX.sql); mysqldump -uroot --single-transaction --no-tablespaces --skip-lock-tables --set-gtid-purged=OFF redhope_t05_test > "$backup"; sha256sum "$backup"'
    if ($LASTEXITCODE -ne 0) { throw 'T05 synthetic backup failed; no tests were started.' }
    $env:REDHOPE_LOCAL_DB_VERIFY = 'true'
    foreach ($config in @('.mvn/maven.config','.mvn/jvm.config','.mvn/extensions.xml')) { if (Test-Path -LiteralPath $config) { throw 'Maven configuration requires safety review.' } }
    & 'C:\apache-maven-3.9.10\bin\mvn.cmd' -o ("-Dtest=" + $TestClass) test
}
if ($LASTEXITCODE -ne 0) { throw 'T05 local verification failed.' }
