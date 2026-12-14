# Downloads swsdump, flashes it onto an M5StickS3, dumps the watch's flash
# twice and checks that both dumps match. Needs Python 3 on the PATH;
# everything else (the StickS3 image, the dump script, pyserial, esptool) is
# downloaded.
#
# Run from PowerShell:
#   irm https://raw.githubusercontent.com/pegacha/kw18-retrowatch/main/tools/swsdump/dump.ps1 | iex
#
# Before running: wire the StickS3 to the watch (G1 to SWS, GND to GND) and
# plug the StickS3 into this PC.

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"  # makes Invoke-WebRequest much faster
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$sourceUrl = "https://raw.githubusercontent.com/pegacha/kw18-retrowatch/main/tools/swsdump"
$workFolder = Join-Path $HOME "kw18-dump"
$espressifUsbId = "VID_303A"

function Find-Python {
    # "python" may be the Microsoft Store placeholder, which fails when run.
    foreach ($candidate in @("py", "python", "python3")) {
        if ($null -eq (Get-Command $candidate -ErrorAction SilentlyContinue)) {
            continue
        }
        try {
            $version = & $candidate --version 2>&1 | Out-String
            if ($LASTEXITCODE -eq 0 -and $version -like "Python 3*") {
                return $candidate
            }
        } catch {
            # Not a working Python; try the next one.
        }
    }
    throw "Python 3 isn't installed. Get it from https://www.python.org/downloads/ (tick 'Add to PATH'), then run this again."
}

function Find-StickPort {
    $device = Get-CimInstance Win32_PnPEntity |
        Where-Object { $_.PNPDeviceID -like "USB\$espressifUsbId*" -and $_.Name -match "\((COM\d+)\)" } |
        Select-Object -First 1
    if ($null -eq $device) {
        return $null
    }
    $null = $device.Name -match "\((COM\d+)\)"
    return $Matches[1]
}

function Wait-StickPort {
    $port = Find-StickPort
    while ($null -eq $port) {
        Write-Host "No StickS3 found. Plug it in (if it is plugged in, hold its side button 2 s until the green LED blinks)..."
        Start-Sleep -Seconds 3
        $port = Find-StickPort
    }
    return $port
}

function Invoke-Checked {
    param([string]$Python, [string[]]$Arguments, [string]$What)
    & $Python @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$What failed."
    }
}

# Flashes the StickS3. If its current firmware won't let esptool reset it into
# download mode, asks for the button and tries again.
function Install-StickFirmware {
    param([string]$Python)
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        $port = Wait-StickPort
        Write-Host "StickS3 on $port"
        & $Python -m esptool --chip esp32s3 --port $port write-flash 0x0 swsdump_sticks3.merged.bin
        if ($LASTEXITCODE -eq 0) {
            return
        }
        Write-Host ""
        Write-Host "Put the StickS3 in download mode: hold its side button about 2 s, until the green LED blinks." -ForegroundColor Yellow
        Read-Host "Then press Enter to try again"
    }
    throw "Flashing the StickS3 failed three times."
}

$python = Find-Python

Write-Host "`n== Getting the files into $workFolder"
New-Item -ItemType Directory -Force $workFolder | Out-Null
Push-Location $workFolder
try {
    # The query string skips GitHub's few-minute cache, so a fix pushed just now is picked up.
    $cacheBuster = [DateTime]::UtcNow.Ticks
    foreach ($file in @("swsdump.py", "swsdump_sticks3.merged.bin")) {
        Invoke-WebRequest "$sourceUrl/${file}?$cacheBuster" -OutFile $file -UseBasicParsing
    }

    Write-Host "`n== Installing pyserial and esptool"
    Invoke-Checked $python @("-m", "pip", "install", "--quiet", "--user", "pyserial", "esptool") "Installing the Python packages"

    Write-Host "`n== Flashing the StickS3"
    Install-StickFirmware $python
    Write-Host ""
    Write-Host "Flashed. Press the StickS3's side button once to restart it: its screen should say Ready." -ForegroundColor Yellow
    Read-Host "Then press Enter"
    Start-Sleep -Seconds 2
    $port = Wait-StickPort

    Write-Host "`n== Dumping the watch, twice (press the watch's button if it hangs at 'Connecting')"
    $stamp = Get-Date -Format "yyyyMMdd-HHmm"
    $first = "kw18-flash-$stamp-1.bin"
    $second = "kw18-flash-$stamp-2.bin"
    & $python swsdump.py $port $first --keep-halted
    if ($LASTEXITCODE -ne 0) {
        Write-Host "`n== The dump failed. Probing the SWS line, for diagnosis"
        & $python swsdump.py $port --probe
        throw "The first dump failed. Send the output above, from 'Dumping the watch' on."
    }
    Invoke-Checked $python @("swsdump.py", $port, $second) "The second dump"

    $firstHash = (Get-FileHash $first -Algorithm SHA256).Hash
    $secondHash = (Get-FileHash $second -Algorithm SHA256).Hash
    Write-Host ""
    if ($firstHash -eq $secondHash) {
        Write-Host "Both dumps match (SHA-256 $firstHash)." -ForegroundColor Green
        Write-Host "Saved in $workFolder. Copy them somewhere safe, in two places."
    } else {
        Write-Host "The dumps differ. Keep both and run this again." -ForegroundColor Red
    }
} finally {
    Pop-Location
}
