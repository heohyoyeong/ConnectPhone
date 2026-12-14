# Downloads required open-source VPN core binaries (sing-box & hev-socks5-tunnel)
# Run once after cloning this repository: .\scripts\download-deps.ps1

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$SingBoxVersion = "1.14.9"
$HevVersion = "2.21.0"

$root = Split-Path -Parent $PSScriptRoot
$tmpDir = Join-Path $env:TEMP "ConnectPhone-deps"
New-Item -ItemType Directory -Force -Path `
  $tmpDir, `
  (Join-Path $root "pc-agent\ConnectPhone.Agent\bin-deps"), `
  (Join-Path $root "android\app\libs"), `
  (Join-Path $root "android\app\src\main\jniLibs\arm64-v8a"), `
  (Join-Path $root "android\app\src\main\jniLibs\armeabi-v7a"), `
  (Join-Path $root "android\app\src\main\jniLibs\x86_64") | Out-Null

Write-Output "1/3 Downloading hev-socks5-tunnel v$HevVersion AAR..."
$hevDest = Join-Path $root "android\app\libs\hev-socks5-tunnel.aar"
curl.exe -L -s -S -o $hevDest "https://github.com/heiher/hev-socks5-tunnel/releases/download/$HevVersion/hev-socks5-tunnel.aar"

Write-Output "2/3 Downloading sing-box v$SingBoxVersion (Windows amd64)..."
$sbWinZip = Join-Path $tmpDir "sing-box-win.zip"
$sbWinTmp = Join-Path $tmpDir "sb_win"
curl.exe -L -s -S -o $sbWinZip "https://github.com/SagerNet/sing-box/releases/download/v$SingBoxVersion/sing-box-$SingBoxVersion-windows-amd64.zip"
if (Test-Path $sbWinTmp) { Remove-Item -Recurse -Force $sbWinTmp }
Expand-Archive -Path $sbWinZip -DestinationPath $sbWinTmp -Force
$sbExe = Get-ChildItem -Recurse -Path $sbWinTmp -Filter "sing-box.exe" | Select-Object -First 1
Copy-Item -Path $sbExe.FullName -Destination (Join-Path $root "pc-agent\ConnectPhone.Agent\bin-deps\sing-box.exe") -Force

Write-Output "3/3 Downloading sing-box v$SingBoxVersion (Android arm64/arm/amd64)..."
$archMap = @{ "arm64" = "arm64-v8a"; "arm" = "armeabi-v7a"; "amd64" = "x86_64" }
foreach ($k in $archMap.Keys) {
  $abi = $archMap[$k]
  $tgz = Join-Path $tmpDir "sing-box-android-$k.tar.gz"
  $extDir = Join-Path $tmpDir "sb_and_$k"
  curl.exe -L -s -S -o $tgz "https://github.com/SagerNet/sing-box/releases/download/v$SingBoxVersion/sing-box-$SingBoxVersion-android-$k.tar.gz"
  if (Test-Path $extDir) { Remove-Item -Recurse -Force $extDir }
  New-Item -ItemType Directory -Force -Path $extDir | Out-Null
  tar -xzf $tgz -C $extDir
  $bin = Get-ChildItem -Recurse -Path $extDir -Filter "sing-box" | Select-Object -First 1
  Copy-Item -Path $bin.FullName -Destination (Join-Path $root "android\app\src\main\jniLibs\$abi\libsingbox.so") -Force
}

Remove-Item -Recurse -Force $tmpDir
Write-Output "Done! All VPN core dependencies are installed."
