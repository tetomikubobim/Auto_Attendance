# 자동 출석체크 (AutoAttendance)

갤럭시 스토어·원스토어 출석체크를 접근성 서비스로 대신 눌러 주는 안드로이드 앱.
앱에서 바로 실행하거나, 정해진 시간·잠금 해제 때 실행하게 할 수 있다 (둘 다 기본 꺼짐).

## 설치

1. [최신 릴리스](https://github.com/tetomikubobim/Auto_Attendance/releases/latest)에서 APK 를 받아 설치 (Android 8.0 이상, 막히면 아래 "설치가 막힐 때")
2. 앱의 "켜기" → 접근성 설정에서 이 앱을 켬 (막히면 아래 "접근성이 안 켜질 때")
3. 원스토어가 처음이면 직접 한 번 열어 권한 안내와 로그인을 끝냄
4. "전체 실행"

### 설치가 막힐 때

**1. 갤럭시 "자동 차단"**

설정 → 보안 및 개인정보 보호 → 자동 차단을 끄고, 설치 후 다시 켜기

**2. 플레이 프로텍트 "기기 보호를 위해 앱 차단됨"**

이 앱은 버튼을 대신 누르려고 접근성 권한을 써요. 구글은 브라우저 등으로 받은 앱이 이 권한을 쓰면 악성인지와 상관없이 막을 수 있어요. 그래도 설치하려면

1. Play 스토어 → 프로필 → Play 프로텍트 → 톱니바퀴 → "Play 프로텍트로 앱 검사" 끄기
2. 받은 APK 설치
3. **앱 검사 바로 다시 켜기**

꺼 둔 동안은 폰 보안이 약해지니 다른 앱은 설치하지 마세요. 갤럭시 S23에서 다시 켜고 검사한 결과는 "유해한 앱 없음"이었어요 (2026-12-27, v0.1.3). 찜찜하면 설치하지 않는 걸 추천해요.

### 접근성이 안 켜질 때 ("제한된 설정")

1. 앱에서 "켜기"를 눌러 접근성을 한 번 켜 보기 (막히는 게 정상이고, 막힌 뒤에야 3번 메뉴가 생겨요)
2. 설정 → 애플리케이션 → 자동 출석체크
3. 오른쪽 위 ⋮ → **제한된 설정 허용**
4. 다시 앱에서 "켜기" → 자동 출석체크 켜기

접근성은 화면을 읽고 대신 누를 수 있는 강한 권한이에요. 이 앱은 출석체크와 보상 교환 버튼을 찾아 누르는 데만 쓰고, 코드는 모두 공개돼 있어요.

### 업데이트

하루 한 번 GitHub 릴리스를 확인해 새 버전이 있으면 알림과 앱 화면으로 알려 준다. 앱의 "업데이트"를 누르면 받아서 설치 창을 띄운다 (설치는 직접 누름). "업데이트 확인"으로 바로 확인할 수도 있다.
보상 자동 교환은 Android 11 이상에서만 된다 (화면 글자 인식).

## 구조

```
app/              화면(Compose) + 스토어 목록 조립(AutoAttendApp)
core/             모델 · 시나리오 해석(ScenarioParser) · 실행(ScenarioRunner) · 기록/설정
                  안드로이드 화면과 무관 → 가짜 화면(FakeDriver)으로 단위 테스트
automation/       접근성 서비스(AttendanceService) · 실제 화면 조작(AccessibilityUiDriver)
                  · 실행 순서/재시도/기록(CheckInOrchestrator) · 화면 구조 저장(NodeDumper)
stores/galaxy/    갤럭시 스토어: id, 패키지명, assets/scenarios/galaxy.json
stores/onestore/  원스토어:     id, 패키지명, assets/scenarios/onestore.json
```

의존 방향: `app → automation → core`, `app → stores/* → core`. core 는 아무것도 모른다.

**어디를 누를지는 코드가 아니라 시나리오 JSON에 있다.** 스토어 화면이 바뀌면 대개 JSON만 고친다.
배치·좌표가 아니라 **문구**로 찾고, 공백·줄바꿈은 무시한다 ("출석 체크하기" = "출석체크하기").

## 스토어 추가

1. `stores/새이름/` 모듈 생성 (기존 것 복사): `StorePlugin` 구현 object + `assets/scenarios/<id>.json` + 매니페스트 `<queries>`
2. `settings.gradle.kts` 에 `include(":stores:새이름")`
3. `app/build.gradle.kts` 에 `implementation(project(":stores:새이름"))`, `AutoAttendApp` 목록에 추가

## 시나리오 형식

```jsonc
{
  "storeId": "galaxy", "version": 1, "targetPackage": "com.sec.android.app.samsungapps",
  "dismiss": [ { "label": "오늘그만보기" }, { "text": "닫기" } ],   // 언제 뜰지 모르는 팝업의 닫기 버튼
  "closeFirst": [ { "text": "다음에 하기" } ],   // (선택) 화면을 덮는 동의 창의 거절 버튼. 찾는 버튼이 보여도 먼저 닫음 (최대 5번)
  "helperPackages": [ "com.example.login" ],   // (선택) 스토어가 같이 쓰는 앱. 맨 앞에 와도 중단하지 않음
  "setup": [ { "label": "로그인할아이디를", "message": "로그인한 뒤 다시 실행하세요" } ],   // (선택) 막혔을 때 이 화면이면 기록에 보여 줄 안내
  "steps": [
    { "action": "launch" },
    { "action": "click", "anyOf": [ { "text": "혜택" }, { "desc": "혜택" } ], "timeoutMs": 10000 },
    { "action": "scrollTo", "anyOf": [ { "label": "출석체크하기" } ], "maxScrolls": 12 },
    { "action": "click", "anyOf": [ { "label": "출석체크하기" } ] },
    { "action": "outcome", "timeoutMs": 6000,
      "rules": [ { "label": "출석체크가완료", "status": "SUCCESS" } ] }
  ]
}
```

| action | 하는 일 |
|---|---|
| `launch` | 앱 실행 (`package` 생략 시 targetPackage) |
| `openUri` | 딥링크/URL 열기 |
| `waitFor` / `click` | 요소가 나타날 때까지 기다림 / 기다렸다 누름 |
| `scrollTo` | 보일 때까지 아래로 스크롤 |
| `delay`, `back` | 쉬기, 뒤로 |
| `outcome` | 규칙 중 먼저 보이는 문구로 결과 판정 (끝). `counter`(정규식, 첫 그룹=숫자)를 주면 앞 단계 전보다 1 늘었을 때도 SUCCESS |
| `ocrClick` | 화면을 찍어 읽은 글자(OCR)에서 `text` 를 찾아 그 자리의 눌리는 요소를 누름 (글자 없는 그림 버튼용, Android 11+) |
| `counterClick` | "8일 / 20일" 같은 숫자를 읽어 "9일차" 칸을 누르고, 숫자가 늘었는지로 판정 (끝). `counter` 정규식에 두 번째 괄호(전체 칸 수)가 있으면 다 채웠을 때 "이미 출석함"으로 끝냄. `"resetsMonthly": true` 면 그때 다음 달 1일(앱에서 "매달 N일부터"를 정했으면 다음 달 N일)까지 그 스토어를 쉬게 함 |

선택자(모두 만족해야 일치, 글자 비교는 공백 무시):
`label`(글자나 설명에 포함, **기본으로 쓸 것**) · `text`/`desc`(정확히 같음) · `textContains`/`descContains` · `viewId` · `className`.
`dismiss`: 단계(`click`/`waitFor`/`counterClick`)가 찾는 요소가 안 보이는 동안 이 중 하나가 보이면 눌러서 팝업을 닫는다. 실행당 최대 3번, 결과 판정·스크롤 중에는 안 누름.
`anyOf` 는 앞에서부터 시도한다. 어느 단계든 `"optional": true` 면 실패해도 계속한다. 모르는 키(`_note`)는 무시한다.

### 보상 교환 (`exchange`, 갤럭시 개근상)

출석 뒤 같은 페이지에서 이어서 실행 (설정 "갤럭시 개근상 자동 교환"을 켠 경우만). `counter` 로 읽은 스탬프가 정확히 `need` 개이고,
글자 없는 버튼이 `slots` 개 나란히 있는 줄이 딱 하나이고, OCR 로 칸마다 `slotTexts`·화면에 `screenTexts` 가 보일 때만 `slot` 번째를 누른다.
그다음 `then` 단계(확인 페이지·결과 카드)를 하고, 새로 뜬 글자에서 `rewards` 의 `keyword` 로 받은 보상을 찾아 알림을 보낸다.

### 재빌드 없이 휴대폰에서 고치기

- 출석이 실패하면 막힌 화면의 글자·설명·ID 목록이 `Android/data/app.autoattend/files/dumps/` 에 자동으로 저장됨 (`fail_<storeId>.txt`, 그림은 `captures/<날짜>/`)
- 고친 JSON을 `Android/data/app.autoattend/files/scenarios/<storeId>.json` 에 두면 내장 시나리오 대신 쓰임

## 빌드

```bash
export JAVA_HOME=/c/Android/jdk17
export GRADLE_USER_HOME=C:/Android/gradle-home   # 사용자 폴더 경로에 한글이 있으면 단위 테스트 실행기가 깨짐
./gradlew :core:testDebugUnitTest :app:assembleDebug
```

## 언제 실행되나

| 트리거 | 동작 |
|---|---|
| 잠금 해제 (설정 "잠금 해제 시 자동 실행", **기본 꺼짐**) | 잠금을 풀 때 안 한 스토어만 실행 |
| 정해진 시간 (설정 "예약 실행") | 폰 사용 중 → "대기 중" 알림, 눌러야 실행 (설정 "폰 사용 중에도 바로 실행" 켜면 바로 실행) / **화면이 꺼졌지만 잠기지 않음**(잠금 없음·밀기, 잠금 해제 유지 중, 자동 잠금 시간 전) → 화면을 켜고 실행 후 다시 끔 / **잠김**(PIN·패턴·지문 필요) → "출석체크 대기 중" 알림, **알림을 눌러야** 실행 |
| 실행 중 끼어들기 (홈·전원·다른 앱) | "중단됨" 기록 + "멈췄어요" 알림, **알림을 눌러야** 이어서 실행 |
| 앱의 "전체 실행" | 오늘 안 한 스토어만 실행 |
| 스토어 카드의 "실행" | 오늘 했어도 다시 실행 |

보안 잠금(PIN·패턴·지문)은 앱이 풀 수 없다. 그래서 예약 실행으로 화면을 켜는 건 지금 잠겨 있지 않을 때만 한다.
알람은 재부팅·앱 업데이트·시간 변경 때 다시 건다 (`RescheduleReceiver`).

## 한계 · 알아 둔 것

- 실제로 누르려면 화면이 켜져 있고 잠금이 풀려 있어야 한다.
- 접근성 서비스는 **모든 이벤트를 받아야** 한다 (`typeAllMask`). 서비스 쪽 화면 트리 캐시가 이벤트로 갱신되기 때문에, 안 받으면 탭 전환 뒤에도 옛 화면을 본다.
- 스토어 앱은 항상 첫 화면부터 연다 (`FLAG_ACTIVITY_CLEAR_TASK`). 이전에 보던 화면에서 시작하면 시나리오가 어긋난다.
- 갤럭시 스토어 출석 페이지는 웹페이지(WebView)인데, 접근성 서비스가 켜져 있으면 글자가 읽힌다. 결과 문구는 1~2초만 떴다 사라진다.
- 갤럭시 스토어는 매주 월요일 초기화 후 약관 동의를 새로 받는다 — 시나리오가 **자동으로 동의하고** 진행한다.
- 원스토어는 이미 출석한 날 칸을 눌러도 반응이 없어서 "숫자 그대로 = 이미 출석" 으로 본다.
