# Isolated validation checks. Does not launch Java or register tasks.
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-launcher-' + [guid]::NewGuid().ToString('N'))
$root = Join-Path $fixture 'deployment'
$storage = Join-Path $fixture 'storage'
$release = Join-Path $root 'releases/test'
New-Item -ItemType Directory -Path $release, $storage, (Join-Path $root 'config') -Force | Out-Null
$configPath = Join-Path $root 'config/runtime.json'
$jar = Join-Path $release 'homecloud.jar'
Set-Content -LiteralPath $jar -Value 'fixture-not-executable'
Set-Content -LiteralPath (Join-Path $release 'SHA256SUMS') -Value ((Get-FileHash $jar).Hash + '  homecloud.jar')
Set-Content -LiteralPath (Join-Path $root 'current.json') -Value '{"release":"test"}'
$config = @{ HOMECLOUD_DB_URL = 'jdbc:postgresql://127.0.0.1:19999/homecloud_prod'; HOMECLOUD_DB_USER = 'homecloud_prod'; HOMECLOUD_DB_PASSWORD = 'fixture-only-never-connect'; HOMECLOUD_STORAGE_ROOT = $storage; SERVER_PORT = '18081' }
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
$acl = [Security.AccessControl.FileSecurity]::new()
$acl.SetAccessRuleProtection($true, $false)
$identity = [Security.Principal.WindowsIdentity]::GetCurrent().User
$acl.SetOwner($identity)
$acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity, 'FullControl', 'Allow'))
Set-Acl -LiteralPath $configPath -AclObject $acl
$launcher = Join-Path $PSScriptRoot 'Start-HomeCloud.ps1'
$java = (Get-Command java.exe -ErrorAction Stop).Source
function Assert-Rejected([string]$Name, [string]$ExpectedMessage) {
    $rejected = $false
    try { & $launcher -DeploymentRoot $root -JavaPath $java -ValidateOnly | Out-Null } catch {
        if ($_.Exception.Message -notmatch $ExpectedMessage) { throw "Unexpected failure for ${Name}: $($_.Exception.Message)" }
        $rejected = $true
    }
    if (!$rejected) { throw "Expected rejection: $Name" }
    Write-Output "PASS $Name"
}
& $launcher -DeploymentRoot $root -JavaPath $java -ValidateOnly
Write-Output 'PASS valid isolated configuration'
$config.HOMECLOUD_DB_USER = 'homecloud_dev'
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Assert-Rejected 'development database role' '^Use a dedicated loopback homecloud_prod database and role\.$'
$config.HOMECLOUD_DB_USER = 'homecloud_prod'
$config.HOMECLOUD_STORAGE_ROOT = $root
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Assert-Rejected 'overlapping storage' '^Storage and deployment directories must be disjoint\.$'
$config.HOMECLOUD_STORAGE_ROOT = $storage
$config.SPRING_APPLICATION_JSON = '{}'
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Assert-Rejected 'injected Spring setting' '^Unsupported runtime setting: SPRING_APPLICATION_JSON$'
$config.Remove('SPRING_APPLICATION_JSON')
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Set-Content -LiteralPath $jar -Value 'corrupted'
Assert-Rejected 'changed release bytes' '^Release checksum mismatch\.$'
Set-Content -LiteralPath $jar -Value 'fixture-not-executable'
Set-Content -LiteralPath (Join-Path $release 'SHA256SUMS') -Value ((Get-FileHash $jar).Hash + '  homecloud.jar')
Set-Content -LiteralPath (Join-Path $root 'current.json') -Value '{"release":"../escape"}'
Assert-Rejected 'release traversal' '^Invalid release identifier\.$'
Set-Content -LiteralPath (Join-Path $root 'current.json') -Value '{"release":"test"}'
$privateConfig = Join-Path $root 'config/runtime.private.json'
Move-Item -LiteralPath $configPath -Destination $privateConfig
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Assert-Rejected 'inherited configuration permissions' '^Runtime configuration must have inheritance disabled\.$'
Remove-Item -LiteralPath $configPath
Move-Item -LiteralPath $privateConfig -Destination $configPath
& icacls.exe $configPath /grant '*S-1-1-0:R' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Could not prepare broad-read ACL fixture.' }
Assert-Rejected 'configuration readable by everyone' '^Runtime configuration grants access to another identity\.$'
& icacls.exe $configPath /remove:g '*S-1-1-0' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Could not restore private ACL fixture.' }
$junction = Join-Path $fixture 'storage-junction'
New-Item -ItemType Junction -Path $junction -Target $storage | Out-Null
$config.HOMECLOUD_STORAGE_ROOT = $junction
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
Assert-Rejected 'storage junction' '^Storage ancestors must not be reparse points\.$'
$config.HOMECLOUD_STORAGE_ROOT = $storage
$config | ConvertTo-Json | Set-Content -LiteralPath $configPath
& $launcher -DeploymentRoot $root -JavaPath $java -ValidateOnly
Write-Output 'PASS valid configuration restored after rejection cases'
Write-Output "Isolated fixture retained for inspection: $fixture"
