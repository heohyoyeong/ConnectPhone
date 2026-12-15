# Run as Administrator to enable Wake-on-LAN on physical Ethernet adapters
# and disable Windows Fast Startup (which often blocks WoL after shutdown).

$ErrorActionPreference = "Continue"

$isAdmin = ([Security.Principal.WindowsPrincipal] [Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
  Write-Host "[ERROR] 관리자 권한으로 실행해 주세요. (enable-wol.bat 우클릭 -> 관리자 권한으로 실행)" -ForegroundColor Red
  exit 1
}

Write-Host "=== 1. 물리 이더넷 어댑터 Wake-on-LAN 활성화 ===" -ForegroundColor Cyan
$adapters = Get-NetAdapter | Where-Object {
  $_.Status -eq 'Up' -and
  $_.HardwareInterface -eq $true -and
  $_.InterfaceDescription -notmatch "Virtual|VMware|Hyper-V|TAP|Loopback|Wi-Fi|Wireless"
}

foreach ($nic in $adapters) {
  Write-Host "Adapter: $($nic.Name) ($($nic.InterfaceDescription)) MAC=$($nic.MacAddress)"

  # Enable Magic Packet & Shutdown Wake-on-LAN advanced properties if present
  $props = Get-NetAdapterAdvancedProperty -Name $nic.Name -ErrorAction SilentlyContinue
  foreach ($p in $props) {
    if ($p.RegistryKeyword -in @("*WakeOnMagicPacket", "S5WakeOnLan", "WakeOnMagicPacket", "ShutdownWakeOnLan") -or
        $p.DisplayName -match "Wake on Magic Packet|Shutdown Wake-On-Lan|매직 패킷|종료 Wake-On-Lan") {
      try {
        Set-NetAdapterAdvancedProperty -Name $nic.Name -RegistryKeyword $p.RegistryKeyword -RegistryValue 1 -ErrorAction Stop
        Write-Host "  Enabled: $($p.DisplayName) ($($p.RegistryKeyword))" -ForegroundColor Green
      } catch {
        Write-Host "  Skip $($p.DisplayName): $_" -ForegroundColor Yellow
      }
    }
    if ($p.RegistryKeyword -in @("EEE", "GreenEthernet", "PowerSavingMode") -or
        $p.DisplayName -match "Energy-Efficient Ethernet|Green Ethernet|에너지 효율") {
      try {
        Set-NetAdapterAdvancedProperty -Name $nic.Name -RegistryKeyword $p.RegistryKeyword -RegistryValue 0 -ErrorAction Stop
        Write-Host "  Disabled power-saving: $($p.DisplayName)" -ForegroundColor Green
      } catch { }
    }
  }

  # Enable WakeOnMagicPacket via NetAdapterPowerManagement & powercfg
  try {
    Enable-NetAdapterPowerManagement -Name $nic.Name -WakeOnMagicPacket -ErrorAction SilentlyContinue
  } catch { }
  powercfg /deviceenablewake "$($nic.InterfaceDescription)"
}

Write-Host ""
Write-Host "=== 2. Windows 빠른 시작(Fast Startup) 비활성화 ===" -ForegroundColor Cyan
Set-ItemProperty -Path "HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power" -Name "HiberbootEnabled" -Value 0
Write-Host "  HiberbootEnabled = 0 적용 완료" -ForegroundColor Green

Write-Host ""
Write-Host "=== 3. Wake-Armed 장치 확인 ===" -ForegroundColor Cyan
powercfg /devicequery wake_armed

Write-Host ""
Write-Host "[참고] PC 완전 종료 후에도 WoL이 동작하려면 BIOS/UEFI에서:" -ForegroundColor Yellow
Write-Host "  - Power On By PCI-E / Wake on LAN : Enabled" -ForegroundColor Yellow
Write-Host "  - ErP / Deep Sleep                : Disabled" -ForegroundColor Yellow
Write-Host "  - 외부(5G/러시아)에서 켤 경우 공유기에서 UDP 포트 9 포트포워딩(또는 공유기 WoL 기능)이 필요합니다." -ForegroundColor Yellow
