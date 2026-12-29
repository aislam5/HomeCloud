[CmdletBinding()]
param([Parameter(Mandatory)][string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = Split-Path $PSScriptRoot -Parent
$destination = [IO.Path]::GetFullPath($OutputDirectory)
if (Test-Path -LiteralPath $destination) { throw 'OutputDirectory must be a new release directory.' }
function Invoke-Checked([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE" }
}
Push-Location $repo
try {
    $commit = (& git rev-parse HEAD)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot identify source commit.' }
    $sourceDirty = [bool](& git status --porcelain)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot identify source status.' }
    Set-Location (Join-Path $repo 'frontend')
    Invoke-Checked npm.cmd @('ci')
    Invoke-Checked npm.cmd @('test')
    Invoke-Checked npm.cmd @('run', 'build')
    Set-Location (Join-Path $repo 'backend')
    Invoke-Checked .\mvnw.cmd @('-B', 'clean', 'test')
    $static = Join-Path $repo 'backend/target/classes/static'
    New-Item -ItemType Directory -Path $static | Out-Null
    Copy-Item -Path (Join-Path $repo 'frontend/dist/*') -Destination $static -Recurse
    # No clean here: preserve only the freshly built UI in target/classes.
    Invoke-Checked .\mvnw.cmd @('-B', 'package', '-Dmaven.test.skip=true')
    $jars = @(Get-ChildItem -LiteralPath (Join-Path $repo 'backend/target') -File -Filter '*.jar')
    if ($jars.Count -ne 1) { throw 'Expected exactly one packaged JAR in backend/target.' }
    New-Item -ItemType Directory -Path $destination | Out-Null
    Copy-Item -LiteralPath $jars[0].FullName -Destination (Join-Path $destination 'homecloud.jar')
    $hash = (Get-FileHash -LiteralPath (Join-Path $destination 'homecloud.jar') -Algorithm SHA256).Hash.ToLowerInvariant()
    Set-Content -LiteralPath (Join-Path $destination 'SHA256SUMS') -Value "$hash  homecloud.jar" -Encoding ASCII
    $manifest = @{ schemaVersion = 1; commit = $commit.Trim(); sourceDirty = $sourceDirty; builtAtUtc = [DateTime]::UtcNow.ToString('o'); jar = 'homecloud.jar'; sha256 = $hash } |
        ConvertTo-Json
    [IO.File]::WriteAllText((Join-Path $destination 'release.json'), $manifest, [Text.UTF8Encoding]::new($false))
    Write-Host "Release built at $destination"
} finally { Pop-Location }
