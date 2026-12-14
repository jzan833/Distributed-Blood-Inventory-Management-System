# Dot-source to load functions. Execute with -Initialize to create a new same-user protected key.
param([switch]$Initialize)
$accountKeyRepoRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
function Assert-RedHopeKeyPath([string]$KeyPath,[bool]$Directory) {
    if (-not (Test-Path -LiteralPath $KeyPath)) { throw 'Account-mail key is missing. Run scripts/redhope-account-key.ps1 -Initialize as the intended Windows user.' }
    if (((Get-Item -LiteralPath $KeyPath -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Account-mail private paths cannot be links.' }
    $keyAcl=Get-Acl -LiteralPath $KeyPath
    $keySid=[Security.Principal.WindowsIdentity]::GetCurrent().User
    if ($keyAcl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $keySid -or ($Directory -and -not $keyAcl.AreAccessRulesProtected)) { throw 'Account-mail key ACL/owner is not private to this Windows user.' }
    foreach($keyRule in $keyAcl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
        if ($keyRule.AccessControlType -eq [Security.AccessControl.AccessControlType]::Allow -and $keyRule.IdentityReference -ne $keySid) { throw 'Account-mail key grants another identity access.' }
    }
}
function Get-RedHopeAccountKey {
    $keyDirectory=Join-Path $accountKeyRepoRoot '.redhope-local'
    $keyFile=Join-Path $keyDirectory 'account-mail-key.clixml'
    Assert-RedHopeKeyPath $keyDirectory $true
    Assert-RedHopeKeyPath $keyFile $false
    try {
        $keySecret=Import-Clixml -LiteralPath $keyFile
        if (-not ($keySecret -is [Security.SecureString])) { throw 'Invalid key format.' }
        $keyValue=[Net.NetworkCredential]::new('',$keySecret).Password
        if ([Convert]::FromBase64String($keyValue).Length -ne 32) { throw 'Invalid key length.' }
        return $keyValue
    } catch { throw 'Account-mail key cannot be decrypted/validated by this Windows user.' }
}
if ($Initialize) {
    $keyDirectory=Join-Path $accountKeyRepoRoot '.redhope-local'
    $keyFile=Join-Path $keyDirectory 'account-mail-key.clixml'
    if (Test-Path -LiteralPath $keyFile) { throw 'An account-mail key already exists; nothing was overwritten.' }
    if (-not (Test-Path -LiteralPath $keyDirectory)) {
        New-Item -ItemType Directory -Path $keyDirectory > $null
        $keySid=[Security.Principal.WindowsIdentity]::GetCurrent().User
        $keyAcl=[Security.AccessControl.DirectorySecurity]::new();$keyAcl.SetAccessRuleProtection($true,$false);$keyAcl.SetOwner($keySid)
        $keyAcl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($keySid,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
        Set-Acl -LiteralPath $keyDirectory -AclObject $keyAcl
    }
    Assert-RedHopeKeyPath $keyDirectory $true
    $keyBytes=New-Object byte[] 32
    $keyRandom=[Security.Cryptography.RandomNumberGenerator]::Create()
    try { $keyRandom.GetBytes($keyBytes) } finally { $keyRandom.Dispose() }
    $keySecret=ConvertTo-SecureString ([Convert]::ToBase64String($keyBytes)) -AsPlainText -Force
    $keySecret | Export-Clixml -LiteralPath $keyFile -NoClobber
    Assert-RedHopeKeyPath $keyFile $false
    Write-Host 'New account-mail key stored with same-user DPAPI/private ACL. No SMTP credential or existing key was changed. Preserve it; do not print or commit it.'
}
