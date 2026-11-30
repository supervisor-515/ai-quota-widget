# QuotaPulse — AI Usage Limit Android Widget (v2.0.0)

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
  - 오프스크린 AGY WebView 자동 쓰로틀링(최소 3분)으로 배터리·발열 보호
- **하이브리드 폰 단독 & PC 브릿지 수집**:
  - **폰 단독**: Codex 정식 브라우저 OAuth PKCE(자동 리프레시), Claude 웹 로그인, Antigravity 공식 웹(`antigravity.google.com/remote`) 자동 동기화 + 빠른 입력/붙여넣기
  - **PC 브릿지 (`bridge/quotapulse_bridge.py`) / CodexBar 호환**: Wi-Fi 자동 탐색 + **터미널 QR 코드 스캔 원클릭 페어링**(`quotapulse://bridge?...`)
- **정밀 알림 & 방해 금지**:
  - **리셋 예정 시각 자동 예약 알림** (오프라인/캐시 상태에서도 정확한 시각에 리셋 완료 알림)
  - **2단계 임계치 경고** (1단계 주의 + 2단계 긴급), 서비스별·윈도우별(5h/주간) ON/OFF, 야간 방해 금지 시간대
- **보안 저장**: 모든 토큰·쿠키는 Android Keystore (`AES-256-GCM`)로 기기 내 암호화 보관

## PC 브릿지 빠른 시작 (QR 원클릭 페어링)

Python 3만 있으면 외부 패키지 설치 없이 바로 실행되며, 터미널에 출력되는 **QR 코드를 폰 카메라로 스캔**하면 앱이 열리며 URL과 Bearer 토큰이 자동 연동됩니다:

```bash
python3 bridge/quotapulse_bridge.py --port 8765
```

Tailscale 외부 접속용 QR을 생성하려면 `--public-url`을 지정하세요:

```bash
python3 bridge/quotapulse_bridge.py --port 8765 --public-url http://100.x.y.z:8765
```

`codexbar serve`를 프록시할 수도 있습니다:

```bash
python3 bridge/quotapulse_bridge.py --port 8765 --codexbar-url http://127.0.0.1:8080 --codexbar-token YOUR_TOKEN
```

## 빌드 및 테스트

```bash
# Android 단위 테스트 및 디버그 APK 빌드
./gradlew testDebugUnitTest assembleDebug

# PC 브릿지 단위 테스트
PYTHONPATH=bridge python3 -m unittest bridge/test_bridge.py
```

빌드된 APK 경로: `app/build/outputs/apk/debug/app-debug.apk`
