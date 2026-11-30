# Resident memory and threads of the running test bot (the java process started from target-claude).
$bot = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like '*bunny.test.instance=true*' } | Select-Object -First 1
if (-not $bot) { 'test bot not running'; return }
$p = Get-Process -Id $bot.ProcessId
"test bot pid $($bot.ProcessId): resident $([Math]::Round($p.WorkingSet64 / 1MB)) MB, private $([Math]::Round($p.PrivateMemorySize64 / 1MB)) MB, threads $($p.Threads.Count)"
