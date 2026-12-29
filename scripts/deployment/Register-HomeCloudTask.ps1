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
$root = [IO.Path]::GetFullPath($DeploymentRoot).TrimEnd('\')
if ($root -match '^[A-Za-z]:$') { throw 'Use a dedicated deployment directory, not a drive root.' }
$launcher = Join-Path $root 'tools/Start-HomeCloud.ps1'
foreach ($path in @($root, $JavaPath, $launcher)) {
    if ($path.Contains('"') -or $path.Contains("`r") -or $path.Contains("`n")) { throw 'Invalid deployment path.' }
}
if (!(Test-Path -LiteralPath $launcher -PathType Leaf)) { throw 'Install the launcher into the deployment tools directory first.' }
$account = ($Credential.UserName -split '\\')[-1]
if ($account -match '^(Administrator|SYSTEM|LOCAL ?SERVICE|NETWORK ?SERVICE)$') { throw 'Use a dedicated non-administrator service account.' }
$prefix = if ($Credential.UserName.Contains('\')) { ($Credential.UserName -split '\\')[0] } else { '.' }
if ($prefix -notin @('.', $env:COMPUTERNAME)) { throw 'Use a dedicated local non-administrator service account.' }
$user = Get-LocalUser -Name $account -ErrorAction Stop
$members = @(Get-LocalGroupMember -SID 'S-1-5-32-544' -ErrorAction Stop)
if ($user.SID.Value -match '-500$' -or @($members | Where-Object { $_.SID.Value -eq $user.SID.Value }).Count -gt 0) {
    throw 'Use a dedicated non-administrator service account.'
}
$arguments = '-NoProfile -NonInteractive -File "' + $launcher + '" -DeploymentRoot "' + $root + '" -JavaPath "' + [IO.Path]::GetFullPath($JavaPath) + '"'
$action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument $arguments -WorkingDirectory $root
$trigger = New-ScheduledTaskTrigger -AtStartup
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
$password = $Credential.GetNetworkCredential().Password
try {
    Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -User $user.SID.Value -Password $password -RunLevel Limited | Out-Null
} finally { $password = $null }
Write-Output 'Task registered. Validate permissions under its account before starting it.'
