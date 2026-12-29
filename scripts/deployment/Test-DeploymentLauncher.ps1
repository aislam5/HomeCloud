param([switch]$KeepFixture)
# Isolated validation checks. Does not launch Java or register tasks.
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-launcher-' + [guid]::NewGuid().ToString('N'))
$root = Join-Path $fixture 'deployment'
$storage = Join-Path $fixture 'storage'
$release = Join-Path $root 'releases/test'
try {
New-Item -ItemType Directory -Path $release, $storage, (Join-Path $root 'config') -Force | Out-Null
$directoryAcl = [Security.AccessControl.DirectorySecurity]::new()
$directoryAcl.SetAccessRuleProtection($true, $false)
$directoryIdentity = [Security.Principal.WindowsIdentity]::GetCurrent().User
$directoryAcl.SetOwner($directoryIdentity)
$directoryAcl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($directoryIdentity, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'))
Set-Acl -LiteralPath $root -AclObject $directoryAcl
Set-Acl -LiteralPath (Join-Path $root 'config') -AclObject $directoryAcl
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
$configDirectory = Join-Path $root 'config'
& icacls.exe $configDirectory /grant '*S-1-1-0:M' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Could not prepare directory ACL fixture.' }
Assert-Rejected 'configuration parent writable by everyone' '^Configuration ancestors grant modification to another identity\.$'
& icacls.exe $configDirectory /remove:g '*S-1-1-0' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Could not restore directory ACL fixture.' }
$realConfig = Join-Path $root 'config-real'
Move-Item -LiteralPath $configDirectory -Destination $realConfig
try {
    New-Item -ItemType Junction -Path $configDirectory -Target $realConfig | Out-Null
    Assert-Rejected 'configuration directory junction' '^Deployment paths must not contain reparse points\.$'
} finally {
    [IO.Directory]::Delete($configDirectory)
    Move-Item -LiteralPath $realConfig -Destination $configDirectory
}
$current = Join-Path $root 'current.json'
Remove-Item -LiteralPath $current
try {
    New-Item -ItemType Junction -Path $current -Target $release | Out-Null
    Assert-Rejected 'current selection junction' '^Deployment paths must not contain reparse points\.$'
} finally {
    [IO.Directory]::Delete($current)
    Set-Content -LiteralPath $current -Value '{"release":"test"}'
}
$logs = Join-Path $root 'logs'
New-Item -ItemType Directory -Path $logs | Out-Null
$lock = [IO.File]::Open((Join-Path $logs 'supervisor.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $rejected = $false
    try { & $launcher -DeploymentRoot $root -JavaPath $java | Out-Null } catch { $rejected = $_.Exception.Message -match 'being used by another process' }
    if (!$rejected) { throw 'Supervisor contention did not reject before Java launch.' }
} finally { $lock.Dispose() }
Write-Output 'PASS supervisor lock contention'
$supervisorLog = Join-Path $logs 'supervisor.log'
[IO.File]::WriteAllText($supervisorLog, ('x' * (5 * 1024 * 1024)))
[HomeCloudSupervisor]::Write($supervisorLog, 'rotated')
if (!(Test-Path -LiteralPath ($supervisorLog + '.1')) -or (Get-Content -LiteralPath $supervisorLog -Raw).Trim() -ne 'rotated') { throw 'Supervisor rotation failed.' }
$lockedLog = [IO.File]::Open($supervisorLog, 'Open', 'ReadWrite', 'None')
try { [HomeCloudSupervisor]::Write($supervisorLog, 'locked') } finally { $lockedLog.Dispose() }
[HomeCloudSupervisor]::Write($supervisorLog, 'recovered')
if ((Get-Content -LiteralPath $supervisorLog -Raw) -notmatch 'recovered') { throw 'Logging failed after transient lock.' }
$probe = [Diagnostics.ProcessStartInfo]::new()
$probe.FileName = $env:ComSpec
$probe.Arguments = '/d /c "echo fixture-stdout & echo fixture-stderr 1>&2 & exit /b 7"'
$probe.UseShellExecute = $false
$probe.CreateNoWindow = $true
$probe.RedirectStandardOutput = $true
$probe.RedirectStandardError = $true
$child = [HomeCloudSupervisor]::Launch($probe, $logs)
try { $child.WaitForExit(); if ($child.ExitCode -ne 7) { throw 'Diagnostic probe failed.' } } finally { $child.Dispose() }
if ((Get-Content -LiteralPath (Join-Path $logs 'java-stdout.log') -Raw) -notmatch 'fixture-stdout' -or (Get-Content -LiteralPath (Join-Path $logs 'java-stderr.log') -Raw) -notmatch 'fixture-stderr') { throw 'Child diagnostics missing.' }
Write-Output 'PASS bounded logging, transient lock recovery and both child streams'

} finally {
    if ($KeepFixture) { Write-Output "Isolated fixture retained for inspection: $fixture" }
    elseif (Test-Path -LiteralPath $fixture) {
        $resolved = [IO.Path]::GetFullPath($fixture)
        $tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
        if (!$resolved.StartsWith($tempRoot, [StringComparison]::OrdinalIgnoreCase) -or (Split-Path $resolved -Leaf) -notmatch '^homecloud-launcher-[a-f0-9]{32}$') { throw 'Unsafe fixture cleanup path.' }
        # Remove the known junction itself first; never recurse through its target.
        if (Test-Path -LiteralPath (Join-Path $fixture 'storage-junction')) { [IO.Directory]::Delete((Join-Path $fixture 'storage-junction')) }
        $pending = [Collections.Generic.Stack[string]]::new()
        $pending.Push($resolved)
        while ($pending.Count -gt 0) {
            $entry = Get-Item -LiteralPath $pending.Pop() -Force
            if (($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Refusing fixture cleanup through a reparse point.' }
            if ($entry.PSIsContainer) { foreach ($child in Get-ChildItem -LiteralPath $entry.FullName -Force) { $pending.Push($child.FullName) } }
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
