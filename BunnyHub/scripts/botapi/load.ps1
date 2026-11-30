# Load test for the Bot API (docs/WEBSITE_DESIGN.md section 17, phase 1b, step 4), against the local test bot only.
# Sends -Total signed requests over the public endpoints, -Concurrency at a time, then -Junk unsigned or tampered
# ones, and prints counts by status, latency percentiles and health during the run. The key is never printed.
param(
    [int]$Total = 5000,
    [int]$Concurrency = 50,
    [int]$Junk = 1000,
    [string]$BaseUrl = 'http://127.0.0.1:8081'
)
$ErrorActionPreference = 'Stop'
$module = Join-Path $PSScriptRoot 'BotApi.psm1'
Import-Module $module -Force
if ($BaseUrl -notmatch '^http://(127\.0\.0\.1|localhost)(:\d+)?$') { throw 'Load tests run against the local test bot only.' }
$key = Get-BotApiKey
[System.Net.ServicePointManager]::DefaultConnectionLimit = $Concurrency * 2

$targets = @('/internal/v1/public/free', '/internal/v1/public/free?store=epic', '/internal/v1/public/deals?limit=50',
             '/internal/v1/public/deals?store=steam&limit=10', '/internal/v1/public/stats', '/internal/v1/public/commands',
             '/internal/v1/health')

function Invoke-Batch([int]$Count, [string]$Mode) {
    $pool = [RunspaceFactory]::CreateRunspacePool(1, $Concurrency)
    $pool.Open()
    $per = [Math]::Ceiling($Count / $Concurrency)
    $jobs = for ($w = 0; $w -lt $Concurrency; $w++) {
        $ps = [PowerShell]::Create()
        $ps.RunspacePool = $pool
        [void]$ps.AddScript({
            param($module, $key, $targets, $n, $mode, $base, $worker)
            Import-Module $module -Force
            for ($i = 0; $i -lt $n; $i++) {
                $t = $targets[($worker + $i) % $targets.Count]
                $r = Invoke-BotApi -Target $t -Key $key -Mode $mode -BaseUrl $base
                [pscustomobject]@{ Status = $r.Status; Ms = $r.Ms; Target = $t; Error = $(if ($r.Status -ge 500 -or $r.Status -eq 0) { $r.Body } else { '' }) }
            }
        }).AddArgument($module).AddArgument($key).AddArgument($targets).AddArgument($per).AddArgument($Mode).AddArgument($BaseUrl).AddArgument($w)
        [pscustomobject]@{ Shell = $ps; Handle = $ps.BeginInvoke() }
    }
    $results = foreach ($j in $jobs) { $j.Shell.EndInvoke($j.Handle); $j.Shell.Dispose() }
    $pool.Close()
    $results
}

function Write-Summary([string]$Name, $Results, [double]$Seconds) {
    $ms = $Results | ForEach-Object { $_.Ms } | Sort-Object
    $p = { param($q) $ms[[Math]::Min($ms.Count - 1, [Math]::Floor($q * $ms.Count))] }
    "$Name : $($Results.Count) requests in $([Math]::Round($Seconds, 1)) s ($([Math]::Round($Results.Count / $Seconds)) per second)"
    $Results | Group-Object Status | Sort-Object Name | ForEach-Object { "  HTTP $($_.Name): $($_.Count)" }
    "  latency ms: p50 $(& $p 0.50) | p95 $(& $p 0.95) | p99 $(& $p 0.99) | max $($ms[-1])"
    $bad = $Results | Where-Object { $_.Status -ge 500 -and $_.Status -ne 503 -or $_.Status -eq 0 }
    if ($bad) { "  unexpected: $($bad.Count)"; $bad | Select-Object -First 5 | ForEach-Object { "    $($_.Status) $($_.Target) $($_.Error)" } }
}

$before = Invoke-BotApi -Target '/internal/v1/health' -Key $key -BaseUrl $BaseUrl
"health before: HTTP $($before.Status) $($before.Body)"

$watch = [Diagnostics.Stopwatch]::StartNew()
$signed = Invoke-Batch $Total 'signed'
Write-Summary 'signed, mixed endpoints' $signed $watch.Elapsed.TotalSeconds

$watch.Restart()
$unsigned = Invoke-Batch ([Math]::Floor($Junk / 2)) 'unsigned'
$tampered = Invoke-Batch ([Math]::Ceiling($Junk / 2)) 'tampered'
Write-Summary 'unsigned and tampered junk' (@($unsigned) + @($tampered)) $watch.Elapsed.TotalSeconds

Start-Sleep -Seconds 1
$after = Invoke-BotApi -Target '/internal/v1/health' -Key $key -BaseUrl $BaseUrl
"health after: HTTP $($after.Status) $($after.Body)"
