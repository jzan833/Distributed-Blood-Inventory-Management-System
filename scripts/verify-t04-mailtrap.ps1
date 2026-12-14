# Compatibility wrapper; the reusable launcher uses the same-user DPAPI sandbox credential.
$launcher = Join-Path $PSScriptRoot 'redhope-local.ps1'
& powershell.exe -NoProfile -File $launcher -Action MailtrapHandler
exit $LASTEXITCODE
