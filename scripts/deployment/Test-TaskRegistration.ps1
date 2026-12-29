# Mock task and identity APIs: never registers a host task or changes local accounts.
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-task-' + [guid]::NewGuid().ToString('N'))
$register = Join-Path $PSScriptRoot 'Register-HomeCloudTask.ps1'
function Get-ScheduledTask { param($TaskName, $ErrorAction) }
function Get-LocalUser { param($Name, $ErrorAction) [pscustomobject]@{ SID = [pscustomobject]@{Value='S-1-5-21-1-2-3-1001'} } }
function Get-LocalGroupMember { param($SID, $ErrorAction) if ($global:HomeCloudTaskTestAdmin) { [pscustomobject]@{ SID=[pscustomobject]@{Value='S-1-5-21-1-2-3-1001'}; ObjectClass='User' } } }
function New-ScheduledTaskAction { param($Execute,$Argument,$WorkingDirectory) $global:HomeCloudTaskTestArguments=$Argument }
function New-ScheduledTaskTrigger { param([switch]$AtStartup) }
function New-ScheduledTaskSettingsSet { param($RestartCount,$RestartInterval,$ExecutionTimeLimit,$MultipleInstances,[switch]$StartWhenAvailable,[switch]$AllowStartIfOnBatteries,[switch]$DontStopIfGoingOnBatteries) }
function Register-ScheduledTask { param($TaskName,$Action,$Trigger,$Settings,$User,$Password,$RunLevel) if ($User -ne 'S-1-5-21-1-2-3-1001') { throw 'Task identity must use the validated local SID.' }; $global:HomeCloudTaskTestRegistered=$true }
try {
    New-Item -ItemType Directory -Path (Join-Path $fixture 'tools') -Force | Out-Null
    Set-Content -LiteralPath (Join-Path $fixture 'tools/Start-HomeCloud.ps1') -Value '# fixture'
    $password = ConvertTo-SecureString 'fixture-only' -AsPlainText -Force
    $global:HomeCloudTaskTestAdmin=$false
    foreach ($name in @('SYSTEM','NT AUTHORITY\SYSTEM','Administrator','.\Administrator','LOCAL SERVICE','NETWORK SERVICE','DOMAIN\service')) {
        $global:HomeCloudTaskTestRegistered=$false
        $rejected=$false
        try { & $register -DeploymentRoot $fixture -JavaPath 'C:\fixture\java.exe' -Credential ([PSCredential]::new($name,$password)) | Out-Null } catch { $rejected=$_.Exception.Message -match 'dedicated.*non-administrator' }
        if (!$rejected -or $global:HomeCloudTaskTestRegistered) { throw "Privileged account accepted: $name" }
    }
    $credential=[PSCredential]::new('.\homecloud-test',$password)
    $global:HomeCloudTaskTestAdmin=$true
    $rejected=$false
    try { & $register -DeploymentRoot $fixture -JavaPath 'C:\fixture\java.exe' -Credential $credential | Out-Null } catch { $rejected=$_.Exception.Message -match 'non-administrator' }
    if (!$rejected) { throw 'Administrators member accepted.' }
    $global:HomeCloudTaskTestAdmin=$false
    & $register -DeploymentRoot ($fixture + '\') -JavaPath 'C:\fixture\java.exe' -Credential $credential | Out-Null
    if (!$global:HomeCloudTaskTestRegistered -or !$global:HomeCloudTaskTestArguments.Contains('-DeploymentRoot "' + $fixture + '" -JavaPath')) { throw 'Trailing-slash argument normalization failed.' }
    Write-Output 'PASS task service identities, local Administrators membership, nonlocal denial and trailing-slash quoting'
} finally {
    Remove-Variable HomeCloudTaskTestAdmin,HomeCloudTaskTestRegistered,HomeCloudTaskTestArguments -Scope Global -ErrorAction SilentlyContinue
    $resolved=[IO.Path]::GetFullPath($fixture)
    $tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
    if (!$resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or (Split-Path $resolved -Leaf) -notmatch '^homecloud-task-[a-f0-9]{32}$') { throw 'Unsafe fixture cleanup path.' }
    $pending = [Collections.Generic.Stack[string]]::new()
        $pending.Push($resolved)
        while ($pending.Count -gt 0) {
            $entry = Get-Item -LiteralPath $pending.Pop() -Force
            if (($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Refusing fixture cleanup through a reparse point.' }
            if ($entry.PSIsContainer) { foreach ($child in Get-ChildItem -LiteralPath $entry.FullName -Force) { $pending.Push($child.FullName) } }
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
}
