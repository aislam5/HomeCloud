param([Parameter(Mandatory)][string]$ReleaseDirectory, [switch]$KeepFixture)

# This harness creates every database and storage path it touches. It never provisions a service or Tailscale.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$release = (Resolve-Path -LiteralPath $ReleaseDirectory).Path
$jar = Join-Path $release 'homecloud.jar'
if (!(Test-Path -LiteralPath $jar)) { throw 'Build a deployment release first.' }
$manifest = (Get-Content -LiteralPath (Join-Path $release 'SHA256SUMS') -Raw).Trim()
if ($manifest -notmatch '^([A-Fa-f0-9]{64})\s+\*?homecloud\.jar$') { throw 'Invalid release checksum manifest.' }
$expected = $Matches[1]
if ((Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash -ne $expected) { throw 'Release checksum mismatch.' }
$run = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-deployment-test-' + [guid]::NewGuid())
$data = Join-Path $run 'postgres'
$storage = Join-Path $run 'storage'
$passwordFile = Join-Path $run 'init-password'
$setupPassword = [guid]::NewGuid().ToString('N')
$appPassword = [guid]::NewGuid().ToString('N')
$script:database = 'homecloud_prod'
$saved = @{}
foreach ($name in @('PGPASSWORD','PGHOSTADDR','PGSERVICE','PGSERVICEFILE','PGOPTIONS','PGSSLMODE','PGPASSFILE')) {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    [Environment]::SetEnvironmentVariable($name, $null, 'Process')
}
function Checked([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed ($LASTEXITCODE)." }
}
function Free-Port {
    $socket = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    $socket.Start(); $port = $socket.LocalEndpoint.Port; $socket.Stop(); return $port
}
$pgPort = Free-Port
$appPort = Free-Port
$base = "http://127.0.0.1:$appPort"
$handler = [Net.Http.HttpClientHandler]::new()
$handler.UseCookies = $false
$client = [Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(10)
$script:cookie = $null
$script:token = $null
$script:app = $null
function Request([string]$Method, [string]$Path, [int]$Status, $Content = $null, [switch]$Csrf) {
    $request = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::new($Method), "$base$Path")
    try {
        if ($script:cookie) { $request.Headers.Add('Cookie', $script:cookie) }
        if ($Csrf) { $request.Headers.Add($script:token.headerName, $script:token.token) }
        if ($null -ne $Content) { $request.Content = $Content }
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        if ([int]$response.StatusCode -ne $Status) {
            $actualStatus = [int]$response.StatusCode
            $response.Dispose()
            throw "$Method $Path expected $Status, received $actualStatus."
        }
        if ($response.Headers.Contains('Set-Cookie')) {
            foreach ($value in $response.Headers.GetValues('Set-Cookie')) {
                if ($value -match '^JSESSIONID=') {
                    if ($value -notmatch '(?i);\s*Secure' -or $value -notmatch '(?i);\s*HttpOnly' -or $value -notmatch '(?i);\s*SameSite=Lax(?:;|$)') { throw 'Cookie security flags missing.' }
                    $script:cookie = ($value -split ';')[0]
                }
            }
        }
        return $response
    } finally { $request.Dispose() }
}
function Json-Content($Value) { return [Net.Http.StringContent]::new(($Value | ConvertTo-Json -Compress), [Text.Encoding]::UTF8, 'application/json') }
function Refresh-Csrf {
    $response = Request GET '/api/v1/auth/csrf' 200
    try { $script:token = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json } finally { $response.Dispose() }
}
function Stop-App {
    if ($script:app -and !$script:app.HasExited) { $script:app.Kill(); $script:app.WaitForExit() }
    if ($script:app) { $script:app.Dispose(); $script:app = $null }
}
function Start-App {
    $psi = [Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = (Get-Command java).Source
    $psi.Arguments = '-jar "' + $jar + '"'
    $psi.WorkingDirectory = $run
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.EnvironmentVariables.Clear()
    foreach ($name in @('SystemRoot','WINDIR','PATH','TEMP','TMP','USERPROFILE','LOCALAPPDATA','APPDATA')) {
        $value = [Environment]::GetEnvironmentVariable($name, 'Process')
        if ($value) { $psi.EnvironmentVariables[$name] = $value }
    }
    $psi.EnvironmentVariables['SPRING_PROFILES_ACTIVE'] = 'production'
    $psi.EnvironmentVariables['SERVER_PORT'] = "$appPort"
    $psi.EnvironmentVariables['HOMECLOUD_DB_URL'] = "jdbc:postgresql://127.0.0.1:$pgPort/$script:database"
    $psi.EnvironmentVariables['HOMECLOUD_DB_USER'] = 'homecloud_prod'
    $psi.EnvironmentVariables['HOMECLOUD_DB_PASSWORD'] = $appPassword
    $psi.EnvironmentVariables['HOMECLOUD_STORAGE_ROOT'] = $storage
    $script:app = [Diagnostics.Process]::Start($psi)
    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($script:app.HasExited) { throw 'Packaged application exited during startup.' }
        try { $response = Request GET '/api/v1/health' 200; $response.Dispose(); return } catch { Start-Sleep -Milliseconds 500 }
    }
    throw 'Packaged application startup timed out.'
}
try {
    New-Item -ItemType Directory -Path $run | Out-Null
    Set-Content -LiteralPath $passwordFile -Value $setupPassword -Encoding ASCII
    Checked initdb @('-D',$data,'-U','homecloud_setup','-A','scram-sha-256',"--pwfile=$passwordFile",'-E','UTF8','--no-instructions')
    Remove-Item -LiteralPath $passwordFile
    Checked pg_ctl @('-D',$data,'-l',(Join-Path $run 'postgres.log'),'-o',"-h 127.0.0.1 -p $pgPort",'-w','start')
    $env:PGPASSWORD = $setupPassword
    "CREATE ROLE homecloud_prod LOGIN PASSWORD '$appPassword';" | psql -X -v ON_ERROR_STOP=1 -h 127.0.0.1 -p $pgPort -U homecloud_setup -d postgres
    if ($LASTEXITCODE -ne 0) { throw 'Role creation failed.' }
    Checked createdb @('-h','127.0.0.1','-p',"$pgPort",'-U','homecloud_setup','-O','homecloud_prod','homecloud_prod')
    Start-App
    $response = Request GET '/' 200
    try {
        $html = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        if ($response.Content.Headers.ContentType.MediaType -ne 'text/html') { throw 'UI has wrong MIME type.' }
        $asset = [regex]::Match($html, 'src="(/assets/[^" ]+\.js)"').Groups[1].Value
        if (!$asset) { throw 'Packaged UI script missing.' }
    } finally { $response.Dispose() }
    $response = Request GET $asset 200
    try { if ($response.Content.Headers.ContentType.MediaType -notmatch 'javascript') { throw 'Script MIME type incorrect.' } } finally { $response.Dispose() }
    (Request GET '/application.properties' 401).Dispose()
    (Request GET '/api/v1/files' 401).Dispose()
    (Request POST '/api/v1/auth/register' 403 (Json-Content @{username='deployment';email='deployment@example.test';password='Deployment-test-password'})).Dispose()
    Refresh-Csrf
    (Request POST '/api/v1/auth/register' 201 (Json-Content @{username='deployment';email='deployment@example.test';password='Deployment-test-password'}) -Csrf).Dispose()
    (Request POST '/api/v1/auth/login' 200 (Json-Content @{username='deployment';password='Deployment-test-password'}) -Csrf).Dispose()
    Refresh-Csrf
    (Request GET '/application.properties' 403).Dispose()
    $bytes = [Text.Encoding]::UTF8.GetBytes('isolated deployment persistence fixture')
    $multipart = [Net.Http.MultipartFormDataContent]::new()
    $multipart.Add([Net.Http.ByteArrayContent]::new($bytes), 'file', 'deployment.txt')
    $response = Request POST '/api/v1/files' 201 $multipart -Csrf
    try { $file = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json } finally { $response.Dispose() }
    Stop-App
    $script:cookie = $null
    Start-App
    Refresh-Csrf
    (Request POST '/api/v1/auth/login' 200 (Json-Content @{username='deployment';password='Deployment-test-password'}) -Csrf).Dispose()
    $response = Request GET "/api/v1/files/$($file.id)/download" 200
    try {
        $download = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
        if ([Convert]::ToBase64String($download) -ne [Convert]::ToBase64String($bytes)) { throw 'Restart changed file bytes.' }
    } finally { $response.Dispose() }
    # Quiesce the only writer before capturing the paired metadata and complete storage tree.
    Stop-App
    $backup = Join-Path $run 'backup'
    New-Item -ItemType Directory -Path $backup | Out-Null
    $dump = Join-Path $backup 'database.dump'
    $env:PGPASSWORD = $appPassword
    Checked pg_dump @('-h','127.0.0.1','-p',"$pgPort",'-U','homecloud_prod','-d','homecloud_prod','-Fc','-f',$dump)
    Copy-Item -LiteralPath $storage -Destination (Join-Path $backup 'storage') -Recurse
    $env:PGPASSWORD = $setupPassword
    Checked createdb @('-h','127.0.0.1','-p',"$pgPort",'-U','homecloud_setup','-O','homecloud_prod','homecloud_restore')
    $env:PGPASSWORD = $appPassword
    Checked pg_restore @('-h','127.0.0.1','-p',"$pgPort",'-U','homecloud_prod','-d','homecloud_restore','--exit-on-error','--no-owner','--no-privileges',$dump)
    $storage = Join-Path $run 'restored-storage'
    Copy-Item -LiteralPath (Join-Path $backup 'storage') -Destination $storage -Recurse
    $script:database = 'homecloud_restore'
    $script:cookie = $null
    Start-App
    Refresh-Csrf
    (Request POST '/api/v1/auth/login' 200 (Json-Content @{username='deployment';password='Deployment-test-password'}) -Csrf).Dispose()
    $response = Request GET "/api/v1/files/$($file.id)/download" 200
    try {
        $restored = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
        if ([Convert]::ToBase64String($restored) -ne [Convert]::ToBase64String($bytes)) { throw 'Restore changed file bytes.' }
    } finally { $response.Dispose() }
    Write-Host 'PASS: packaged UI/assets, API denial, CSRF, Secure cookies, upload, restart and restored download byte persistence.'
    Write-Host 'Desktop reboot, Scheduled Task identity and Tailscale HTTPS require the documented separate checks.'
} finally {
    $safeToClean = $true
    Stop-App
    $client.Dispose(); $handler.Dispose()
    if (Test-Path -LiteralPath $passwordFile) { Remove-Item -LiteralPath $passwordFile }
    if (Test-Path -LiteralPath (Join-Path $data 'PG_VERSION')) {
        & pg_ctl -D $data status *> $null
        if ($LASTEXITCODE -eq 0) {
            & pg_ctl -D $data -m fast -w stop
            if ($LASTEXITCODE -ne 0) { $safeToClean = $false }
        } elseif ($LASTEXITCODE -ne 3) { $safeToClean = $false }
    }
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    if ($KeepFixture -or !$safeToClean) {
        Write-Host "Disposable deployment test directory retained: $run"
    } elseif (Test-Path -LiteralPath $run) {
        # Only delete the fresh fixture allocated by this invocation; never follow links.
        $resolvedRun = (Resolve-Path -LiteralPath $run).Path
        $tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
        if ($resolvedRun -ne [IO.Path]::GetFullPath($run) -or
            !$resolvedRun.StartsWith($tempRoot, [StringComparison]::OrdinalIgnoreCase) -or
            [IO.Path]::GetFileName($resolvedRun) -notmatch '^homecloud-deployment-test-[a-f0-9-]{36}$') {
            throw 'Refusing to clean an unexpected fixture path.'
        }
        $pending = [Collections.Generic.Stack[string]]::new()
        $pending.Push($resolvedRun)
        while ($pending.Count -gt 0) {
            $item = Get-Item -LiteralPath $pending.Pop() -Force
            if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
                throw "Fixture retained because it contains a reparse point: $($item.FullName)"
            }
            if ($item.PSIsContainer) {
                foreach ($child in Get-ChildItem -LiteralPath $item.FullName -Force) { $pending.Push($child.FullName) }
            }
        }
        Remove-Item -LiteralPath $resolvedRun -Recurse -Force
        Write-Host 'Disposable deployment test directory removed.'
    }
}
