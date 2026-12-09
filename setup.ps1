# MomentumDesk setup (Windows PowerShell 5.1+ / PowerShell 7): creates .env with fresh secrets, builds the
# containers and interactively creates the first administrator. API keys can be changed later under Profile.
#
#   setup.cmd              first-time setup (on an instance that is already set up: menu)
#   setup.cmd users        user management: list, add, reset password, change email, delete
#   setup.cmd port [N]     change the web port (default 4217) and restart the web server
#
# Accounts can only be managed here, never from the web app.
param([string]$Command = '', [string]$Value = '')
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

function Fail($msg) { Write-Host "Error: $msg" -ForegroundColor Red; exit 1 }
function Dim($msg) { Write-Host $msg -ForegroundColor DarkGray }

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail "Docker is not installed (https://docs.docker.com/get-docker/)." }
docker compose version *> $null; if ($LASTEXITCODE -ne 0) { Fail "'docker compose' is not available. Install Docker Desktop." }
docker info *> $null; if ($LASTEXITCODE -ne 0) { Fail "Docker is not running. Start Docker Desktop and try again." }

function RandomBytes([int]$n) {
    $b = New-Object byte[] $n
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create(); $rng.GetBytes($b); $rng.Dispose()
    return $b
}
$utf8 = New-Object System.Text.UTF8Encoding($false)

Write-Host "MomentumDesk setup" -ForegroundColor White
Write-Host ""

function B64([string]$s) { [Convert]::ToBase64String($utf8.GetBytes($s)) }

# --- 1. secrets ----------------------------------------------------------------------------------
if ($Command -and $Command -notin @('users', 'port')) { Fail "unknown command '$Command' (use: users, port)" }
if ($Command -and -not (Test-Path .env)) { Fail "not set up yet: run setup.cmd first" }
$hadEnv = Test-Path .env
if ($hadEnv) {
    Write-Host "Using existing .env"
} else {
    $pg = -join ((RandomBytes 24) | ForEach-Object { $_.ToString('x2') })
    $jwt = [Convert]::ToBase64String((RandomBytes 48))
    $lines = Get-Content .env.example | ForEach-Object {
        if ($_ -match '^POSTGRES_PASSWORD=') { "POSTGRES_PASSWORD=$pg" }
        elseif ($_ -match '^JWT_SECRET=') { "JWT_SECRET=$jwt" }
        else { $_ }
    }
    # LF line endings and no BOM, so docker compose reads it like on Linux
    [System.IO.File]::WriteAllText((Join-Path $PWD '.env'), (($lines -join "`n") + "`n"), $utf8)
    Write-Host "Created .env with random secrets" -ForegroundColor Green
}

# Docker secret files instead of environment variables (which `docker inspect` shows)
$secretsDir = Join-Path $PWD 'secrets'
if (-not (Test-Path $secretsDir)) { New-Item -ItemType Directory -Path $secretsDir | Out-Null }
# only the current user (and SYSTEM / Administrators) may open the folder
# (well-known SIDs: account names differ by Windows language)
& icacls $secretsDir /inheritance:r /grant:r "$($env:USERNAME):(OI)(CI)F" "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" | Out-Null
$keyFile = Join-Path $secretsDir 'credentials_key'
if (-not (Test-Path $keyFile) -or -not (Get-Content $keyFile -Raw).Trim()) {
    $old = (Select-String -Path .env -Pattern '^CREDENTIALS_KEY=(.+)$' | Select-Object -First 1)
    if ($old) {
        [System.IO.File]::WriteAllText($keyFile, $old.Matches.Groups[1].Value.Trim() + "`n", $utf8)
        Write-Host "Moved CREDENTIALS_KEY from .env to secrets\credentials_key" -ForegroundColor Green
    } else {
        [System.IO.File]::WriteAllText($keyFile, [Convert]::ToBase64String((RandomBytes 32)) + "`n", $utf8)
        Write-Host "Created secrets\credentials_key " -ForegroundColor Green -NoNewline
        Dim "(back it up: it decrypts all stored API keys)"
    }
}
# never in both places
$envLines = Get-Content .env
if ($envLines -match '^CREDENTIALS_KEY=.+') {
    $envLines = $envLines | ForEach-Object { if ($_ -match '^CREDENTIALS_KEY=') { 'CREDENTIALS_KEY=' } else { $_ } }
    [System.IO.File]::WriteAllText((Join-Path $PWD '.env'), (($envLines -join "`n") + "`n"), $utf8)
}
$tokenFile = Join-Path $secretsDir 'gateway_manager_token'
if (-not (Test-Path $tokenFile) -or -not (Get-Content $tokenFile -Raw).Trim()) {
    [System.IO.File]::WriteAllText($tokenFile, [Convert]::ToBase64String((RandomBytes 48)) + "`n", $utf8)
}

# --- 2. questions --------------------------------------------------------------------------------
function Ask([string]$prompt, [string]$default = '', [string]$pattern = '', [string]$err = 'invalid value') {
    while ($true) {
        $p = if ($default) { "$prompt [$default]" } else { $prompt }
        $v = (Read-Host $p).Trim()
        if (-not $v) { $v = $default }
        if (-not $pattern -or $v -cmatch $pattern) { return $v }
        Write-Host "  $err" -ForegroundColor Red
    }
}
function AskSecret([string]$prompt) {
    $s = Read-Host $prompt -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($s)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}
function YesNo([string]$prompt, [string]$default) { (Ask $prompt $default '^[YyNnJj]') -match '^[YyJj]' }
$emailPattern = '^[^@\s]+@[^@\s]+\.[^@\s]+$'
$loginPattern = '^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$'
$loginError = '3-32 characters: letters, digits, . _ -'

# Runs a backend command ("setup" or "users") in a one-off container with key=value lines on stdin, so passwords
# never appear on a command line. Returns @{ Code; Lines } (stdout lines).
function Invoke-Backend([string]$sub, [string[]]$lines) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'docker'
    $psi.Arguments = "compose run --rm -T --no-deps backend $sub"
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $out = $proc.StandardOutput.ReadToEndAsync()
    $err = $proc.StandardError.ReadToEndAsync()
    $proc.StandardInput.Write((($lines -join "`n") + "`n"))
    $proc.StandardInput.Close()
    $proc.WaitForExit()
    $text = $out.Result + "`n" + $err.Result
    return @{ Code = $proc.ExitCode; Lines = @($text -split "`r?`n") }
}

# --- user management (setup.cmd users) -----------------------------------------------------------
# 24 characters from A-Z a-z 0-9 ? ! - _ * = with at least one of each kind
function New-Password {
    $chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789?!-_*='
    $limit = 256 - (256 % $chars.Length)   # unbiased: drop bytes above the last full multiple
    while ($true) {
        $p = -join ((RandomBytes 128) | Where-Object { $_ -lt $limit } | ForEach-Object { $chars[$_ % $chars.Length] })
        if ($p.Length -lt 24) { continue }
        $p = $p.Substring(0, 24)
        if ($p -cmatch '[A-Z]' -and $p -cmatch '[a-z]' -and $p -match '[0-9]' -and $p -match '[?!_*=-]') { return $p }
    }
}

function UsersCmd([string[]]$lines) {
    $r = Invoke-Backend 'users' $lines
    foreach ($l in $r.Lines) {
        if ($l -like 'OK:*') { Write-Host $l -ForegroundColor Green }
        elseif ($l -like 'ERROR:*' -or $l -like 'WARNING:*') { Write-Host $l -ForegroundColor Red }
    }
    return $r.Code -eq 0
}

function Get-Users { @((Invoke-Backend 'users' @("action=$(B64 'list')")).Lines | Where-Object { $_ -like "USER`t*" }) }

function Show-Users {
    $users = Get-Users
    if (-not $users) { Dim "  (no users)"; return }
    Write-Host ("  {0,-20} {1,-30} {2,-6} {3,-11} {4}" -f 'LOGIN', 'EMAIL', 'ROLE', 'CREATED', 'NAME') -ForegroundColor White
    foreach ($u in $users) {
        $f = $u -split "`t"   # USER login email role name must created
        $line = "  {0,-20} {1,-30} {2,-6} {3,-11} {4}" -f $f[1], $f[2], $f[3], $f[6], $f[4]
        if ($f[5] -eq 'yes') { Write-Host $line -NoNewline; Dim " (must change password)" } else { Write-Host $line }
    }
}

function Show-Password([string]$login, [string]$pw) {
    Write-Host ""
    Write-Host "  Initial password for ${login}:  " -ForegroundColor White -NoNewline
    Write-Host $pw -ForegroundColor White
    Dim "  Shown only now. Hand it over securely (not by plain e-mail); it must be changed at the first login."
    Write-Host ""
}

function Add-User {
    $login = (Ask "Login name" '' $loginPattern $loginError).ToLowerInvariant()
    $name = Ask "Name" '' '^.{1,100}$' 'required (max. 100 characters)'
    $mail = Ask "Email" '' $emailPattern 'not a valid email address'
    $role = if (YesNo "Administrator (can manage instance API keys and news sources)? (y/n)" 'n') { 'ADMIN' } else { 'USER' }
    $pw = New-Password
    if (UsersCmd @("action=$(B64 'add')", "username=$(B64 $login)", "displayName=$(B64 $name)", "email=$(B64 $mail)",
            "role=$(B64 $role)", "password=$(B64 $pw)")) { Show-Password $login $pw }
}

function Reset-UserPassword {
    $login = (Ask "Login name of the user" '' $loginPattern $loginError).ToLowerInvariant()
    Write-Host "Note: broker API keys are encrypted with the user's own password. A reset DELETES the stored broker keys" -ForegroundColor Red
    Write-Host "of '$login'; they are told at their next login to enter them again (Profile -> Broker connections)."
    if (-not (YesNo "Reset the password of '$login'? They are signed out everywhere (y/n)" 'n')) { return }
    $pw = New-Password
    if (UsersCmd @("action=$(B64 'edit')", "username=$(B64 $login)", "password=$(B64 $pw)")) { Show-Password $login $pw }
}

function Set-UserEmail {
    $login = (Ask "Login name of the user" '' $loginPattern $loginError).ToLowerInvariant()
    $mail = Ask "New email" '' $emailPattern 'not a valid email address'
    [void](UsersCmd @("action=$(B64 'edit')", "username=$(B64 $login)", "email=$(B64 $mail)"))
}

function Remove-User {
    $login = (Ask "Login name of the user to delete" '' $loginPattern $loginError).ToLowerInvariant()
    Write-Host "This deletes '$login' with all of their data (journal, broker connections, alerts, AI settings)." -ForegroundColor Red
    $confirm = (Read-Host "Type the login name again to confirm").Trim().ToLowerInvariant()
    if ($confirm -cne $login) { Dim "  not deleted"; return }
    [void](UsersCmd @("action=$(B64 'delete')", "username=$(B64 $login)"))
}

function UserMenu {
    docker compose up -d --wait db *> $null
    while ($true) {
        Write-Host ""
        Write-Host "User management" -ForegroundColor White
        Write-Host "  1) List users   2) Add user   3) Reset password   4) Change email   5) Delete user   q) Quit"
        switch ((Read-Host "Choose").Trim()) {
            '1' { Show-Users }
            '2' { Add-User }
            '3' { Reset-UserPassword }
            '4' { Set-UserEmail }
            '5' { Remove-User }
            { $_ -in @('q', 'Q', '') } { exit 0 }
            default { Write-Host "  enter 1-5 or q" -ForegroundColor Red }
        }
    }
}

# --- web port (setup.cmd port [N]) ---------------------------------------------------------------
$defaultPort = '4217'
function Read-EnvLines { @(([System.IO.File]::ReadAllText((Join-Path $PWD '.env'))) -split "`n" | ForEach-Object { $_.TrimEnd("`r") }) }
function Get-EnvValue([string]$key) {
    $hit = Read-EnvLines | Where-Object { $_ -like "$key=*" } | Select-Object -Last 1
    if ($hit) { $hit.Substring($key.Length + 1) } else { '' }
}
function Set-EnvValue([string]$key, [string]$value) {
    $lines = Read-EnvLines
    if ($lines.Count -gt 0 -and $lines[-1] -eq '') { $lines = $lines[0..($lines.Count - 2)] }
    $found = $false
    $lines = @($lines | ForEach-Object { if ($_ -like "$key=*") { $found = $true; "$key=$value" } else { $_ } })
    if (-not $found) { $lines += "$key=$value" }
    # LF line endings and no BOM, so docker compose reads it like on Linux
    [System.IO.File]::WriteAllText((Join-Path $PWD '.env'), (($lines -join "`n") + "`n"), $utf8)
}
function Test-PortInUse([int]$p) {
    $c = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $c.BeginConnect('127.0.0.1', $p, $null, $null)
        return ($iar.AsyncWaitHandle.WaitOne(400) -and $c.Connected)
    } catch { return $false } finally { $c.Close() }
}
function Test-PortValue([string]$p) { $p -match '^\d{1,5}$' -and [int]$p -ge 1024 -and [int]$p -le 65535 }
function Ask-Port([string]$cur) {
    while ($true) {
        $p = Ask "Web port (browser: http://localhost:PORT)" $cur '^\d{1,5}$' 'enter a number'
        if (-not (Test-PortValue $p)) { Write-Host "  choose a port between 1024 and 65535" -ForegroundColor Red; continue }
        # the running web server of this instance may hold the current port itself
        if ($p -ne $cur -and (Test-PortInUse ([int]$p))) { Write-Host "  port $p is already used by another program" -ForegroundColor Red; continue }
        return $p
    }
}
function Set-WebPort([string]$new = '') {
    $cur = Get-EnvValue 'HTTP_PORT'; if (-not $cur) { $cur = $defaultPort }
    if ($new) {
        if (-not (Test-PortValue $new)) { Fail "port must be a number between 1024 and 65535" }
        if ($new -ne $cur -and (Test-PortInUse ([int]$new))) { Fail "port $new is already used by another program" }
    } else {
        Write-Host "Current web port: $cur"
        $new = Ask-Port $cur
    }
    if ($new -eq $cur) { Write-Host "Port unchanged: http://localhost:$cur"; return }
    Set-EnvValue 'HTTP_PORT' $new
    Write-Host "OK: web port set to $new in .env" -ForegroundColor Green
    if (docker compose ps -q ingress 2>$null) {
        docker compose up -d --no-deps ingress *> $null   # only the web server; never restarts the backend
        Write-Host "Web server restarted: open http://localhost:$new"
    } else {
        Write-Host "Takes effect at the next start (docker compose up -d): http://localhost:$new"
    }
}

if ($Command -eq 'port') { Set-WebPort $Value; exit 0 }
if ($Command -eq 'users') { UserMenu }
if ($hadEnv) {
    docker compose up -d --wait db *> $null
    $existing = (Get-Users).Count
    if ($existing -gt 0) {
        Write-Host "This instance is already set up ($existing user(s))."
        Write-Host "  1) User management   2) Change web port (now $(Get-EnvValue 'HTTP_PORT'))   q) Quit"
        switch (Ask "Choice" '1' '^[12qQ]$' 'enter 1, 2 or q') {
            '1' { UserMenu }
            '2' { Set-WebPort }
        }
        exit 0
    }
}

Write-Host ""
Write-Host "Web" -ForegroundColor White
$curPort = Get-EnvValue 'HTTP_PORT'; if (-not $curPort) { $curPort = $defaultPort }
$newPort = Ask-Port $curPort
if ($newPort -ne (Get-EnvValue 'HTTP_PORT')) { Set-EnvValue 'HTTP_PORT' $newPort }

Write-Host ""
Write-Host "Administrator account" -ForegroundColor White
$name = Ask "Name" '' '.+' 'required'
$username = (Ask "Login name" '' $loginPattern $loginError).ToLowerInvariant()
$email = Ask "Email" '' $emailPattern 'not a valid email address'
while ($true) {
    $password = AskSecret "Password (min. 12 characters)"
    if ($password.Length -lt 12) { Write-Host "  too short" -ForegroundColor Red; continue }
    if ($password -ceq (AskSecret "Repeat password")) { break }
    Write-Host "  passwords do not match" -ForegroundColor Red
}

Write-Host ""
Write-Host "API keys " -ForegroundColor White -NoNewline
Dim "(press Enter to skip; add or change them later under Settings -> API keys)"
Dim "Alpaca (free): market data, scanners and paper trading - https://alpaca.markets -> API keys"
$alpacaKey = Ask "Alpaca API key ID"
$alpacaSecret = ''; $alpacaPaper = 'true'
if ($alpacaKey) {
    while (-not $alpacaSecret) { $alpacaSecret = AskSecret "Alpaca secret key" }
    if ((Ask "Are these paper-trading keys? (y/n)" 'y' '^[YyNnJj]') -match '^[Nn]') { $alpacaPaper = 'false' }
}
Dim "Financial Modeling Prep (free): real float numbers - https://site.financialmodelingprep.com"
$fmpKey = AskSecret "FMP API key"
Dim "Finnhub (free): shares outstanding fallback - https://finnhub.io"
$finnhubKey = AskSecret "Finnhub API key"
Dim "SEC EDGAR asks every client for a contact email"
$secContact = Ask "Contact email for SEC requests" $email $emailPattern 'not a valid email address'
Dim "Interactive Brokers (optional, needs the IBKR gateway container)"
$ibkrAccount = Ask "IBKR account ID, e.g. DU1234567" '' '^([A-Za-z0-9]{4,20})?$' 'letters and digits only'

Write-Host ""
Write-Host "AI news rating " -ForegroundColor White -NoNewline
Dim "(scores every press release / filing 1 very negative ... 5 very positive; change later under Profile)"
Write-Host "  1) Claude (Anthropic)   2) ChatGPT (OpenAI)   3) Gemini (Google)   4) Grok (xAI)   5) Qwen (Alibaba Cloud)"
Write-Host "  6) Hugging Face   7) Brave AI (Answers API)   8) Local AI (Ollama, LM Studio)   9) Amazon Comprehend (AWS sentiment)"
Write-Host "  10) OpenRouter (many models, one key)"
Write-Host "  0) none"
Dim "More services can be added later under Profile -> AI news rating; they are used in turn to stay within limits."
$aiChoice = Ask "Which AI should rate news?" '0' '^([0-9]|10)$' 'enter 0-10'
$aiProvider = 'none'; $aiKey = ''; $aiModel = ''; $aiBaseUrl = ''; $awsKeyId = ''; $awsRegion = ''
$modelPattern = '^[A-Za-z0-9._:/@+-]{1,100}$'
switch ($aiChoice) {
    '1' { $aiProvider = 'claude'; Dim "API key: https://console.anthropic.com/settings/keys"
          Dim "Default model claude-opus-5-5 (most careful); claude-haiku-5-5 is much cheaper for many items."
          $aiModel = Ask "Model" 'claude-opus-5-5' $modelPattern 'invalid model name' }
    '2' { $aiProvider = 'openai'; Dim "API key: https://platform.openai.com/api-keys"
          $aiModel = Ask "Model" 'gpt-5-mini' $modelPattern 'invalid model name' }
    '3' { $aiProvider = 'gemini'; Dim "API key: https://aistudio.google.com/apikey"
          $aiModel = Ask "Model ('auto' = newest Gemini Flash for your key)" 'auto' $modelPattern 'invalid model name' }
    '4' { $aiProvider = 'grok'; Dim "API key: https://console.x.ai (prepaid credit). grok-4.3 is cheaper, grok-4.7 most capable."
          $aiModel = Ask "Model" 'grok-4.3' $modelPattern 'invalid model name' }
    '5' { $aiProvider = 'qwen'; Dim "API key: https://modelstudio.console.alibabacloud.com (international / Singapore; free quota per model for new accounts)."
          $aiModel = Ask "Model" 'qwen-plus' $modelPattern 'invalid model name' }
    '6' { $aiProvider = 'huggingface'; Dim "Token: https://huggingface.co/settings/tokens with 'Make calls to Inference Providers' (free: about `$0.10 per month)."
          $aiModel = Ask "Model" 'openai/gpt-oss-20b' $modelPattern 'invalid model name' }
    '10' { $aiProvider = 'openrouter'; Dim "API key: https://openrouter.ai/settings/keys (prepaid credit; models ending in :free cost nothing, limited per day)."
          $aiModel = Ask "Model" 'openai/gpt-5-mini' '^[A-Za-z0-9._:/@+~-]{1,100}$' 'invalid model name' }
    '7' { $aiProvider = 'brave'; Dim "API key: https://api-dashboard.search.brave.com (Answers plan). Each rating runs one billed web search."
          $aiModel = 'brave' }
    '8' { $aiProvider = 'local'; Dim "Any OpenAI-compatible server. Ollama on this computer: http://host.docker.internal:11434/v1"
          $aiBaseUrl = Ask "Server URL" 'http://host.docker.internal:11434/v1' '^https?://\S+$' 'must start with http:// or https://'
          $aiModel = Ask "Model (as installed on the server, e.g. ollama pull llama3.1:8b)" 'llama3.1:8b' $modelPattern 'invalid model name'
          $aiKey = AskSecret "API key (Enter if the server needs none)" }
    '9' { $aiProvider = 'comprehend'
          Dim "Sentiment of the release text (tone, not market impact); dilution news is capped at negative."
          Dim "Use an IAM user with only the comprehend:DetectSentiment permission."
          $awsKeyId = (Ask "AWS access key ID" '' '^[A-Za-z0-9]{16,128}$' 'letters and digits, e.g. AKIA...').ToUpper()
          $awsRegion = Ask "AWS region" 'us-east-1' '^(us-east-1|us-east-2|us-west-2|ca-central-1|eu-west-1|eu-west-2|eu-central-1|ap-south-1|ap-southeast-1|ap-southeast-2|ap-northeast-1|ap-northeast-2)$' 'Comprehend is not offered there; e.g. us-east-1, eu-central-1, eu-west-1'
          while (-not $aiKey) { $aiKey = AskSecret "AWS secret access key" } }
}
if ($aiProvider -ne 'none' -and $aiProvider -ne 'local') {
    while (-not $aiKey) { $aiKey = AskSecret "API key" }
}

# --- 3. build and create the administrator -------------------------------------------------------
Write-Host ""
Write-Host "Building containers " -ForegroundColor White -NoNewline
Dim "(a few minutes the first time)"
docker compose build; if ($LASTEXITCODE -ne 0) { Fail "build failed" }
docker compose up -d --wait db; if ($LASTEXITCODE -ne 0) { Fail "database did not start" }

$payload = @(
    "displayName=$(B64 $name)", "username=$(B64 $username)", "email=$(B64 $email)", "password=$(B64 $password)",
    "secContact=$(B64 $secContact)", "alpacaKey=$(B64 $alpacaKey)", "alpacaSecret=$(B64 $alpacaSecret)",
    "alpacaPaper=$(B64 $alpacaPaper)", "fmpKey=$(B64 $fmpKey)", "finnhubKey=$(B64 $finnhubKey)",
    "ibkrAccountId=$(B64 $ibkrAccount)", "aiProvider=$(B64 $aiProvider)", "aiModel=$(B64 $aiModel)",
    "aiKey=$(B64 $aiKey)", "aiBaseUrl=$(B64 $aiBaseUrl)", "awsKeyId=$(B64 $awsKeyId)", "awsRegion=$(B64 $awsRegion)"
)

Write-Host ""
Write-Host "Creating administrator" -ForegroundColor White
$r = Invoke-Backend 'setup' $payload
$r.Lines | Where-Object { $_ -match '^(OK|ERROR|WARN)' } | ForEach-Object { Write-Host $_ }
$rc = $r.Code
$password = $null; $alpacaSecret = $null; $fmpKey = $null; $finnhubKey = $null; $aiKey = $null; $payload = $null
if ($rc -eq 3) { Dim "Nothing changed: the instance already has users." }
elseif ($rc -ne 0) { Fail "creating the administrator failed (exit $rc)" }

# --- 4. start ------------------------------------------------------------------------------------
docker compose up -d
if ($LASTEXITCODE -ne 0) { Fail "starting the containers failed" }
$port = (Select-String -Path .env -Pattern '^HTTP_PORT=(.*)$' | Select-Object -First 1).Matches.Groups[1].Value
if (-not $port) { $port = $defaultPort }
Write-Host ""
Write-Host "Done. " -ForegroundColor Green -NoNewline
Write-Host "Open http://localhost:$port and sign in as $username."
if ($ibkrAccount) { Write-Host "IBKR: each user gets an own gateway while signed in. Use 'Log in to IBKR' on the dashboard (port 4218, self-signed certificate)." }
