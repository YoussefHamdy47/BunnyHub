# Phase 3c live check of the write endpoints (docs/WEBSITE_DESIGN.md section 17, phase 3), test bot and test server only.
#   1. .\scripts\botapi\login.ps1 -Start -StateFile <path>    (log in with the test app; copy the code from the address bar)
#   2. .\scripts\botapi\writes.ps1 -Code <code> -StateFile <path> -GuildId <test server id>
# Logs in (the session token stays in memory, never printed), then: every write through the API with a pause to check
# Discord's /free-games dashboard; Discord -> API (a new v, and the old v gets 409); the pentest (a server you don't
# manage, foreign channel and role, two writes racing with one v, setup-everything and test-DM floods, a replayed
# write); page counts; then logs out. Press Enter at each pause; Ctrl-C stops the run.
param(
    [string]$Code,
    [string]$StateFile,
    # -TokenFile: a session token in a file instead of a login (read, then deleted); -NoPause: no Enter prompts, the
    # state each check is about is printed from GET /guilds/{id} instead (the same view Discord's dashboard reads).
    [string]$TokenFile,
    [switch]$NoPause,
    [Parameter(Mandatory = $true)][string]$GuildId,
    [string]$EnvFile = '',
    [string]$BaseUrl = 'http://127.0.0.1:8081'
)
$ErrorActionPreference = 'Stop'
if (-not $EnvFile) { $EnvFile = Join-Path $PSScriptRoot '..\..\.env.test' }
Import-Module (Join-Path $PSScriptRoot 'BotApi.psm1') -Force
Add-Type -AssemblyName System.Net.Http
$redirect = 'http://localhost:3000/auth/callback'
$key = Get-BotApiKey -EnvFile $EnvFile

function Call([string]$Method, [string]$Target, [string]$Body = '', [switch]$NoSession) {
    $s = if ($NoSession) { '' } else { $script:session }
    Invoke-BotApi -Target $Target -Method $Method -Body $Body -Session $s -Key $key -BaseUrl $BaseUrl
}
# Prints the status and the message (never the whole server page); returns the parsed body.
function Show([string]$Label, $R) {
    $msg = ''
    $json = $null
    if ($R.Body) { try { $json = $R.Body | ConvertFrom-Json } catch { } }
    if ($json -and $json.message) { $msg = $json.message } elseif ($json -and $json.error) { $msg = $json.error }
    $v = if ($json -and $json.guild) { " v=$($json.guild.v)" } elseif ($json -and $json.v) { " v=$($json.v)" } else { '' }
    Write-Host "[$Label] HTTP $($R.Status) in $($R.Ms) ms$v  $msg"
    $json
}
function Page { (Call GET "/internal/v1/guilds/$GuildId").Body | ConvertFrom-Json }
function State {
    $p = Page
    $m = $p.sections | Where-Object { $_.id -eq 'mobile' }
    $l = ($m.launchers | ForEach-Object { "$($_.id)=$(if ($_.on) { "on ch $($_.channelId) role $($_.roleId)" } else { 'off' })" }) -join '; '
    $d = $p.dealsBoard
    $on = ($p.sections | Where-Object { $_.on } | ForEach-Object { $_.id }) -join ','
    Write-Host "    state: v=$($p.v) | mobile on=$($m.on) ch=$($m.channelId) role=$($m.roleId) [$l] | picker ch=$($p.rolePicker.channelId) | deals on=$($d.on) ch=$($d.channelId) style=$($d.style) role=$($d.roleId) | sections on: $on | changes=$($p.changes.Count)"
}
function Wait-Check([string]$Text) {
    Write-Host ''; Write-Host ">>> $Text" -ForegroundColor Yellow
    if ($NoPause) { State } else { [void](Read-Host 'Press Enter to continue') }
}

# ---- login ----
if ($TokenFile) {
    $script:session = (Get-Content -Raw -Path $TokenFile).Trim()
    Remove-Item -Path $TokenFile -Force
    "[session] from the token file (kept in memory only)"
} else {
    $verifier = (Get-Content -Raw -Path $StateFile).Trim()
    $exchange = Invoke-BotApi -Target '/internal/v1/auth/exchange' -Method POST -Key $key -BaseUrl $BaseUrl `
        -Body (@{ code = $Code; codeVerifier = $verifier; redirectUri = $redirect } | ConvertTo-Json -Compress)
    if ($exchange.Status -ne 200) { "[exchange] HTTP $($exchange.Status) $($exchange.Body)"; return }
    $script:session = ($exchange.Body | ConvertFrom-Json).sessionToken
    Remove-Item -Path $StateFile -Force
    "[exchange] HTTP 200, logged in (token kept in memory only)"
}
$g = Page
"Server: $($g.name)  v=$($g.v)  last changes: $($g.changes.Count)"
$channel = ($g.channels | Where-Object { $_.canPost } | Select-Object -First 1)
$blocked = ($g.channels | Where-Object { -not $_.canPost } | Select-Object -First 1)
$role = ($g.roles | Where-Object { $_.canPing } | Select-Object -First 1)
"Using channel #$($channel.name) ($($channel.id)), role @$($role.name) ($($role.id))" + $(if ($blocked) { ", a channel I can't post in: #$($blocked.name)" } else { '' })

# ---- API -> Discord ----
$r = Show 'PUT free-games/mobile' (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v; channelId = $channel.id; roleId = $role.id;
        launchers = @('android', 'ios'); reminderHours = 0; reminderPing = $false; keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress))
Wait-Check "Discord: /free-games setup should show Mobile on in #$($channel.name), pinging @$($role.name)."
$r = Show 'PUT channel-pings android' (Call PUT "/internal/v1/guilds/$GuildId/channel-pings" (@{ v = (Page).v; launcher = 'android'; roleId = $null } | ConvertTo-Json -Compress))
Wait-Check 'Discord: Launcher Pings should show Android posting without a ping (iOS still pings).'
$r = Show 'PUT role-picker' (Call PUT "/internal/v1/guilds/$GuildId/role-picker" (@{ v = (Page).v; channelId = $channel.id } | ConvertTo-Json -Compress))
Wait-Check "Discord: a role picker should have been posted in #$($channel.name)."
$r = Show 'PUT deals-board' (Call PUT "/internal/v1/guilds/$GuildId/deals-board" (@{ v = (Page).v; channelId = $channel.id; style = 'posts'; roleId = $null;
        pingStores = @(); pingEveryHours = 24 } | ConvertTo-Json -Compress))
Wait-Check "Discord: the dashboard's Deals Board line should say #$($channel.name)."
$r = Show 'DELETE deals-board' (Call DELETE "/internal/v1/guilds/$GuildId/deals-board" (@{ v = (Page).v } | ConvertTo-Json -Compress))
$r = Show 'POST deals-board/auto-setup' (Call POST "/internal/v1/guilds/$GuildId/deals-board/auto-setup" (@{ v = (Page).v } | ConvertTo-Json -Compress))
Wait-Check 'Discord: the Deals Board should be on in #deals pinging @Deals (off, then auto-setup).'
$r = Show 'DELETE free-games/mobile' (Call DELETE "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v } | ConvertTo-Json -Compress))
Wait-Check 'Discord: Mobile should be off again.'

# ---- Discord -> API ----
$old = (Page).v
"Current v=$old"
if ($NoPause) {
    "[Discord -> API] skipped: needs a click in Discord."
} else {
    Wait-Check 'Now change any setting in Discord''s /free-games dashboard (for example turn a launcher on or off).'
    $new = (Page).v
    "After your Discord change: v=$new (changed: $($new -ne $old))"
    $r = Show 'write with the old v (expect 409)' (Call DELETE "/internal/v1/guilds/$GuildId/deals-board" (@{ v = $old } | ConvertTo-Json -Compress))
}

# ---- refusals (422 with the shared reason) ----
$v = (Page).v
$r = Show 'foreign channel' (Call PUT "/internal/v1/guilds/$GuildId/role-picker" (@{ v = $v; channelId = '1554114740001964140' } | ConvertTo-Json -Compress))
$r = Show 'foreign role' (Call PUT "/internal/v1/guilds/$GuildId/channel-pings" (@{ v = $v; launcher = 'epic'; roleId = '1554114740001964141' } | ConvertTo-Json -Compress))
$r = Show '@everyone role' (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = $v; channelId = $channel.id; roleId = $GuildId;
        launchers = @('android'); reminderHours = 0; reminderPing = $false; keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress))
if ($blocked) {
    $r = Show "channel I can't post in" (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = $v; channelId = $blocked.id; roleId = $null;
            launchers = @('android'); reminderHours = 0; reminderPing = $false; keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress))
}
$r = Show 'server not in my login (expect 403)' (Call PUT "/internal/v1/guilds/1554114740001964140/role-picker" (@{ v = $v; channelId = $channel.id } | ConvertTo-Json -Compress))
$r = Show 'hand-edited: another section''s launcher (expect 400)' (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = $v; channelId = $channel.id;
        roleId = $null; launchers = @('steam'); reminderHours = 0; reminderPing = $false; keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress))
$r = Show 'hand-edited: reminder 12 h (expect 400)' (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = $v; channelId = $channel.id;
        roleId = $null; launchers = @('android'); reminderHours = 12; reminderPing = $false; keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress))
$r = Show 'hand-edited: extra field (expect 400)' (Call PUT "/internal/v1/guilds/$GuildId/role-picker" ('{"v":"' + $v + '","channelId":"' + $channel.id + '","admin":true}'))

# ---- race: two writes with the same v at once ----
$v = (Page).v
$client = New-Object System.Net.Http.HttpClient
$tasks = @()
foreach ($launchers in @(@('android'), @('ios'))) {
    $body = @{ v = $v; channelId = $channel.id; roleId = $null; launchers = $launchers; reminderHours = 0; reminderPing = $false
               keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress
    $target = "/internal/v1/guilds/$GuildId/free-games/mobile"
    $h = New-BotApiHeaders -Key $key -Method PUT -Target $target -Body $body -Session $script:session
    $msg = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Put, ($BaseUrl + $target))
    foreach ($n in $h.Keys) { [void]$msg.Headers.TryAddWithoutValidation($n, $h[$n]) }
    $msg.Content = New-Object System.Net.Http.StringContent($body, [Text.Encoding]::UTF8, 'application/json')
    $tasks += $client.SendAsync($msg)
}
[Threading.Tasks.Task]::WaitAll($tasks)
"[race: two writes, same v] " + (($tasks | ForEach-Object { [int]$_.Result.StatusCode }) -join ' and ')
$client.Dispose()
$r = Show 'turn Mobile off again' (Call DELETE "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v } | ConvertTo-Json -Compress))

# ---- a replayed write ----
$body = @{ v = (Page).v } | ConvertTo-Json -Compress
$target = "/internal/v1/guilds/$GuildId/free-games/mobile"
$h = New-BotApiHeaders -Key $key -Method DELETE -Target $target -Body $body -Session $script:session
$r = Show 'write' (Invoke-BotApi -Target $target -Method DELETE -Body $body -Replay $h -BaseUrl $BaseUrl)
$r = Show 'the same bytes again (expect 401)' (Invoke-BotApi -Target $target -Method DELETE -Body $body -Replay $h -BaseUrl $BaseUrl)

# ---- Set Up Everything, then a flood ----
Wait-Check 'Next: Set Up Everything through the API (reuses existing free-game channels and roles), then 4 more at once.'
$r = Show 'POST setup-everything' (Call POST "/internal/v1/guilds/$GuildId/setup-everything" (@{ v = (Page).v; reuseExisting = $true } | ConvertTo-Json -Compress))
$codes = @()
for ($i = 0; $i -lt 4; $i++) { $codes += (Call POST "/internal/v1/guilds/$GuildId/setup-everything" (@{ v = (Page).v; reuseExisting = $true } | ConvertTo-Json -Compress)).Status }
"[setup-everything flood: 4 more] " + ($codes -join ', ')
Wait-Check 'Discord: Set Up Everything through the API should show in the dashboard (all sections, deals board).'

# ---- your own things ----
$r = Show 'GET /me/alerts' (Call GET '/internal/v1/me/alerts')
$r = Show 'PUT /me/alerts [major-pc]' (Call PUT '/internal/v1/me/alerts' '{"sections":["major-pc"]}')
$r = Show 'PUT /me/alerts [] (off)' (Call PUT '/internal/v1/me/alerts' '{"sections":[]}')
$codes = @()
for ($i = 0; $i -lt 4; $i++) { $codes += (Call POST '/internal/v1/me/alerts/test').Status }
"[test DM x4] " + ($codes -join ', ') + '  (expect 200, 200, 200, 429)'
Wait-Check 'Your DMs: a consent DM, and 3 test DMs from the test app.'
$r = Show 'GET /me/data' (Call GET '/internal/v1/me/data')
(Call GET '/internal/v1/me/data').Body

# ---- page counts ----
$hour = [DateTime]::UtcNow.ToString('yyyy-MM-ddTHH:00:00Z')
$r = Show 'POST /stats' (Call POST '/internal/v1/stats' ('{"rows":[{"hour":"' + $hour + '","path":"/free-games","views":3,"refs":{"discord":1},"clicks":0}]}') -NoSession)

# ---- the server page's last changes ----
'--- last changes on the server page ---'
(Page).changes | ForEach-Object { "$($_.at)  @$($_.name)  $($_.action)  $($_.summary -replace "`n", ' / ')" }

'--- logout ---'
$r = Show 'DELETE /session' (Call DELETE '/internal/v1/session')
$script:session = $null
