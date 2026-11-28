# QuotaPulse — AI Usage Limit Android Widget

**Codex**, **Claude Code**, **Antigravity (`agy`)** 세 서비스의 **5시간 한도**와 **주간(7일) 한도**를 안드로이드 홈 화면 위젯으로 한눈에 모니터링하는 앱입니다.

## 주요 기능

- **3개 서비스 통합 홈 위젯 (4×3 리사이즈)**: Codex, Claude Code, Antigravity의 5시간·주간 게이지와 리셋 카운트다운을 한 카드에 표시
- **Antigravity 모델 그룹 분리 표시**: `Gemini` 그룹(5h·주간)과 `Claude/GPT` 그룹(5h·주간)을 분리하거나 하나로 요약 표시 전환 가능
- **서비스별 개별 컴팩트 위젯 (2×1 / 2×2)**: 위젯 추가 시 `Codex`, `Claude Code`, `Antigravity 통합`, `AGY · Gemini`, `AGY · Claude/GPT` 중 선택 배치
- **하이브리드 데이터 수집**:
  - **폰 단독 조회**: 인앱 WebView 로그인(세션 쿠키) 및 CLI OAuth 토큰(Codex 자동 리프레시 포함)
  - **PC 브릿지 / CodexBar 연동**: 동봉된 경량 Python 브릿지(`bridge/quotapulse_bridge.py`) 또는 `codexbar serve` (`GET /dashboard/v1/snapshot`) 자동 호환
- **푸시 알림 (엣지 트리거)**: 한도 리셋 완료(100% 복구) 알림 + 사용자 지정 임계치(기본 80%) 도달 경고
- **수동 새로고침 & 백그라운드 자동 갱신**: 위젯 우측 상단 새로고침 버튼 + WorkManager 주기 설정(15분 / 30분 / 1시간 / 수동)
- **보안 저장**: 모든 토큰·쿠키는 Android Keystore (`AES-256-GCM`)로 기기 내 암호화 보관

## PC 브릿지 빠른 시작 (Antigravity `agy` + 3개 통합 추천)

Python 3만 있으면 외부 패키지 설치 없이 바로 실행됩니다:

```bash
python3 bridge/quotapulse_bridge.py --port 8765
```

이미 `codexbar serve`를 실행 중이라면 앱에 CodexBar 주소를 바로 넣거나 아래처럼 프록시할 수 있습니다:

```bash
codexbar serve --host 0.0.0.0 --port 8080 --dashboard-token YOUR_TOKEN
```

외부 네트워크에서도 접속하려면 PC와 안드로이드 폰을 [Tailscale](https://tailscale.com)로 연결하고 Tailscale IP(`http://100.x.y.z:8765`)를 앱의 **연동 탭 → PC 브릿지 URL**에 입력하면 됩니다.

## 빌드 방법

```bash
./gradlew testDebugUnitTest assembleDebug
```

빌드된 APK 경로: `app/build/outputs/apk/debug/app-debug.apk`
