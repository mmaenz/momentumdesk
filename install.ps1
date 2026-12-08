# MomentumDesk installer (Windows PowerShell 5.1+ / PowerShell 7). Downloads the code and runs setup.ps1, or updates an
# existing installation:
#
#   irm https://raw.githubusercontent.com/mmaenz/momentumdesk/main/install.ps1 | iex
#
# Needs only Docker Desktop (no git). Settings, as environment variables before the line above:
#   $env:MOMENTUMDESK_DIR    where to install (default: %USERPROFILE%\momentumdesk)
#   $env:MOMENTUMDESK_REF    branch or tag to install (default: main)
#   $env:MOMENTUMDESK_REPO   GitHub repository "owner/name" (default: below)
#   $env:MOMENTUMDESK_SETUP  0 = only download, don't run setup / rebuild
# e.g.  $env:MOMENTUMDESK_DIR = 'D:\momentumdesk'; irm …/install.ps1 | iex
#
# An existing installation (with .env) is updated in place: .env, secrets\ and the database volume are kept, the
# containers are rebuilt. `iex` runs this in your own window, so it never calls `exit` (that would close the window);
# setup.ps1 runs in a child PowerShell. Everything is one script block: a download cut off halfway doesn't parse.
& {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue' # Windows PowerShell's progress bar makes downloads very slow

    $repo = if ($env:MOMENTUMDESK_REPO) { $env:MOMENTUMDESK_REPO } else { 'mmaenz/momentumdesk' }
    $ref = if ($env:MOMENTUMDESK_REF) { $env:MOMENTUMDESK_REF } else { 'main' }
    $dir = if ($env:MOMENTUMDESK_DIR) { $env:MOMENTUMDESK_DIR } else { Join-Path $HOME 'momentumdesk' }
    $setup = $env:MOMENTUMDESK_SETUP -ne '0'
    # for testing: a local .zip instead of the GitHub archive
    $zipSource = if ($env:MOMENTUMDESK_ZIP) { $env:MOMENTUMDESK_ZIP } else { "https://codeload.github.com/$repo/zip/$ref" }

    function Fail([string]$msg) { throw [System.InvalidOperationException]::new($msg) }
    # native commands write progress to stderr; Windows PowerShell 5.1 turns that into errors under 'Stop'
    function Test-Native([scriptblock]$cmd) {
        $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
        try { & $cmd *> $null; return ($LASTEXITCODE -eq 0) } catch { return $false } finally { $ErrorActionPreference = $old }
    }
    # for commands whose output is discarded: returns only the exit code
    function Invoke-Quiet([scriptblock]$cmd) {
        $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
        try { & $cmd *> $null; return $LASTEXITCODE } finally { $ErrorActionPreference = $old }
    }

    $tmp = Join-Path ([System.IO.Path]::GetTempPath()) ("momentumdesk-" + [guid]::NewGuid().ToString('N'))
    try {
        Write-Host 'MomentumDesk installer' -ForegroundColor White

        if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail 'Docker is not installed: https://docs.docker.com/get-docker/' }
        if (-not (Test-Native { docker compose version })) { Fail "'docker compose' is not available. Install Docker Desktop." }
        if (-not (Test-Native { docker info })) { Fail 'Docker is not running. Start Docker Desktop and run the installer again.' }

        $update = $false
        if (Test-Path -LiteralPath (Join-Path $dir '.env')) {
            if (-not ((Test-Path -LiteralPath (Join-Path $dir 'docker-compose.yml')) -and (Test-Path -LiteralPath (Join-Path $dir 'setup.ps1')))) {
                Fail "$dir has an .env but is not a MomentumDesk installation."
            }
            $update = $true
        } elseif ((Test-Path -LiteralPath $dir) -and (Get-ChildItem -LiteralPath $dir -Force | Select-Object -First 1)) {
            Fail "$dir exists and is not empty. Choose another folder with `$env:MOMENTUMDESK_DIR = '...'"
        }

        New-Item -ItemType Directory -Path $tmp | Out-Null
        $zip = Join-Path $tmp 'src.zip'
        Write-Host "Downloading $repo ($ref)..."
        if ($zipSource -match '^https?://') {
            # GitHub needs TLS 1.2, which older Windows PowerShell doesn't enable by default
            [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
            try { Invoke-WebRequest -Uri $zipSource -OutFile $zip -UseBasicParsing } catch { Fail "Download failed: $zipSource ($($_.Exception.Message))" }
        } else {
            Copy-Item -LiteralPath $zipSource -Destination $zip
        }
        $unpacked = Join-Path $tmp 'x'
        try { Expand-Archive -LiteralPath $zip -DestinationPath $unpacked } catch { Fail 'The download is not a valid archive.' }
        $top = Get-ChildItem -LiteralPath $unpacked -Directory | Select-Object -First 1
        if (-not $top) { Fail 'The download does not contain MomentumDesk.' }
        $src = $top.FullName
        if (-not ((Test-Path -LiteralPath (Join-Path $src 'setup.ps1')) -and (Test-Path -LiteralPath (Join-Path $src 'docker-compose.yml')))) {
            Fail 'The download does not contain MomentumDesk.'
        }
        # never overwrite local secrets, even if a published archive contained some by mistake
        foreach ($p in '.env', 'secrets') {
            $x = Join-Path $src $p
            if (Test-Path -LiteralPath $x) { Remove-Item -LiteralPath $x -Recurse -Force }
        }

        New-Item -ItemType Directory -Path $dir -Force | Out-Null
        # copy over the existing files (an update keeps .env, secrets\ and other local files); 0-7 = success
        $rc = Invoke-Quiet { robocopy $src $dir /E /NFL /NDL /NJH /NJS /NP /R:1 /W:1 }
        if ($rc -ge 8) { Fail "Copying the files to $dir failed (robocopy $rc)." }

        if ($update) {
            Write-Host "Updated the code in $dir " -ForegroundColor Green -NoNewline
            Write-Host '(.env, secrets\ and the database are kept)' -ForegroundColor DarkGray
            if (-not $setup) { Write-Host "Rebuild with: cd `"$dir`"; docker compose up -d --build"; return }
            Write-Host 'Rebuilding and restarting the containers (the first native build takes several minutes)...'
            # inline, not captured: docker keeps the console (progress output)
            Push-Location -LiteralPath $dir
            $ErrorActionPreference = 'Continue'
            try { docker compose up -d --build; $rc = $LASTEXITCODE } finally { $ErrorActionPreference = 'Stop'; Pop-Location }
            if ($rc -ne 0) { Fail "Rebuilding the containers failed (exit $rc)." }
            Write-Host 'Done.' -ForegroundColor Green -NoNewline
            Write-Host " User management: cd `"$dir`"; .\setup.cmd users"
            return
        }

        Write-Host "Downloaded to $dir" -ForegroundColor Green
        if (-not $setup) { Write-Host "Set up with: cd `"$dir`"; .\setup.cmd"; return }
        # setup.ps1 ends with `exit`: run it in a child PowerShell, without changing the system's execution policy.
        # Inline, not captured, so it keeps the console and its questions work.
        $ps = (Get-Process -Id $PID).Path
        $ErrorActionPreference = 'Continue'
        try { & $ps -NoProfile -ExecutionPolicy Bypass -File (Join-Path $dir 'setup.ps1'); $rc = $LASTEXITCODE } finally { $ErrorActionPreference = 'Stop' }
        if ($rc -ne 0) { Write-Host "Setup ended with exit code $rc. Run it again with: cd `"$dir`"; .\setup.cmd" -ForegroundColor Yellow }
    } catch {
        Write-Host "Error: $($_.Exception.Message)" -ForegroundColor Red
    } finally {
        if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue }
    }
}
