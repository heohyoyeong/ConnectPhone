# ConnectPhone

Android 스마트폰에서 **VLESS + XTLS-Reality (TLS 1.3)** 암호화 VPN 터널을 통해 내 Windows PC에 안전하게 연결하고, **VPN 인터넷 게이트웨이 · 원격 화면 제어 · 파일 탐색/전송 · PC 모니터링 및 전원 제어**를 한 번에 수행하는 올인원 프로젝트입니다.

## 주요 기능

- **DPI 회피 호환 암호화 VPN (`sing-box` + `hev-socks5-tunnel`)**
  - 일반 HTTPS(TLS 1.3) 트래픽과 유사한 VLESS + XTLS-Reality 터널 사용
  - **전체 인터넷 VPN 게이트웨이 모드** / **PC·로컬망 전용(Split-tunnel) 모드** 전환
  - **QR 코드 스캔 페어링** (CameraX + 오프라인 Google ML Kit)
- **실시간 PC 원격 화면 & 입력 제어**
  - 다중 모니터 화면 스트리밍 (화질/해상도 조절)
  - 직접 터치 모드 / 트랙패드 모드, 한·영·다국어 유니코드 키보드 및 단축키(`Win`, `Alt+Tab`, `Ctrl+C/V`)
- **PC 파일 탐색 & 양방향 전송**
  - 드라이브·폴더 탐색, 파일 다운로드/업로드, 폴더 생성 및 삭제
- **PC 상태 모니터링 & 전원/명령 제어**
  - 실시간 CPU, 메모리, 디스크, 네트워크 속도, 배터리, 가동 시간 모니터링
  - 화면 잠금, 절전, 재부팅, 종료, Wake-on-LAN, 원격 PowerShell 명령 실행

## 보안 설계

- PC 에이전트의 제어 API는 **`127.0.0.1:18443` 로컬 루프백에만 바인딩**되어 외부 네트워크에 직접 노출되지 않습니다.
- 스마트폰은 오직 암호화된 VLESS + Reality VPN 터널과 페어링 시 자동 생성되는 256-bit `X-Auth-Token` 인증을 통과한 경우에만 제어 API에 접근할 수 있습니다.
- 모든 키와 인증 토큰은 각 PC 최초 실행 시 로컬 `data/config.json`에 자동 생성되며 Git에 포함되지 않습니다.

## 프로젝트 구조

```text
ConnectPhone/
├── pc-agent/ConnectPhone.Agent/   # Windows PC 에이전트 (.NET 8 / C#)
├── android/                       # Android 앱 (Kotlin + Jetpack Compose)
├── scripts/download-deps.ps1      # sing-box / hev-socks5-tunnel 자동 다운로드
├── docs/SETUP_GUIDE.md            # 포트포워딩 / DDNS / 외부망 접속 가이드
└── start-pc-agent.bat             # PC 에이전트 원클릭 실행 스크립트
```

## 시작하기

```powershell
# 1. VPN 코어 바이너리 다운로드 (최초 1회)
.\scripts\download-deps.ps1

# 2. Windows PC 에이전트 실행 (자동으로 http://127.0.0.1:18443 대시보드 열림)
.\start-pc-agent.bat

# 3. Android APK 빌드 (android/app/build/outputs/apk/debug/ConnectPhone.apk 생성)
cd android
.\gradlew.bat assembleDebug
```

자세한 방화벽 및 외부망(포트포워딩/DDNS) 설정 방법은 [docs/SETUP_GUIDE.md](docs/SETUP_GUIDE.md)를 참고하세요.
