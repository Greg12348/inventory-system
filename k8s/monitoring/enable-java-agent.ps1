# Preview: .\enable-java-agent.ps1 -Service submission,inventory,auth
# Add -Apply to roll out the selected deployments on Docker Desktop.
param(
    [Parameter(Mandatory)]
    [ValidateSet('submission','inventory','auth','approval','aggregation')]
    [string[]]$Service,
    [switch]$Apply,
    [string]$Kubectl = 'kubectl'
)
$ErrorActionPreference = 'Stop'
$template = Get-Content (Join-Path $PSScriptRoot 'java-agent.patch.yaml') -Raw
$target = @('--context','docker-desktop','--namespace','inventory')
$mode = if ($Apply) { 'none' } else { 'server' }
$file = [IO.Path]::GetTempFileName()
try {
    foreach ($app in $Service) {
        $name = $app.ToLowerInvariant()
        [IO.File]::WriteAllText($file, $template.Replace('__APP__', $name))
        & $Kubectl @target patch deployment "$name-service" --type strategic --patch-file $file --dry-run=$mode
        if ($LASTEXITCODE) { throw "Agent patch failed for $name" }
        if ($Apply) {
            & $Kubectl @target rollout status "deployment/$name-service" --timeout=5m
            if ($LASTEXITCODE) { throw "Rollout failed for $name" }
        }
    }
} finally {
    [IO.File]::Delete($file)
}
