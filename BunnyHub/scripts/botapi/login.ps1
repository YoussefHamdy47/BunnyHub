# Phase 3 login test without a website (docs/WEBSITE_DESIGN.md section 17, phase 3, step 4).
#   1. .\scripts\botapi\login.ps1 -Start -StateFile <path>
#        Prints the Discord authorize URL for the test app (redirect http://localhost:3000/auth/callback) and keeps the
#        PKCE verifier in -StateFile. Log in in a browser; the localhost page won't load, which is expected.
#   2. .\scripts\botapi\login.ps1 -Code <code from the address bar> -StateFile <path> -GuildId <server id>
#        Calls /auth/exchange, keeps the session token in memory only (never printed), shows /session, /guilds and
#        /guilds/{GuildId}, then the refusal checks, and logs the session out. The state file is deleted first.
param(
    [switch]$Start,
    [string]$Code,
    [Parameter(Mandatory = $true)][string]$StateFile,
    [string]$GuildId,
    [string]$EnvFile = '',
    [string]$BaseUrl = 'http://127.0.0.1:8081'
)
$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 leaves $PSScriptRoot empty inside param() defaults.
if (-not $EnvFile) { $EnvFile = Join-Path $PSScriptRoot '..\..\.env.test' }
Import-Module (Join-Path $PSScriptRoot 'BotApi.psm1') -Force
$redirect = 'http://localhost:3000/auth/callback'

function New-Random([int]$Count) {
    $b = New-Object byte[] $Count
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    [Convert]::ToBase64String($b).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

if ($Start) {
    # The bot token's first part is the application ID, base64; nothing else of the token is read or shown.
    $line = Get-Content -Path $EnvFile | Where-Object { $_ -like 'TOKEN=*' } | Select-Object -First 1
    $first = ($line -replace '^TOKEN=', '').Trim().Split('.')[0]
    $pad = $first + ('=' * ((4 - $first.Length % 4) % 4))
    $clientId = [Text.Encoding]::ASCII.GetString([Convert]::FromBase64String($pad))
    $verifier = New-Random 32
    $state = New-Random 32
    $sha = [Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::ASCII.GetBytes($verifier))
    $challenge = [Convert]::ToBase64String($sha).TrimEnd('=').Replace('+', '-').Replace('/', '_')
    Set-Content -Path $StateFile -Value $verifier -NoNewline -Encoding ascii
    $url = 'https://discord.com/oauth2/authorize?response_type=code&client_id=' + $clientId + '&scope=identify%20guilds' +
           '&redirect_uri=' + [Uri]::EscapeDataString($redirect) + '&state=' + $state +
           '&code_challenge=' + $challenge + '&code_challenge_method=S256'
    "Open this URL, approve, then copy the code parameter from the address bar:"
    $url
    return
}

if (-not $Code) { throw 'Give -Start, or -Code with the code from the address bar.' }
$verifier = (Get-Content -Raw -Path $StateFile).Trim()
Remove-Item -Path $StateFile -Force
$key = Get-BotApiKey -EnvFile $EnvFile

function Show($label, $r) { "[$label] HTTP $($r.Status) in $($r.Ms) ms"; if ($r.Body) { $r.Body } ; '' }

$body = (@{ code = $Code; codeVerifier = $verifier; redirectUri = $redirect } | ConvertTo-Json -Compress)
$exchange = Invoke-BotApi -Target '/internal/v1/auth/exchange' -Method POST -Body $body -Key $key -BaseUrl $BaseUrl
if ($exchange.Status -ne 200) { Show 'exchange' $exchange; return }
$json = $exchange.Body | ConvertFrom-Json
$session = $json.sessionToken
$redacted = $exchange.Body.Replace($session, '<session token, kept in memory only>')
"[exchange] HTTP $($exchange.Status) in $($exchange.Ms) ms"; $redacted; ''

Show 'GET /session' (Invoke-BotApi -Target '/internal/v1/session' -Session $session -Key $key -BaseUrl $BaseUrl)
$guilds = Invoke-BotApi -Target '/internal/v1/guilds' -Session $session -Key $key -BaseUrl $BaseUrl
Show 'GET /guilds' $guilds
if ($GuildId) { Show "GET /guilds/$GuildId" (Invoke-BotApi -Target "/internal/v1/guilds/$GuildId" -Session $session -Key $key -BaseUrl $BaseUrl) }

'--- refusals ---'
Show 'replayed exchange code' (Invoke-BotApi -Target '/internal/v1/auth/exchange' -Method POST -Body $body -Key $key -BaseUrl $BaseUrl)
Show 'forged session token' (Invoke-BotApi -Target '/internal/v1/session' -Session (New-Random 32) -Key $key -BaseUrl $BaseUrl)
Show 'malformed session token' (Invoke-BotApi -Target '/internal/v1/session' -Session 'not-a-session' -Key $key -BaseUrl $BaseUrl)
Show "someone else's server id (not in my login)" (Invoke-BotApi -Target '/internal/v1/guilds/1554114740001964140' -Session $session -Key $key -BaseUrl $BaseUrl)
foreach ($g in ($guilds.Body | ConvertFrom-Json).guilds) {
    if ($g.id -ne $GuildId) {
        $r = Invoke-BotApi -Target "/internal/v1/guilds/$($g.id)" -Session $session -Key $key -BaseUrl $BaseUrl
        "[other server $($g.id), botPresent=$($g.botPresent)] HTTP $($r.Status) $(if ($r.Status -ne 200) { $r.Body } else { '(page returned)' })"
    }
}
''
$codes = @{}
for ($i = 0; $i -lt 45; $i++) {
    $s = (Invoke-BotApi -Target '/internal/v1/session' -Session $session -Key $key -BaseUrl $BaseUrl).Status
    $codes[$s] = 1 + [int]$codes[$s]
}
"[user-read burst: 45 calls] " + (($codes.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Name) x $($_.Value)" }) -join ', ')
Start-Sleep -Seconds 1
'--- logout ---'
Show 'DELETE /session' (Invoke-BotApi -Target '/internal/v1/session' -Method DELETE -Session $session -Key $key -BaseUrl $BaseUrl)
Show 'the logged-out (expired) token again' (Invoke-BotApi -Target '/internal/v1/session' -Session $session -Key $key -BaseUrl $BaseUrl)
$session = $null
