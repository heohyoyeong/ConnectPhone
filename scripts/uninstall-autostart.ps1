# Removes ConnectPhone PC Agent from Windows Startup and stops background processes.

$runKey = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Run"
if (Get-ItemProperty -Path $runKey -Name "ConnectPhoneAgent" -ErrorAction SilentlyContinue) {
  Remove-ItemProperty -Path $runKey -Name "ConnectPhoneAgent" -ErrorAction SilentlyContinue
  Write-Host "Removed ConnectPhoneAgent from Windows Startup." -ForegroundColor Green
} else {
  Write-Host "ConnectPhoneAgent was not registered in Windows Startup." -ForegroundColor Yellow
}

Get-Process -Name "ConnectPhone.Agent","sing-box" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Write-Host "Stopped ConnectPhone.Agent and sing-box." -ForegroundColor Green
