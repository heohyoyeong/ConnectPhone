# ConnectPhone 사용 및 외부(러시아/해외) 접속 가이드

## 1. 빠른 시작 (같은 Wi-Fi에서 먼저 테스트)

### Step 0: 외부 VPN 코어 바이너리 다운로드 (최초 1회)
저장소를 클론한 직후 프로젝트 루트에서 아래 스크립트를 1회 실행합니다.
```powershell
.\scripts\download-deps.ps1
```

### Step 1: Windows PC 에이전트 실행
루트의 `start-pc-agent.bat`를 실행하거나 PowerShell에서 실행합니다.
```powershell
cd pc-agent\ConnectPhone.Agent
dotnet run
```
실행 후 PC 브라우저에서 **`http://127.0.0.1:18443`** 을 열면 QR 코드와 설정 대시보드가 표시됩니다.

### Step 2: Windows 방화벽 포트 허용 (최초 1회, 관리자 PowerShell)
기본 VPN 수신 포트(`8443`, 변경 가능)를 Windows 방화벽에서 허용합니다.
```powershell
New-NetFirewallRule -DisplayName "ConnectPhone VPN" -Direction Inbound -Protocol TCP -LocalPort 8443 -Action Allow
```

### Step 3: Android 앱 빌드, 설치 및 페어링
1. `android/` 폴더에서 `./gradlew assembleDebug` 실행 시 `android/app/build/outputs/apk/debug/ConnectPhone.apk`가 생성됩니다.
2. APK를 스마트폰에 설치합니다.
   - USB 디버깅 연결 시: `adb install -r android\app\build\outputs\apk\debug\ConnectPhone.apk`
3. 앱에서 **QR 스캔하기** 버튼으로 PC 대시보드의 QR 코드를 스캔합니다.
4. 같은 Wi-Fi에서 테스트할 때는 **접속 경로 → `같은 Wi-Fi (LAN)`** 을 선택한 뒤 중앙의 큰 VPN 전원 버튼을 누릅니다.

---

## 2. 러시아 및 해외 / 5G 외부망에서 접속하기

집 PC에 외부에서 접속하려면 다음 두 가지 중 하나를 설정합니다.

### 방법 A: 집 공유기 포트포워딩 + 무료 DDNS (무료, 최고 속도 권장)
1. **고정 내부 IP**: 공유기 관리자 페이지에서 PC의 내부 IP(예: `192.168.0.10`)를 DHCP 고정 할당합니다.
2. **포트포워딩**: 공유기에서 **외부 TCP `443` → 내부 PC IP `8443`** 으로 포트포워딩합니다.
   - **왜 외부 포트 `443`인가요?** 러시아 등 엄격한 네트워크/공공 Wi-Fi 환경에서도 HTTPS 표준 포트(`443`) + `VLESS + XTLS-Reality (TLS 1.3)` 조합은 일반 웹 트래픽과 구별이 어려워 차단 확률이 가장 낮습니다.
3. **DDNS 설정**: 공유기 내장 DDNS 또는 무료 DuckDNS(`myhome.duckdns.org`)를 연결합니다.
4. **PC 에이전트 대시보드(`http://127.0.0.1:18443`) 설정**:
   - **외부 접속 주소**: `myhome.duckdns.org` (또는 공인 IP)
   - **공유기 외부 포트**: `443`
   - **Reality 위장 SNI**: 기본 `www.microsoft.com` (현지 ISP에 따라 `www.apple.com`, `www.samsung.com`, `yandex.ru` 등으로 변경 가능)
   - **설정 저장 & VPN 재시작** 클릭 → 스마트폰에서 QR 재스캔 또는 `서버 편집`에서 주소 반영.
5. 스마트폰에서 **접속 경로 → `외부망 (해외/5G)`** 선택 후 VPN 연결!

### 방법 B: 공유기 포트포워딩이 불가능한 경우 (CGNAT / 기숙사 등)
집 인터넷이 사설 IP(CGNAT)라 포트포워딩이 안 된다면, 저가형 해외/국내 Linux VPS 1대에 `sing-box` 중계 노드를 두고 PC와 폰이 모두 해당 VPS로 연결하도록 확장할 수 있습니다.

---

## 3. 트래픽 모드 안내
- **전체 인터넷 VPN (`FULL_GATEWAY`)**: 스마트폰의 모든 인터넷 트래픽이 집 PC를 통해 나갑니다.
- **PC·로컬망 전용 (`LOCAL_ONLY`)**: 일반 인터넷은 스마트폰 자체 망을 쓰고, 집 PC 원격 제어·파일·RDP(`3389`)·SSH(`22`)·로컬 웹서비스만 VPN 터널을 통과합니다.
