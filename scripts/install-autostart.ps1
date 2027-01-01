# Registers ConnectPhone PC Agent to auto-start silently on Windows login
# and launches it immediately in the background.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$projDir = Join-Path $root "pc-agent\ConnectPhone.Agent"
$releaseDir = Join-Path $projDir "bin\Release\net8.0-windows"
$releaseExe = Join-Path $releaseDir "ConnectPhone.Agent.exe"
$debugDataDir = Join-Path $projDir "bin\Debug\net8.0-windows\data"
$releaseDataDir = Join-Path $releaseDir "data"

Write-Host "1/4 Stopping any running ConnectPhone.Agent..." -ForegroundColor Cyan
Get-Process -Name "ConnectPhone.Agent","sing-box" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 600

Write-Host "2/4 Building ConnectPhone.Agent (Release)..." -ForegroundColor Cyan
Push-Location $projDir
dotnet build -c Release --nologo
$buildCode = $LASTEXITCODE
Pop-Location
if ($buildCode -ne 0 -or -not (Test-Path $releaseExe)) {
  throw "Release build failed with exit code $buildCode"
}

# Preserve existing pairing keys/config from Debug run so phone does NOT need re-pairing
if ((Test-Path (Join-Path $debugDataDir "config.json")) -and -not (Test-Path (Join-Path $releaseDataDir "config.json"))) {
  New-Item -ItemType Directory -Force -Path $releaseDataDir | Out-Null
  Copy-Item -Path (Join-Path $debugDataDir "config.json") -Destination (Join-Path $releaseDataDir "config.json") -Force
  Write-Host "    Migrated existing pairing config.json (no re-pairing needed!)" -ForegroundColor Green
}

Write-Host "3/4 Creating silent launcher and registering Windows Startup..." -ForegroundColor Cyan
$vbsPath = Join-Path $releaseDir "launch-hidden.vbs"
$vbsContent = @"
Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
dir = fso.GetParentFolderName(WScript.ScriptFullName)
shell.CurrentDirectory = dir
shell.Run """" & dir & "\ConnectPhone.Agent.exe""", 0, False
"@
Set-Content -Path $vbsPath -Value $vbsContent -Encoding ASCII
if (Test-Path -LiteralPath (Join-Path $releaseDataDir 'secondary-listener.enabled')) {
  & (Join-Path $PSScriptRoot 'register-secondary-launcher.ps1')
}

$runKey = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Run"
$cmdVal = "wscript.exe `"$vbsPath`""
Set-ItemProperty -Path $runKey -Name "ConnectPhoneAgent" -Value $cmdVal
Write-Host "    Registered HKCU Run -> $cmdVal" -ForegroundColor Green

Write-Host "4/4 Starting ConnectPhone.Agent in background..." -ForegroundColor Cyan
Start-Process -FilePath "wscript.exe" -ArgumentList "`"$vbsPath`""
Start-Sleep -Seconds 3

try {
  $st = Invoke-RestMethod -Uri "http://127.0.0.1:18443/local/status" -TimeoutSec 5
  Write-Host "    Agent running! VPN=$($st.vpnRunning) | LAN=$($st.lanIp):$($st.config.vpnListenPort)" -ForegroundColor Green
  Write-Host "    Dashboard: http://127.0.0.1:18443" -ForegroundColor Green
} catch {
  Write-Host "    Warning: Agent started but status check failed: $_" -ForegroundColor Yellow
}
