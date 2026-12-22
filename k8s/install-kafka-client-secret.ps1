# Local Docker Desktop only. Read only the credentials needed by this service.
param(
    [Parameter(Mandatory)]
    [ValidateSet('approval', 'aggregation')]
    [string]$Service
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$kafkaFile = ".env.kafka/$Service.properties"
$sources = @{
    'MYSQL_PASSWORD' = '.env'
    'kafka.oauth.secret' = $kafkaFile
}
if ($Service -eq 'approval') {
    $sources['APPROVAL_CLIENT_SECRET'] = '.env.approval'
} else {
    $sources['kafka.dlt.secret'] = $kafkaFile
    $sources['kafka.aggregate.secret'] = $kafkaFile
}
$data = @{}
foreach ($entry in $sources.GetEnumerator()) {
    $prefix = $entry.Key + '='
    $lines = @(Get-Content -LiteralPath (Join-Path $root $entry.Value) -Encoding UTF8 |
        Where-Object { $_.StartsWith($prefix, [StringComparison]::Ordinal) })
    if ($lines.Count -ne 1 -or $lines[0].Length -eq $prefix.Length) {
        throw "Expected one non-empty value for $($entry.Key)"
    }
    $value = $lines[0].Substring($prefix.Length)
    $data[$entry.Key] = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($value))
}
$truststore = Join-Path $root '.env.kafka/broker/trust.p12'
$data['trust.p12'] = [Convert]::ToBase64String([IO.File]::ReadAllBytes($truststore))
$manifest = @{
    apiVersion = 'v1'
    kind = 'Secret'
    metadata = @{ name = "$Service-dev"; namespace = 'inventory' }
    type = 'Opaque'
    data = $data
}
$manifest | ConvertTo-Json -Depth 5 |
    kubectl --context docker-desktop -n inventory apply --server-side -f -
if ($LASTEXITCODE) { throw "Failed to apply $Service-dev Secret" }
