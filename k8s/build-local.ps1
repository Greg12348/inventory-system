# Run after mvn -o -DskipTests package. Docker Desktop's built-in single-node kind cluster only.
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $images = foreach ($name in 'inventory','submission','approval','aggregation') {
        $module = if ($name -eq 'inventory') { 'inventory-service' } else { "adjustment-$name-service" }
        $image = "inventory/$name-service:dev-1"
        $target = "$module/target"
        $jar = @(Get-ChildItem -LiteralPath $target -Filter "$module-*.jar")
        if ($jar.Count -ne 1) { throw "Expected one packaged JAR for $module" }
        docker --context desktop-linux build -f k8s/Dockerfile --build-arg "JAR=$($jar[0].Name)" -t $image $target | Out-Host
        if ($LASTEXITCODE) { throw "Failed building $image" }
        $image
    }
    docker --context desktop-linux pull haproxy:3.2-alpine
    if ($LASTEXITCODE) { throw 'Cannot pull TCP relay' }
    # Use a binary-safe pipe with Windows PowerShell 5.
    $tags = ($images + 'haproxy:3.2-alpine') -join ' '
    cmd.exe /d /c "docker --context desktop-linux save $tags | docker --context desktop-linux exec -i desktop-control-plane ctr -n k8s.io images import --platform linux/amd64 -"
    if ($LASTEXITCODE) { throw 'Local image import failed' }
} finally {
    Pop-Location
}
