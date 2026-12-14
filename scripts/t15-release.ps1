# Invoked only after Configure-LocalEnvironment in a fresh launcher process.
Assert-PrivateDirectory
Assert-LocalDocker
$maven = Find-Maven
$run = [guid]::NewGuid().ToString('N').Substring(0,12)
$primary = "redhope_t15_clean_$run"
$recovery = "redhope_t15_restore_$run"
function Invoke-RehearsalSql([string]$schema, [string]$sql) {
    if ($schema -notin @($primary,$recovery,'information_schema')) { throw 'Unexpected schema' }
    $env:MYSQL_PWD = $env:V2_DATABASE_PASSWORD
    try {
        $result = & docker exec --env MYSQL_PWD redhope-mysql-test mysql -uroot --database=$schema --batch --skip-column-names --execute=$sql 2>$null
        if ($LASTEXITCODE) { throw 'Rehearsal SQL failed' }
        return $result
    } finally { Remove-Item Env:MYSQL_PWD }
}
function New-RehearsalDump([string]$schema) {
    if ($schema -notin @($primary,$recovery)) { throw 'Unexpected backup source' }
    if ((Invoke-RehearsalSql $schema 'SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND ID<>CONNECTION_ID()') -ne '0') { throw 'Another writer may be active' }
    $env:MYSQL_PWD = $env:V2_DATABASE_PASSWORD
    $dest = Join-Path $privateDir "$schema.sql"
    if (Test-Path -LiteralPath $dest) { throw 'Refusing to overwrite a backup' }
    try {
        & docker exec --env MYSQL_PWD redhope-mysql-test mysqldump -uroot --single-transaction --hex-blob --skip-comments --order-by-primary --skip-add-drop-table --set-gtid-purged=OFF --result-file=/tmp/$schema.sql $schema 2>$null
        if ($LASTEXITCODE) { throw 'Dump failed' }
        & docker cp "redhope-mysql-test:/tmp/$schema.sql" $dest
        if ($LASTEXITCODE -or (Get-Item -LiteralPath $dest).Length -lt 1024) { throw 'Backup copy failed' }
        return (Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash
    } finally { Remove-Item Env:MYSQL_PWD }
}
function New-RehearsalSchema([string]$schema) {
    if ($schema -notin @($primary,$recovery)) { throw 'Unexpected rehearsal target' }
    Invoke-RehearsalSql information_schema "CREATE DATABASE $schema CHARACTER SET utf8mb4"
    if ((Invoke-RehearsalSql $schema 'SELECT DATABASE()') -cne $schema -or
        (Invoke-RehearsalSql $schema 'SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()') -ne '0' -or
        (Invoke-RehearsalSql $schema 'SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND ID<>CONNECTION_ID()') -ne '0') {
        throw 'An empty, unused local rehearsal schema is required'
    }
}
New-RehearsalSchema $primary
$env:V2_DATABASE_URL = "jdbc:mariadb://127.0.0.1:13306/${primary}?allowPublicKeyRetrieval=true"
$env:REDHOPE_T15_VERIFY = if ($Action -eq 'MigrationTest') { 'database' } else { 'true' }
$env:REDHOPE_NOTIFICATIONS_WORKER_ENABLED = 'false'
$env:SPRING_THYMELEAF_CACHE = 'true'
$env:SPRING_FLYWAY_ENABLED = 'true'
$env:SPRING_JPA_SHOW_SQL = 'false'
$key = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($key)
$env:REDHOPE_NOTIFICATIONS_ACCOUNT_KEY = [Convert]::ToBase64String($key)
Write-Host "Fresh V2 test $primary"
& $maven -o '-Dtest=T15ReleaseTest' test
$testResult = $LASTEXITCODE
if ((Invoke-RehearsalSql $primary "SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version='19'") -ne '1') { throw 'Incomplete schema' }
$hash = New-RehearsalDump $primary
New-RehearsalSchema $recovery
& docker cp (Join-Path $privateDir "$primary.sql") "redhope-mysql-test:/tmp/restore-$run.sql"
if ($LASTEXITCODE) { throw 'Restore copy failed' }
Invoke-RehearsalSql $recovery "source /tmp/restore-$run.sql" | Out-Null
if ($hash -ne (New-RehearsalDump $recovery)) { throw 'Restored dump differs' }
Write-Host "Recovery matched $recovery SHA256 $hash"
if ($testResult) { throw 'Release checks failed' }
