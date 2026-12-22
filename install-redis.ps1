# Local Docker Desktop only. Reuse the existing password on subsequent runs.
$ErrorActionPreference = 'Stop'
$config = Join-Path $PSScriptRoot '.env.redis'
if (!(Test-Path -LiteralPath $config)) {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $password = [BitConverter]::ToString($bytes).Replace('-', '')
    $stream = [IO.File]::Open($config, [IO.FileMode]::CreateNew)
    try {
        $data = [Text.Encoding]::ASCII.GetBytes("requirepass $password`n")
        $stream.Write($data, 0, $data.Length)
    } finally { $stream.Dispose() }
}
if ([IO.File]::ReadAllText($config) -notmatch '\Arequirepass [A-Fa-f0-9]{64}\r?\n?\z') {
    throw 'Expected a single requirepass directive with a 64-character hex password in .env.redis'
}
docker --context desktop-linux compose -f (Join-Path $PSScriptRoot 'compose.yaml') up -d --no-deps --wait --wait-timeout 90 redis
if ($LASTEXITCODE) { throw 'Redis startup failed' }
