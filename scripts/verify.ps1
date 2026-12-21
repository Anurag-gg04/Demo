$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
& .\mvnw.cmd clean verify
if ($LASTEXITCODE -ne 0) { throw 'Java verification failed' }
& node --check src/main/resources/static/js/app.js
if ($LASTEXITCODE -ne 0) { throw 'Application JavaScript syntax failed' }
& node --check src/main/resources/static/js/login.js
if ($LASTEXITCODE -ne 0) { throw 'Login JavaScript syntax failed' }
& docker compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Compose configuration failed' }
& docker compose up --build -d
if ($LASTEXITCODE -ne 0) { throw 'Container deployment failed' }
& docker compose ps
Write-Host 'Run tests/browser.mjs, tests/security.mjs and tests/restart.mjs against the private presentation configuration.'
