# QuotaPulse UI 문구 작성 프롬프트 (AGY용)

> 이 문서를 그대로 AGY에 넘기세요. 앱 전체 화면·위젯·알림의 UI 문구를 한 번에 작성하게 하는 프롬프트입니다.

---

## 1. 너의 역할

너는 안드로이드 앱 **QuotaPulse**의 UI 문구 담당이다. 아래 디자인 원칙과 문구 목록에 맞춰 **모든 화면의 문구를 작성**하고, 결과를 지정된 형식으로 내라.

## 2. 앱 소개

- 바이브코딩하는 개발자가 **GPT(Codex) · Claude Code · Gemini(Antigravity)** 세 AI의 사용 한도를 한눈에 보는 앱.
- 한도는 두 종류: **5시간 한도**와 **주간(7일) 한도**. 둘 다 시간이 지나면 100%로 리셋된다.
- 기본 표시는 **남은 %**(설정에서 "쓴 %"로 바꿀 수 있음).
- 주요 화면: 홈 위젯(여러 크기), 앱(한도 / 연동 / 설정), **Vive 모드**(2시간 동안 1분마다 갱신), 가로 **스탠바이** 화면, 진행 알림, 빠른 설정 타일.
- Antigravity는 Gemini 그룹과 Claude/GPT 그룹이 따로 있다.
- Antigravity 한도 **수동 입력 기능은 없앴다.** 관련 문구(붙여넣기, 직접 입력 등)는 쓰지 마라.

## 3. 디자인 톤 (가장 중요)

디자인은 **흑백 + 도트 매트릭스 숫자**, 경고만 빨강인 미니멀 스타일이다. 문구도 그에 맞춘다.

**반드시 지킬 것**
1. **설명 문장 금지.** "지금 제일 급한 건…", "~해 보세요", "~돼요" 같은 말 거는 문장, 친절한 안내 문구, 감탄사는 쓰지 않는다.
2. **라벨은 짧게.** 명사 위주로 한두 단어. 숫자가 주인공이고 문구는 숫자에 붙는 꼬리표다.
3. **영문 라벨은 대문자 + 모노 폰트 전제.** 예: `QUOTA / 5H`, `WK 81`, `LOGIN`, `STANDBY`.
4. **시간 표기는 압축형.** `↻ 2H14`(2시간 14분 뒤 리셋), `↻ 0H47`, `↻ 3D04`, `3H AGO`, Vive 남은 시간 `1:32`.
5. **이모지 금지.** 기호는 `●` `↻` `→` `·` `/` 만 사용한다.
6. **한국어/영어 혼용 기준.** 탭 이름, 설정 항목, 버튼처럼 사용자가 "읽고 고르는" 것은 한국어. 상태값과 단위, 헤더처럼 "흘끗 보는" 것은 영어 대문자. 한 화면 안에서는 섞여도 되지만, 같은 개념은 앱 전체에서 같은 표기를 쓴다(예: 주간은 어디서나 `WK`).

**좋은 예 / 나쁜 예**

| 상황 | 좋은 예 | 나쁜 예 |
|---|---|---|
| 5시간 한도 헤더 | `QUOTA / 5H` | 5시간 동안 남은 사용량이에요 |
| 리셋까지 | `↻ 0H47` | 47분 뒤에 다시 100%가 돼요 |
| 재로그인 필요 | `LOGIN ●` | 다시 로그인해야 해요 · 탭하기 |
| 데이터 오래됨 | `3H AGO` | 3시간 전에 마지막으로 갱신됐어요 |
| 빈 상태 | `--` + `CONNECT →` | 아직 연결된 서비스가 없어요 |

## 4. 글자 수 제한

| 위치 | 최대 길이 |
|---|---|
| 2×1 미니 위젯 서비스 라벨 | 3자 (예: `GPT` `CLD` `GEM`) |
| 2×1 단일 위젯 서비스 라벨 | 12자 |
| 위젯 헤더 / 푸터 | 16자 |
| 버튼 | 한글 6자 / 영문 10자 |
| 설정 항목명 | 한글 8자 |
| 알림 제목 | 20자 |
| 알림 본문 | 40자 |
| 빠른 설정 타일 | 제목 8자, 부제 8자 |

## 5. 작성할 문구 목록

`{}` 안은 앱이 채우는 값이다. 그대로 두고 그 주변 문구만 작성해라. 지금 적힌 값은 디자인 시안의 임시 문구이고, 그대로 써도 되고 고쳐도 된다.

### 5-1. 공통
| ID | 시안 문구 | 비고 |
|---|---|---|
| `svc_gpt` | GPT · CODEX | 앱 내 서비스명 |
| `svc_claude` | CLAUDE CODE | |
| `svc_gemini` | GEMINI · AGY | |
| `svc_agy_gemini` | AGY · GEMINI | AGY 그룹 분리 시 |
| `svc_agy_cgpt` | AGY · CLAUDE/GPT | 좁은 곳은 `AGY · C/GPT` |
| `svc_short_*` | GPT / CLD / GEM | 2×1 미니 전용, 3자 |
| `unit_weekly` | WK {n} | 주간 한도 |
| `unit_reset` | ↻ {h}H{mm} / ↻ {d}D{hh} | 리셋까지 |
| `unit_5h` | 5H | |
| `metric_remaining` | 남은 % | |
| `metric_used` | 쓴 % | |
| `state_none` | -- | 미연동 숫자 자리 |
| `state_login` | LOGIN ● | 재로그인 필요 |
| `state_stale` | {n}H AGO | 마지막 갱신 후 경과 |
| `state_on` | ON | 연결됨 |
| `tab_quota` / `tab_connect` / `tab_settings` | 한도 / 연동 / 설정 | 하단 탭 |

### 5-2. 앱 · 한도(메인)
| ID | 시안 문구 |
|---|---|
| `home_header` | QUOTAPULSE |
| `home_lowest_label` | 가장 낮은 한도 · {SERVICE} 5H |
| `home_sync` | {hh:mm} 동기화 |
| `home_vive_cta` | VIVE MODE · {1H32} → |
| `home_refresh_a11y` | 새로고침 (접근성 라벨) |

### 5-3. 앱 · 연동 (CONNECT)
| ID | 시안 문구 |
|---|---|
| `connect_header` | CONNECT |
| `connect_login_btn` | LOGIN |
| `connect_manage_btn` | (연결된 서비스 관리 버튼) |
| `connect_bridge_label` | PC BRIDGE |
| `connect_bridge_use` | USE |
| `connect_bridge_scanning` | (Wi-Fi 검색 중 표시) |
| `connect_source_label` | SOURCE |
| `connect_source_auto/pc/phone` | AUTO / PC / PHONE |
| `connect_disconnect` | (연동 해제 버튼) |
| `connect_keystore_note` | (토큰을 기기에 암호화 보관한다는 표기. 문장 말고 한 줄 라벨로) |

### 5-4. 앱 · 설정 (SETTINGS)
| ID | 시안 문구 |
|---|---|
| `settings_header` | SETTINGS |
| `settings_vive` | VIVE MODE |
| `settings_vive_standby` | STANDBY |
| `settings_vive_tile` | TILE + |
| `settings_metric` | 표시 |
| `settings_refresh` | 갱신 |
| `settings_refresh_opts` | 15M / 30M / 1H / OFF |
| `settings_agy_split` | AGY 그룹 분리 |
| `settings_reset_alert` | 리셋 알림 |
| `settings_low_alert` | 경고 |
| `settings_low_threshold` | {20} (남은 % 기준) |
| `settings_add_widget` | (위젯 추가 버튼) |
| `settings_test_notif` | (테스트 알림 버튼) |
| `settings_notif_perm` | (알림 권한 요청 버튼) |

### 5-5. 앱 · 첫 실행
| ID | 시안 문구 |
|---|---|
| `onboard_connect` | CONNECT → |
| `onboard_sample` | SAMPLE |
| `sample_badge` | (샘플 데이터 표시 중 배지) |

### 5-6. 위젯
| ID | 시안 문구 | 위젯 |
|---|---|---|
| `w_header_5h` | QUOTA / 5H | 4×2 |
| `w_header_all` | QUOTA | 4×3 |
| `w_footer_metric` | 남은 % | 4×2 |
| `w_sync_time` | {hh:mm} | 공통 |
| `w_plan` | PRO / MAX … | 2×2 |
| `w_agy_title` | AGY | 2×2 AGY |
| `w_tap_refresh_a11y` | (새로고침 접근성 라벨) | 공통 |
| `w_picker_title` | (위젯 서비스 선택 화면 제목) | 2×1 단일 설정 |
| `w_picker_options` | GPT / CLAUDE / AGY / AGY · GEMINI / AGY · C/GPT | |

### 5-7. Vive 모드 · 스탠바이 · 알림 · 타일
| ID | 시안 문구 |
|---|---|
| `vive_badge` | VIVE ● {1H32} |
| `standby_menu_refresh/vive/night/close` | (스탠바이 컨트롤 접근성 라벨 4개) |
| `notif_vive_title` | VIVE {1:32} |
| `notif_vive_body` | GPT {62} · CLAUDE {18} · GEMINI {91} |
| `notif_vive_actions` | STANDBY / REFRESH / STOP |
| `notif_channel_vive` | (알림 채널 이름 + 설명, 시스템 설정에 노출) |
| `notif_reset_title/body` | (한도 100% 리셋 알림) |
| `notif_low_title/body` | (남은 한도 기준 이하 경고 알림) |
| `notif_channel_alert` | (경고 알림 채널 이름 + 설명) |
| `tile_title` | VIVE |
| `tile_on_sub` | {1:32} |
| `tile_off_sub` | OFF |
| `toast_vive_start/stop` | (Vive 시작·중지 시 짧은 피드백) |

### 5-8. 오류·상태 메시지
스낵바·토스트로 뜨는 메시지다. 이것도 한 줄, 최대 24자로 쓴다.
- 동기화 성공 / 실패
- 브릿지 연결 성공 / 실패
- 로그인 완료 / 취소
- 위젯 추가됨 / 이미 있음
- 빠른 설정 타일 추가됨 / 수동 추가 안내

## 6. 출력 형식

1. 위 ID 순서 그대로 **마크다운 표**로 낸다. 열: `ID | 최종 문구 | 글자 수 | 메모(선택)`.
2. 이어서 같은 내용을 안드로이드 **`res/values/strings.xml`** 조각으로 낸다. `{}` 값은 `%1$s`, `%1$d` 형식으로 바꾼다.
3. 원칙을 어긴 시안 문구가 있으면 고친 뒤, 무엇을 왜 바꿨는지 마지막에 3줄 이내로 적는다.
4. 확신이 없는 항목은 후보 2개를 `A / B`로 적는다. 질문하지 말고 끝까지 작성한다.
