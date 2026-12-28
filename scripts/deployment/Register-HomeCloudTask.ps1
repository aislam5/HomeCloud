param(
    [Parameter(Mandatory)][string]$DeploymentRoot,
    [Parameter(Mandatory)][string]$JavaPath,
    [Parameter(Mandatory)][PSCredential]$Credential,
    [string]$TaskName = 'HomeCloud'
)
$ErrorActionPreference = 'Stop'
# Run explicitly on the production desktop in an elevated PowerShell session.
# Password logon permits startup without an interactive user session.
if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) { throw 'Task already exists; inspect it before updating.' }
$root = [IO.Path]::GetFullPath($DeploymentRoot)
$launcher = Join-Path $root 'tools/Start-HomeCloud.ps1'
foreach ($path in @($root, $JavaPath, $launcher)) {
    if ($path.Contains('"') -or $path.Contains("`r") -or $path.Contains("`n")) { throw 'Invalid deployment path.' }
}
if (!(Test-Path -LiteralPath $launcher -PathType Leaf)) { throw 'Install the launcher into the deployment tools directory first.' }
if ($Credential.UserName -match '^(SYSTEM|NT AUTHORITY\\SYSTEM)$') { throw 'Use a dedicated non-administrator service account.' }
$arguments = '-NoProfile -NonInteractive -File "' + $launcher + '" -DeploymentRoot "' + $root + '" -JavaPath "' + [IO.Path]::GetFullPath($JavaPath) + '"'
$action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument $arguments -WorkingDirectory $root
$trigger = New-ScheduledTaskTrigger -AtStartup
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
$password = $Credential.GetNetworkCredential().Password
try {
    Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -User $Credential.UserName -Password $password -RunLevel Limited | Out-Null
} finally { $password = $null }
Write-Output 'Task registered. Validate permissions under its account before starting it.'
