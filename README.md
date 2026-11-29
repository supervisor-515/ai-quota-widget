# QuotaPulse — AI Usage Limit Android Widget

**Codex (ChatGPT)**, **Claude Code**, **Antigravity (`agy`)** 세 서비스의 **5시간 한도**, **주간(7일) 한도**, 그리고 **초기화 시간**을 안드로이드 앱·홈 위젯·가로 스탠바이 화면으로 한눈에 모니터링하는 앱입니다.

## 주요 기능

- **기기 직접 연동 (별도 서버 불필요)**:
  - **Codex (ChatGPT)**: 시스템 브라우저 OAuth PKCE 로그인(자동 토큰 갱신) 및 인앱 웹 로그인
  - **Claude Code**: 인앱 웹 로그인(`sessionKey`) 및 OAuth 토큰
  - **Antigravity**: 공식 웹(`antigravity.google.com/remote`) 로그인으로 Gemini · Claude/GPT 모델 그룹의 5시간·주간 한도와 초기화 시간 자동 동기화
- **대시보드 & 가로 스탠바이 화면 (`ViveStandbyActivity`)**:
  - 5시간(바깥 링) / 주간(안쪽 링) 통합 히어로 카드 및 서비스별 초기화 카운트다운·정확한 초기화 시각 표시
  - 폰을 가로로 거치해 GPT · Claude · Gemini 3패널을 크게 띄워두는 스탠바이 모드 (화면 켜짐 유지, 야간 레드 모드, 번인 방지 드리프트)
- **Vive 코딩 모드 (2시간 · 1분 실시간 갱신)**: 상단 빠른 설정창 타일로 한 번에 켜고 끄기
- **3종 홈 화면 위젯**:
  - 2×1 미니 위젯 (GPT · Claude · Gemini 3개 전용)
  - 4×3 통합 위젯 (Antigravity Gemini / Claude·GPT 그룹 분리 표시 지원)
  - 2×1 개별 위젯 (원하는 서비스/그룹 하나만 배치)
- **푸시 알림 (엣지 트리거)**: 한도 초기화 완료(100% 복구) 알림 + 사용자 지정 임계치(기본 80%) 경고
- **보안 저장**: 모든 토큰·쿠키는 Android Keystore (`AES-256-GCM`)로 기기 내 암호화 보관

## 빌드 방법

```bash
./gradlew testDebugUnitTest assembleDebug
```

빌드된 APK 경로: `app/build/outputs/apk/debug/app-debug.apk`
