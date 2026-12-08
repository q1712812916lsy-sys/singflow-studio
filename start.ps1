$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    $studioJarPath = Join-Path $PSScriptRoot 'backend\target\singflow-server-0.2.0.jar'
    if (-not (Test-Path -LiteralPath $studioJarPath)) { throw 'Run build.ps1 first.' }
    Write-Host 'Singflow Studio: http://127.0.0.1:8710'
    java -jar $studioJarPath
} finally { Pop-Location }
