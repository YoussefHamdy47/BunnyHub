# Builds and serves the website as production would (strict CSP, no dev tools), on this computer only: http://127.0.0.1:3000 (public)
# and http://localhost:3000 (dashboard). Reads web/.env.local. Run from the Terminal panel:
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts/serve-local.ps1
Set-Location (Split-Path -Parent $PSScriptRoot)
npm.cmd run build
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
npm.cmd run start -- -H 127.0.0.1
