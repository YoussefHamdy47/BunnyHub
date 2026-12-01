# Signed client for the Bot API (docs/WEBSITE_DESIGN.md sections 5.2 and 17). Windows PowerShell 5.1 or 7.
# The key is read from .env.test (BOT_API_KEYS=1:<base64>) and never printed.

$script:Utf8 = New-Object System.Text.UTF8Encoding($false)

function Get-BotApiKey {
    param([string]$EnvFile = (Join-Path $PSScriptRoot '..\..\.env.test'), [int]$KeyId = 1)
    $line = Select-String -Path $EnvFile -Pattern '^BOT_API_KEYS=' | Select-Object -First 1
    if (-not $line) { throw "No BOT_API_KEYS line in $EnvFile." }
    $entry = $line.Line.Substring(13).Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_.StartsWith("${KeyId}:") } | Select-Object -First 1
    if (-not $entry) { throw "BOT_API_KEYS has no key $KeyId." }
    [Convert]::FromBase64String($entry.Substring(2))
}

function Get-Sha256Hex([byte[]]$Bytes) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    -join ($sha.ComputeHash($Bytes) | ForEach-Object { $_.ToString('x2') })
}

function ConvertTo-Base64Url([byte[]]$Bytes) {
    [Convert]::ToBase64String($Bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

function Get-BotApiCanonical([long]$Time, [string]$Nonce, [string]$Method, [string]$Target, [string]$Body, [string]$Session) {
    $sessionHash = if ($Session) { Get-Sha256Hex $script:Utf8.GetBytes($Session) } else { '' }
    "$Time`n$Nonce`n$Method`n$Target`n$(Get-Sha256Hex $script:Utf8.GetBytes($Body))`n$sessionHash"
}

function Get-BotApiSignature([byte[]]$Key, [string]$Canonical) {
    $hmac = New-Object System.Security.Cryptography.HMACSHA256 (, $Key)
    ConvertTo-Base64Url $hmac.ComputeHash($script:Utf8.GetBytes($Canonical))
}

# The signing headers for one request.
function New-BotApiHeaders {
    param([byte[]]$Key, [int]$KeyId = 1, [string]$Method = 'GET', [string]$Target, [string]$Body = '', [string]$Session = '')
    $time = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $nonceBytes = New-Object byte[] 16
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($nonceBytes)
    $nonce = ConvertTo-Base64Url $nonceBytes
    $h = [ordered]@{
        'X-Bunny-Key'       = "$KeyId"
        'X-Bunny-Time'      = "$time"
        'X-Bunny-Nonce'     = $nonce
        'X-Bunny-Signature' = (Get-BotApiSignature $Key (Get-BotApiCanonical $time $nonce $Method $Target $Body $Session))
    }
    if ($Session) { $h['X-Bunny-Session'] = $Session }
    $h
}

# Sends one request; returns status, milliseconds and body. Never throws on HTTP errors.
function Invoke-BotApi {
    param([string]$Target, [string]$Method = 'GET', [string]$Body = '', [string]$Session = '', [byte[]]$Key,
          [string]$BaseUrl = 'http://127.0.0.1:8081', [ValidateSet('signed', 'unsigned', 'tampered')][string]$Mode = 'signed',
          [hashtable]$Replay)
    if (-not $Key -and $Mode -ne 'unsigned') { $Key = Get-BotApiKey }
    $sent = $Target
    # -Replay: send these exact signed headers again (the replay tests).
    $sendHeaders = if ($Replay) { $Replay } else { @{} }
    if ($Mode -ne 'unsigned' -and -not $Replay) { $sendHeaders = New-BotApiHeaders -Key $Key -Method $Method -Target $Target -Body $Body -Session $Session }
    if ($Mode -eq 'tampered') { $sent = if ($Target.Contains('?')) { "$Target&x=1" } else { "$Target`?x=1" } }
    $watch = [Diagnostics.Stopwatch]::StartNew()
    $request = [System.Net.HttpWebRequest]::Create($BaseUrl + $sent)
    $request.Method = $Method
    $request.Timeout = 30000
    $request.KeepAlive = $false
    foreach ($name in $sendHeaders.Keys) { $request.Headers.Add($name, $sendHeaders[$name]) }
    if ($Body) {
        $request.ContentType = 'application/json'
        $bytes = $script:Utf8.GetBytes($Body)
        $stream = $request.GetRequestStream(); $stream.Write($bytes, 0, $bytes.Length); $stream.Close()
    }
    try { $response = $request.GetResponse() } catch [System.Net.WebException] { $response = $_.Exception.Response }
    if (-not $response) { return [pscustomobject]@{ Status = 0; Ms = $watch.ElapsedMilliseconds; Body = '' } }
    $text = (New-Object System.IO.StreamReader($response.GetResponseStream())).ReadToEnd()
    $status = [int]$response.StatusCode
    $response.Close()
    [pscustomobject]@{ Status = $status; Ms = $watch.ElapsedMilliseconds; Body = $text; Target = $sent }
}

Export-ModuleMember -Function Get-BotApiKey, Get-BotApiCanonical, Get-BotApiSignature, New-BotApiHeaders, Invoke-BotApi
