param([switch]$SkipBrowserInstall)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$runHome = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-release-' + [guid]::NewGuid())
$pgData = Join-Path $runHome 'postgres'
$passwordFile = Join-Path $runHome 'setup-password'
$setupPassword = [guid]::NewGuid().ToString('N')
$testPassword = [guid]::NewGuid().ToString('N')
$e2ePassword = [guid]::NewGuid().ToString('N')
$environmentNames = @('PGPASSWORD', 'HOMECLOUD_TEST_DB_URL', 'HOMECLOUD_TEST_DB_PASSWORD',
    'HOMECLOUD_E2E_DB_URL', 'HOMECLOUD_E2E_DB_USER', 'HOMECLOUD_E2E_DB_PASSWORD',
    'HOMECLOUD_E2E_ADMIN_PASSWORD', 'PGHOSTADDR', 'PGSERVICE', 'PGSERVICEFILE', 'PGOPTIONS',
    'PGSSLMODE', 'PGPASSFILE')
$previousEnvironment = @{}
foreach ($name in $environmentNames) {
    $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

function Invoke-Checked {
    param([string]$Command, [string[]]$Arguments)
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE" }
}

$listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$listener.Start()
$port = $listener.LocalEndpoint.Port
$listener.Stop()
New-Item -ItemType Directory -Path $runHome | Out-Null
Push-Location $repoRoot
try {
    foreach ($name in @('PGHOSTADDR', 'PGSERVICE', 'PGSERVICEFILE', 'PGOPTIONS', 'PGSSLMODE', 'PGPASSFILE')) {
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
    Set-Content -LiteralPath $passwordFile -Value $setupPassword -Encoding ASCII
    Invoke-Checked initdb @('-D', $pgData, '-U', 'homecloud_setup', '-A', 'scram-sha-256',
        "--pwfile=$passwordFile", '-E', 'UTF8', '--no-instructions')
    Remove-Item -LiteralPath $passwordFile
    Invoke-Checked pg_ctl @('-D', $pgData, '-l', (Join-Path $runHome 'postgres.log'),
        '-o', "-h 127.0.0.1 -p $port", '-w', 'start')
    $env:PGPASSWORD = $setupPassword
    @"
CREATE ROLE homecloud_test LOGIN PASSWORD '$testPassword';
CREATE ROLE homecloud_e2e LOGIN PASSWORD '$e2ePassword';
"@ | psql -X -v ON_ERROR_STOP=1 -h 127.0.0.1 -p $port -U homecloud_setup -d postgres
    if ($LASTEXITCODE -ne 0) { throw 'Test role provisioning failed.' }
    foreach ($database in @('homecloud_test', 'homecloud_e2e')) {
        Invoke-Checked createdb @('-h', '127.0.0.1', '-p', "$port", '-U', 'homecloud_setup',
            '-O', $database, $database)
    }
    [Environment]::SetEnvironmentVariable('PGPASSWORD', $previousEnvironment['PGPASSWORD'], 'Process')
    $env:HOMECLOUD_TEST_DB_URL = "jdbc:postgresql://127.0.0.1:$port/homecloud_test"
    $env:HOMECLOUD_TEST_DB_PASSWORD = $testPassword
    $env:HOMECLOUD_E2E_DB_URL = "jdbc:postgresql://127.0.0.1:$port/homecloud_e2e"
    $env:HOMECLOUD_E2E_DB_USER = 'homecloud_e2e'
    $env:HOMECLOUD_E2E_DB_PASSWORD = $e2ePassword
    $env:HOMECLOUD_E2E_ADMIN_PASSWORD = 'E2E-' + [guid]::NewGuid().ToString('N')

    Set-Location (Join-Path $repoRoot 'backend')
    Invoke-Checked .\mvnw.cmd @('-B', 'clean', 'verify')
    Set-Location (Join-Path $repoRoot 'frontend')
    if (!(Test-Path -LiteralPath 'node_modules')) { Invoke-Checked npm.cmd @('ci') }
    Invoke-Checked npm.cmd @('ls', '--depth=0')
    Invoke-Checked npm.cmd @('test')
    Invoke-Checked npm.cmd @('run', 'build')
    if (!$SkipBrowserInstall) { Invoke-Checked npm.cmd @('exec', '--', 'playwright', 'install', 'chromium') }
    Invoke-Checked npm.cmd @('run', 'test:e2e')
} finally {
    if (Test-Path -LiteralPath $passwordFile) { Remove-Item -LiteralPath $passwordFile }
    if (Test-Path -LiteralPath (Join-Path $pgData 'PG_VERSION')) {
        & pg_ctl -D $pgData status *> $null
        if ($LASTEXITCODE -eq 0) { & pg_ctl -D $pgData -m fast -w stop }
    }
    foreach ($name in $environmentNames) {
        [Environment]::SetEnvironmentVariable($name, $previousEnvironment[$name], 'Process')
    }
    Pop-Location
    Write-Host "Disposable release run directory: $runHome"
}
