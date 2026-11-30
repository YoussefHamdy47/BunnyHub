# One signed Bot API call against the local test bot, or a check of the shared signing vector.
#   .\scripts\botapi\call.ps1 /internal/v1/public/free
#   .\scripts\botapi\call.ps1 /internal/v1/public/free -Mode unsigned
#   .\scripts\botapi\call.ps1 -CheckVector
param(
    [string]$Target = '/internal/v1/health',
    [string]$Method = 'GET',
    [string]$Body = '',
    [ValidateSet('signed', 'unsigned', 'tampered')][string]$Mode = 'signed',
    [string]$BaseUrl = 'http://127.0.0.1:8081',
    [switch]$CheckVector
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'BotApi.psm1') -Force

if ($CheckVector) {
    $v = Get-Content -Raw -Path (Join-Path $PSScriptRoot '..\..\contract\signing-vector.json') | ConvertFrom-Json
    $canonical = Get-BotApiCanonical $v.time $v.nonce $v.method $v.target $v.body $v.session
    $signature = Get-BotApiSignature ([Convert]::FromBase64String($v.keyBase64)) $canonical
    "canonical matches: $($canonical -ceq $v.canonical)"
    "signature matches: $($signature -ceq $v.signature)"
    return
}

$r = Invoke-BotApi -Target $Target -Method $Method -Body $Body -Mode $Mode -BaseUrl $BaseUrl
"$Mode $Method $($r.Target) -> HTTP $($r.Status) in $($r.Ms) ms, $($r.Body.Length) bytes"
if ($r.Body) { $r.Body }
