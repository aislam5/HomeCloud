param(
    [Parameter(Mandatory)][string]$DeploymentRoot,
    [Parameter(Mandatory)][string]$JavaPath,
    [switch]$ValidateOnly
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$root = [IO.Path]::GetFullPath($DeploymentRoot)
if (!(Test-Path -LiteralPath $JavaPath -PathType Leaf)) { throw 'Java executable not found.' }
$configPath = Join-Path $root 'config/runtime.json'
$acl = Get-Acl -LiteralPath $configPath
if (!$acl.AreAccessRulesProtected) { throw 'Runtime configuration must have inheritance disabled.' }
$allowed = @([Security.Principal.WindowsIdentity]::GetCurrent().User.Value, 'S-1-5-18', 'S-1-5-32-544')
foreach ($rule in $acl.Access) {
    if ($rule.AccessControlType -eq 'Allow' -and $rule.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value -notin $allowed) {
        throw 'Runtime configuration grants access to another identity.'
    }
}
$config = Get-Content -LiteralPath $configPath -Raw | ConvertFrom-Json
$keys = @('HOMECLOUD_DB_URL', 'HOMECLOUD_DB_USER', 'HOMECLOUD_DB_PASSWORD', 'HOMECLOUD_STORAGE_ROOT', 'SERVER_PORT')
foreach ($property in $config.PSObject.Properties) {
    if ($property.Name -notin $keys) { throw "Unsupported runtime setting: $($property.Name)" }
}
foreach ($key in $keys) {
    if (!$config.PSObject.Properties[$key] -or [string]::IsNullOrWhiteSpace([string]$config.$key)) { throw "Missing runtime setting: $key" }
}
if ($config.HOMECLOUD_DB_URL -notmatch '^jdbc:postgresql://127\.0\.0\.1:[0-9]+/homecloud_prod$' -or $config.HOMECLOUD_DB_USER -ne 'homecloud_prod') {
    throw 'Use a dedicated loopback homecloud_prod database and role.'
}
$storage = [string]$config.HOMECLOUD_STORAGE_ROOT
if ($storage -notmatch '^[A-Za-z]:[\\/]' -or !(Test-Path -LiteralPath $storage -PathType Container)) { throw 'Storage must be an existing absolute dedicated directory.' }
if ($storage.StartsWith('\\') -or $storage -match '(^|[\\/])\.git([\\/]|$)') { throw 'Storage must be local and outside Git.' }
$storageFull = [IO.Path]::GetFullPath($storage).TrimEnd('\') + '\'
$rootFull = $root.TrimEnd('\') + '\'
if ($storageFull.StartsWith($rootFull, [StringComparison]::OrdinalIgnoreCase) -or $rootFull.StartsWith($storageFull, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Storage and deployment directories must be disjoint.'
}
for ($directory = [IO.DirectoryInfo]::new([IO.Path]::GetFullPath($storage)); $null -ne $directory; $directory = $directory.Parent) {
    if (($directory.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Storage ancestors must not be reparse points.' }
    if (Test-Path -LiteralPath (Join-Path $directory.FullName '.git')) { throw 'Storage must be outside a Git worktree.' }
}
$port = 0
if (![int]::TryParse([string]$config.SERVER_PORT, [ref]$port) -or $port -lt 1024 -or $port -gt 65535) { throw 'Choose a loopback port between 1024 and 65535.' }
$selection = Get-Content -LiteralPath (Join-Path $root 'current.json') -Raw | ConvertFrom-Json
if ([string]$selection.release -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$') { throw 'Invalid release identifier.' }
$release = Join-Path (Join-Path $root 'releases') $selection.release
$jar = Join-Path $release 'homecloud.jar'
$manifest = (Get-Content -LiteralPath (Join-Path $release 'SHA256SUMS') -Raw).Trim()
if ($manifest -notmatch '^([A-Fa-f0-9]{64})\s+\*?homecloud\.jar$') { throw 'Invalid release checksum manifest.' }
if ((Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash -ne $Matches[1]) { throw 'Release checksum mismatch.' }
if ($ValidateOnly) { Write-Output 'Deployment configuration and release checksum validated.'; return }
$logs = Join-Path $root 'logs'
if (!(Test-Path -LiteralPath $logs -PathType Container)) { throw 'Provision the private logs directory first.' }
$start = [Diagnostics.ProcessStartInfo]::new()
$start.FileName = [IO.Path]::GetFullPath($JavaPath)
$start.UseShellExecute = $false
$start.CreateNoWindow = $true
$start.WorkingDirectory = $root
$start.Arguments = '-jar "' + $jar + '"'
$start.EnvironmentVariables.Clear()
foreach ($name in @('SystemRoot','WINDIR','TEMP','TMP','PATH','PATHEXT','USERPROFILE','LOCALAPPDATA','APPDATA')) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($null -ne $value) { $start.EnvironmentVariables[$name] = $value }
}
foreach ($key in $keys) { $start.EnvironmentVariables[$key] = [string]$config.$key }
$start.EnvironmentVariables['SPRING_PROFILES_ACTIVE'] = 'production'
$start.EnvironmentVariables['SPRING_CONFIG_LOCATION'] = 'classpath:/application.properties,classpath:/application-production.properties'
$start.EnvironmentVariables['SERVER_ADDRESS'] = '127.0.0.1'
$start.EnvironmentVariables['LOGGING_FILE_NAME'] = Join-Path $logs 'homecloud.log'
$start.EnvironmentVariables['LOGGING_LOGBACK_ROLLINGPOLICY_MAX_HISTORY'] = '7'
$start.EnvironmentVariables['LOGGING_LOGBACK_ROLLINGPOLICY_TOTAL_SIZE_CAP'] = '100MB'
# Retrying also handles PostgreSQL starting later than the scheduled task after boot.
$lease = [IO.File]::Open((Join-Path $logs 'supervisor.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
$process = $null
try {
    while ($true) {
        $process = [Diagnostics.Process]::Start($start)
        $process.WaitForExit()
        Add-Content -LiteralPath (Join-Path $logs 'supervisor.log') -Value "$(Get-Date -Format o) Application exited ($($process.ExitCode)); retry in 30 seconds."
        $process.Dispose()
        $process = $null
        Start-Sleep -Seconds 30
    }
} finally {
    if ($null -ne $process) {
        if (!$process.HasExited) { $process.Kill(); $process.WaitForExit() }
        $process.Dispose()
    }
    $lease.Dispose()
}
