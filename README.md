# QuotaPulse — AI Usage Limit Android Widget (v2.3.1)

**Codex**, **Claude Code**, **Antigravity (`agy`)** 세 서비스의 **5시간 한도**와 **주간(7일) 한도**를 안드로이드 홈 화면 위젯·대시보드·빠른 설정 타일로 한눈에 모니터링하는 앱입니다.

## 주요 기능

- **3종 홈 화면 위젯 + 테마/투명도 커스터마이징**:
  - **2×1 초슬림 3서비스 미니 위젯**: 원하는 3개 슬롯(`GPT`, `Claude`, `Gemini`, `AGY C/GPT`, `AGY 통합`) 자유 배치, 상태 점 색상(정상/캐시/오류), 선택적 리셋 카운트다운 표시
  - **4×3 통합 위젯**: Codex · Claude Code · Antigravity(Gemini / Claude·GPT 분리 또는 통합) 한눈에 확인
  - **2×1 개별 컴팩트 위젯**: 원하는 단일 서비스/그룹만 별도 배치
  - **위젯 스타일**: 다크 / 라이트 / 시스템 자동 테마 + 배경 불투명도 `0%~100%` 조절
- **스마트 대시보드 & 소비 분석**:
  - **지금 가장 여유로운 AI** 추천 배너 및 가장 빠른 리셋 예고
  - **경과 시간 페이스 마커** & **소비 속도(Burn Rate) 기반 소진 예상 시각**
  - **사용량 추이 미니 그래프(스파크라인)** (로컬 7일 롤링 히스토리)
  - 당겨서 새로고침(Pull-to-Refresh) & 30초 실시간 카운트다운 틱
- **Vibe 코딩 실시간 모드 & 상단 빠른 설정 타일**:
  - 지속 시간(`30분 / 1시간 / 2시간 / 4시간`), 갱신 주기(`1분 / 3분 / 5분`), **화면 꺼짐 시 절전 일시 정지**, 알림바 `+1시간 연장` 및 확장 요약 지원
  - **삼성 나우바 / Android 16 Live Updates 지원**: One UI 8+(Android 16+)에서 Vibe 모드 활성화 시 가장 낮은 5H 잔량(`C 42%`, `G 85%` 등)을 나우바·상태바 칩에 표시하고 탭 시 `BigTextStyle` 전체 요약 확장 (갤럭시 개인 설치 시 `개발자 옵션 → 모든 앱의 실시간 알림` 활성화 필요)
  - 오프스크린 AGY WebView 자동 쓰로틀링(최소 3분)으로 배터리·발열 보호
- **폰 단독 수집 (PC 불필요)**: Codex 브라우저 OAuth PKCE(자동 리프레시), Claude 웹 로그인, Antigravity 공식 웹(`antigravity.google.com/remote`) 자동 동기화 — 5시간·주간 한도와 초기화 시간
- **가로 스탠바이 화면**: Vibe 모드 중 폰을 가로로 거치하면 GPT · Claude · Gemini 3칸 표시 (야간 모드, 번인 방지)
- **정밀 알림 & 방해 금지**:
  - **리셋 예정 시각 자동 예약 알림** (오프라인/캐시 상태에서도 정확한 시각에 리셋 완료 알림)
  - **2단계 임계치 경고** (1단계 주의 + 2단계 긴급), 서비스별·윈도우별(5h/주간) ON/OFF, 야간 방해 금지 시간대
- **보안 저장**: 모든 토큰·쿠키는 Android Keystore (`AES-256-GCM`)로 기기 내 암호화 보관

## 빌드 및 테스트

```bash
# Android 단위 테스트 및 디버그 APK 빌드
./gradlew testDebugUnitTest assembleDebug
```

빌드된 APK 경로: `app/build/outputs/apk/debug/app-debug.apk`

### 공용 서명키

`signing/quotapulse-release.jks` + `signing/signing.properties`로 debug·release 모두 같은 키로 서명합니다. 로컬·AGY·CI·클라우드 어디서 빌드해도 기존 설치 위에 업데이트됩니다. (저장소는 private 유지)

인증서 SHA-256: `29:55:31:25:1D:76:E5:24:BA:67:D6:CE:54:E5:C9:37:75:E3:BC:E0:DE:3C:EE:02:2A:99:A3:2F:DB:AA:82:1A`
