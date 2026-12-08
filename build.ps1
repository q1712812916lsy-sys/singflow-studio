$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    Push-Location frontend
    try {
        npm.cmd ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'Frontend dependencies failed.' }
        npm.cmd test
        if ($LASTEXITCODE -ne 0) { throw 'Frontend geometry tests failed.' }
        npm.cmd run build
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
    } finally { Pop-Location }
    Push-Location backend
    try {
        mvn.cmd verify
        if ($LASTEXITCODE -ne 0) { throw 'Backend verification failed.' }
    } finally { Pop-Location }
    Write-Host 'Build complete: backend/target/singflow-server-0.2.0.jar'
} finally { Pop-Location }
