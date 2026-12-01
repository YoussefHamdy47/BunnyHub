# Live re-run of the 2026-12-01 audit checks that need a login (docs/WEBSITE_DESIGN.md section 17), test bot and test
# server only. The test bot runs with -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=18080 through a local CONNECT proxy
# whose mode file ($ModeFile: pass, stall or fail) this script switches, so Discord can be made slow or down for the
# bot's REST calls only (the gateway connects directly). The session token stays in memory and is never printed.
#   1. .\scripts\botapi\login.ps1 -Start -StateFile <path>
#   2. .\scripts\botapi\audit-live.ps1 -Code <code> -StateFile <path> -GuildId <id> -ModeFile <path> [-HiddenChannel <id>] [-Reauth]
# -Reauth waits until the login is over 10 minutes old and checks that Set Up Everything then asks for a new login.
param(
    [Parameter(Mandatory = $true)][string]$Code,
    [Parameter(Mandatory = $true)][string]$StateFile,
    [Parameter(Mandatory = $true)][string]$GuildId,
    [string]$HiddenChannel = '',
    [switch]$Reauth,
    # -Slow: only the write-timeout check, with Discord slow but answering (each reply held 9 s by the proxy).
    [switch]$Slow,
    [Parameter(Mandatory = $true)][string]$ModeFile,
    [string]$BaseUrl = 'http://127.0.0.1:8081'
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'BotApi.psm1') -Force
$key = Get-BotApiKey -EnvFile (Join-Path $PSScriptRoot '..\..\.env.test')

function Call([string]$Method, [string]$Target, [string]$Body = '') {
    Invoke-BotApi -Target $Target -Method $Method -Body $Body -Session $script:session -Key $key -BaseUrl $BaseUrl
}
function Show([string]$Label, $R) {
    $json = $null
    if ($R.Body) { try { $json = $R.Body | ConvertFrom-Json } catch { } }
    $msg = if ($json -and $json.message) { $json.message } elseif ($json -and $json.error) { $json.error } else { '' }
    $err = if ($json -and $json.error) { " [$($json.error)]" } else { '' }
    Write-Host "[$Label] HTTP $($R.Status)$err in $($R.Ms) ms  $msg"
    $json
}
function Page { (Call GET "/internal/v1/guilds/$GuildId").Body | ConvertFrom-Json }
function Mode([string]$m) { Set-Content -Path $ModeFile -Value $m -Encoding ascii; Start-Sleep -Milliseconds 600; Write-Host "  (Discord for the bot: $m)" }
function Changes([int]$n = 3) { (Page).changes | Select-Object -First $n | ForEach-Object { Write-Host "  change: $($_.at)  $($_.action)  $($_.summary -replace "`n", ' / ')" } }

Mode pass
$verifier = (Get-Content -Raw -Path $StateFile).Trim()
$exchange = Invoke-BotApi -Target '/internal/v1/auth/exchange' -Method POST -Key $key -BaseUrl $BaseUrl `
    -Body (@{ code = $Code; codeVerifier = $verifier; redirectUri = 'http://localhost:3000/auth/callback' } | ConvertTo-Json -Compress)
if ($exchange.Status -ne 200) { "[exchange] HTTP $($exchange.Status) $($exchange.Body)"; return }
$script:session = ($exchange.Body | ConvertFrom-Json).sessionToken
$loggedInAt = Get-Date
Remove-Item -Path $StateFile -Force
"[exchange] HTTP 200, logged in (token kept in memory only)"
$g = Page
$channel = ($g.channels | Where-Object { -not $_.problem } | Select-Object -First 1)
"Server: $($g.name)  channels listed: $($g.channels.Count)  using #$($channel.name)"

if ($HiddenChannel) {
# ---- finding 1: a channel the admin can't see ----
$listed = @($g.channels | Where-Object { $_.id -eq $HiddenChannel }).Count
"[hidden channel] listed on the page: $listed (expect 0)"
$section = { param($v, $ch) @{ v = $v; channelId = $ch; roleId = $null; launchers = @('android'); reminderHours = 0; reminderPing = $false
                               keepLauncherPings = $false; postCurrent = 'no' } | ConvertTo-Json -Compress }
$r = Show 'save Mobile into the hidden channel (expect 422)' (Call PUT "/internal/v1/guilds/$GuildId/free-games/mobile" (& $section (Page).v $HiddenChannel))
$r = Show 'role picker into the hidden channel (expect 422)' (Call PUT "/internal/v1/guilds/$GuildId/role-picker" (@{ v = (Page).v; channelId = $HiddenChannel } | ConvertTo-Json -Compress))
$r = Show 'deals board into the hidden channel (expect 422)' (Call PUT "/internal/v1/guilds/$GuildId/deals-board" (@{ v = (Page).v; channelId = $HiddenChannel; style = 'posts'
        roleId = $null; pingStores = @(); pingEveryHours = 24 } | ConvertTo-Json -Compress))
}

if (-not $Slow) {
# ---- finding 4: Discord fails during Set Up Everything ----
$r = Show 'turn Mobile off (so the setup has something to save)' (Call DELETE "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v } | ConvertTo-Json -Compress))
$v = (Page).v      # also refreshes the cached member check before Discord goes away
Mode fail
$r = Show 'Set Up Everything while Discord is down (expect 503 discord_unavailable)' (Call POST "/internal/v1/guilds/$GuildId/setup-everything" (@{ v = $v; reuseExisting = $true } | ConvertTo-Json -Compress))
if ($r -and $r.guild) { "  the settings came back with it: v=$($r.guild.v)" }
Mode pass
Changes 2

# ---- finding 3: a write past its budget ----
$r = Show 'turn Mobile off again' (Call DELETE "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v } | ConvertTo-Json -Compress))
$v = (Page).v
Mode stall
$r = Show 'Set Up Everything while Discord is slow (expect 503 still_saving after 25 s; the token came back, so no 429)' (Call POST "/internal/v1/guilds/$GuildId/setup-everything" (@{ v = $v; reuseExisting = $true } | ConvertTo-Json -Compress))
Start-Sleep -Seconds 5
Mode pass
"  waiting for the write to finish on its own"
$deadline = (Get-Date).AddSeconds(90)
do { Start-Sleep -Seconds 5; $top = (Page).changes | Select-Object -First 1 } while ($top.action -notlike 'setup-everything*' -and (Get-Date) -lt $deadline)
Changes 3
$after = Page
"  Mobile now on: $(($after.sections | Where-Object { $_.id -eq 'mobile' }).on)"
}

if ($Slow) {
# ---- finding 3: a write past its budget, Discord slow but answering ----
# The role picker (25 s budget, one Discord post); not Set Up Everything, which allows one run per server per 10 minutes.
$before = ((Page).changes | Select-Object -First 1).at
$v = (Page).v
Mode slow
$r = Show 'post the role picker while Discord is slow but answering (expect 503 still_saving at 25 s)' (Call PUT "/internal/v1/guilds/$GuildId/role-picker" (@{ v = $v; channelId = $channel.id } | ConvertTo-Json -Compress))
"  waiting for the write to finish on its own (Discord stays slow)"
$deadline = (Get-Date).AddSeconds(150)
do { Start-Sleep -Seconds 5; $top = (Page).changes | Select-Object -First 1 } while ($top.at -eq $before -and (Get-Date) -lt $deadline)
Mode pass
Changes 2
}

# ---- finding 5: an old login ----
if ($Reauth) {
    $wait = [int](($loggedInAt.AddMinutes(10).AddSeconds(20) - (Get-Date)).TotalSeconds)
    if ($wait -gt 0) { "  waiting $wait s until the login is over 10 minutes old"; Start-Sleep -Seconds $wait }
    $r = Show 'Set Up Everything with a login over 10 minutes old (expect 403 reauth)' (Call POST "/internal/v1/guilds/$GuildId/setup-everything" (@{ v = (Page).v; reuseExisting = $true } | ConvertTo-Json -Compress))
    $r = Show 'an everyday change still works (expect 200)' (Call DELETE "/internal/v1/guilds/$GuildId/free-games/mobile" (@{ v = (Page).v } | ConvertTo-Json -Compress))
}

$r = Call DELETE '/internal/v1/session'; "[logout] HTTP $($r.Status)"
