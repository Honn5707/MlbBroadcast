# 비시즌 가상 MLB API 설계 (개정)

### 1. 설계 의도

MLB 시즌이 끝나면 실제 API에서 경기 데이터를 받을 수 없어, 매치 시스템과 연관 로직(베팅, 포인트)을 검증할 수 없다. 실제 MLB Stats API와 같은 형식으로 응답하는 가상 API를 만들어, 비시즌에도 전체 흐름(폴링 → 타석 저장 → FINAL → 정산)을 검증한다.

### 2. 구성

- 메인 앱과 분리된 **별도 프로젝트(`statsapi-sim`)**로 만들고, Gradle 빌드와 Docker 컨테이너도 따로 둔다.
  - Spring Boot 4.1.1 / Java 21, 포트 9000, 컨텍스트 경로 `/statsapi-sim`
  - 헬스 엔드포인트: `GET /statsapi-sim/actuator/health`
- 앱은 코드를 바꾸지 않고, **`sim` 프로필로 MLB 호출 주소와 DB 접속 정보만 교체**한다.
- sim 스택은 docker compose `sim` 프로필 하나로 **매번 새로 만든다**.

| 서비스 | 역할 | 데이터 |
|---|---|---|
| `mysql-sim` | sim 전용 DB | 볼륨 없음. 뜰 때마다 스키마와 마스터 시드를 다시 넣는다(7장) |
| `redis-sim` | sim 전용 캐시 | 볼륨 없음 |
| `statsapi-sim` | 가상 MLB API | 경기 상태는 메모리에만 둔다 |
| `app-sim` | 메인 앱(sim 프로필) | 위 세 서비스가 healthy가 된 뒤 시작 |

- 실행: `docker compose --profile sim down && docker compose --profile sim up -d --build`
- mysql-sim의 `/var/lib/mysql`, redis-sim의 `/data`는 **tmpfs(메모리)**로 둔다. 이미지가 이 경로를 VOLUME으로 선언해 볼륨을 지정하지 않아도 익명 볼륨이 생기고, 재시작이나 `up --force-recreate` 때 데이터가 남기 때문이다.
- sim DB 직접 조회: `localhost:3307` / `simmlbbroadcast` / `sim` / `sim` (호스트 3306은 로컬 MySQL이 사용 중이며 sim과 무관)
- 종료: `docker compose --profile sim down`
- 접속 주소
  - 호스트: `http://localhost:9000/statsapi-sim`
  - 앱 컨테이너: `http://statsapi-sim:9000/statsapi-sim/api`
- 운영 앱 jar와 이미지에는 포함하지 않는다(루트 `.dockerignore`에 `statsapi-sim/`).
- main 프로필 서비스(`app-main`, `mysql`, `redis`)와 그 볼륨은 바꾸지 않는다.

### 3. 처리하는 API 호출

앱은 base-url 하나로 모든 MLB API를 호출한다. 그래서 가상 서버가 모든 경로를 받고, 경로에 따라 **가상 응답**과 **실제 API 중계** 중 하나로 처리한다.

**3-1. 가상 응답 (경기 데이터)**

| 앱 메서드 | 호출 경로 | 응답 타입 | 녹화본 |
| --- | --- | --- | --- |
| getListOfSchedule(LocalDate) | `/v1/schedule?sportId=1&date={date}` | ScheduledListResponse | schedule.json |
| getCurrentPlay(gamePk) | `/v1/game/{gamePk}/playByPlay` | CurrentPlayResponse | playByPlay.json |
| getAllPlays(gamePk) | `/v1/game/{gamePk}/playByPlay` | AllPlaysResponse | playByPlay.json |
| getLineUp(gamePk) | `/v1/game/{gamePk}/boxscore` | LineUpResponse | boxscore.json |
| getDefenseLineUp(gamePk) | `/v1/game/{gamePk}/linescore` | DefenseLocationResponse | linescore.json |
| getGameStatus(gamePk) | `/v1.1/game/{gamePk}/feed/live` | GameStatusResponse | live.json |

- `getCurrentPlay`와 `getAllPlays`는 같은 경로를 `fields`만 다르게 호출한다. 그래서 **playByPlay 전체 응답 하나**로 처리하고, 앱이 각자 `currentPlay`와 `allPlays`를 골라 파싱한다.
- 결과적으로 경로 처리기는 5개다.
- 5개 응답은 모두 **같은 경기 상태 하나**에서 만든다. 그래서 응답끼리 내용이 어긋나지 않는다. 실제 API에서도 `live.liveData.plays`는 playByPlay와 같다.

**3-2. 실제 API 중계 (고정 데이터)**

| 앱 메서드 | 호출 경로 |
| --- | --- |
| getTeamData() | `/v1/teams` |
| getPlayerData(teamId) | `/v1/teams/{teamId}/roster` |
| getSeasonStats(group, season) | `/v1/stats` |

- 경기와 무관하고 비시즌에도 실제 API에서 받을 수 있는 데이터다. 그래서 가상 서버가 실제 `statsapi.mlb.com`으로 **쿼리 그대로** 중계하고, 상태 코드와 본문도 그대로 돌려준다.
- **중계는 위 세 경로만** 한다. 그 밖의 경로(예: `/v1/people/{id}`, `/v1/teams/{id}`, `/v1/standings`)는 실제 API를 호출하지 않고 404로 응답한다.
- 실제 API에 연결하지 못하거나 타임아웃이 나면 502로 응답한다. 앱은 이를 일시 장애로 보고 재시도한다.
- 중계 대상 주소는 `SIM_UPSTREAM_BASE_URL`로 지정한다(기본값 `https://statsapi.mlb.com/api`).

### 4. 경기 모델

**진행 구조**: 경기 → 이닝(초/말) → 타석 → 투구

- 경기는 **서버 시작 시 1개 생성**된다.
  - 이때(경기 시작 전) **경기 전체를 미리 시뮬레이션**해 둔다.
  - 응답은 미리 만든 데이터를 현재 시각 기준으로 잘라서 보여 준다.
- 시간 흐름
  - 경기 시작 시각은 `서버 시작 + SIM_START_DELAY_MIN분`을 **초 단위로 올린 값**이다. gameDate가 초 단위라, 소수 초가 있으면 앱의 첫 상태 조회가 실제 시작보다 먼저 도착해 LIVE 감지가 60초 늦어진다.
  - n번째 투구(1부터 셈)는 `경기 시작 + n × SIM_PITCH_INTERVAL_SEC초`에 던진다.
  - 타석과 이닝 사이에 쉬는 시간은 없다.
  - 마지막 투구 시각에 FINAL이 되고, 그 뒤로 계속 FINAL을 유지한다.
  - 경기가 끝나도 다음 경기는 만들지 않는다. 새 경기를 보려면 서버를 재시작한다.
- 상태와 경계(정각 포함)

| 시각 | 상태 | abstractGameState / codedGameState / detailedState / statusCode / abstractGameCode |
|---|---|---|
| `now < 시작` | SCHEDULED | Preview / S / Scheduled / S / P |
| `시작 ≤ now < 마지막 투구 시각` (시작 정각은 LIVE, 투구 0개) | LIVE | Live / I / In Progress / I / L |
| `now ≥ 마지막 투구 시각` (마지막 투구 정각부터) | FINAL | Final / F / Final / F / F |
- 투구
  - 구종은 직구(FF, Four-Seam Fastball) 하나로 고정한다.
  - 타석은 `SIM_PITCHES_PER_AT_BAT`개의 투구로 이루어진다.
  - 앞선 투구는 볼/스트라이크를 50:50으로 정한다. 한도(볼 ≤ 3, 스트라이크 ≤ 2)에 걸리면 반대 판정으로 바꿔서 타석이 끝나지 않게 한다.
  - **마지막 투구만 인플레이**이고, 이 공이 타석 결과를 정한다.
- 타석 결과

| 결과 | 확률 | 처리 |
|---|---|---|
| 아웃 | 80% | 아웃 +1, 주자는 움직이지 않음 |
| 단타 | 18% | 주자 한 루씩 진루, 3루 주자 득점, 타자는 1루 |
| 홈런 | 2% | 주자와 타자 전원 득점 |

- 볼넷, 도루, 병살, 선수 교체는 없다. 타순은 1~9번을 반복하고, 이닝이 바뀌어도 이어진다. 3아웃이면 공수를 교대하고 누상을 비운다.

**종료 조건** (`MIN` = `SIM_MIN_INNINGS`(9), `MAX` = `SIM_MAX_INNINGS`(13))

- MIN회 이후 **초 공격이 끝났을 때 홈팀이 앞서면** 말 공격을 하지 않고 FINAL.
  - 연장전에서는 이 상황이 생길 수 없으므로 실제로는 9회 초에만 해당한다.
- MIN회 이후 **말 공격 중 홈팀이 앞서는 순간** FINAL(끝내기).
  - 홈런이면 모든 득점이 인정된다.
- MIN회 이후 **말 공격이 끝났을 때 원정팀이 앞서면** FINAL.
- 동점이면 연장한다. **MAX회 말 3아웃 시점에 동점이면 무승부(승자 없음)**다.
  - 실제 MLB에는 없는 가상 서버만의 규칙이다.
  - 앱은 무승부를 `winSide = NONE`으로 받아 환불로 처리한다.

**재현성**

- 난수는 `java.util.Random(시드)`를 쓴다. 알고리즘이 명세로 고정되어 있어서 JVM과 무관하게 같은 수열이 나온다.
- 난수를 쓰는 순서는 타석마다 "앞선 투구 판정 (투구 수 − 1)번 → 타석 결과 1번"이다. 판정이 한도 때문에 바뀌는 경우에도 난수는 하나씩 쓴다.
- 시간은 주입한 `Clock`으로 계산한다. 그래서 폴링 시점과 무관하게 같은 시드면 같은 경기가 나온다.

### 5. 설정 변수

| 환경변수 | 기본값 | 설명 |
| --- | --- | --- |
| SIM_START_DELAY_MIN | 5 | 서버 시작 후 경기 시작까지(분). 0 이상 |
| SIM_PITCH_INTERVAL_SEC | 2 | 투구 간격(초). 0보다 커야 함 |
| SIM_PITCHES_PER_AT_BAT | 4 | 타석당 투구 수. **1~6**만 허용(결과를 정하는 공 앞에 볼 3 + 스트라이크 2 = 최대 5구) |
| SIM_OUT_RATE / SIM_HIT_RATE / SIM_HR_RATE | 0.80 / 0.18 / 0.02 | 타석 결과 확률. 합은 1.0이어야 하고, 아웃 확률은 0보다 커야 함(0이면 경기가 끝나지 않음) |
| SIM_MIN_INNINGS / SIM_MAX_INNINGS | 9 / 13 | 정규 / 최대 이닝 |
| SIM_SEED | 42 | 같은 시드면 같은 경기 |
| SIM_SCENARIO | NORMAL | NORMAL / CANCELED / FAULT. 아래 설명 참고 |
| SIM_CANCEL_AFTER_SEC | 0 | CANCELED 전용. 경기 시작 몇 초 뒤에 취소할지(0 = 시작 시각). 경기 종료 전이어야 함 |
| SIM_FAULT_TYPE | - | FAULT 전용(필수). HTTP_5XX / TIMEOUT / BROKEN_JSON / MISSING_SCORE / MISSING_STATUS / MISSING_PLAYS |
| SIM_FAULT_TARGET | - | FAULT 전용(필수). LIVE(feed/live) / PLAY_BY_PLAY |
| SIM_FAULT_START_SEC | - | FAULT 전용(필수). 경기 시작 몇 초 뒤부터 |
| SIM_FAULT_DURATION_SEC | - | FAULT 전용(필수). 몇 초 동안. 0 = 끝나지 않음 |
| SIM_FORCE_RESULT | RANDOM | HOME / VISIT / NONE / RANDOM. 아래 설명 참고 |
| SIM_UPSTREAM_BASE_URL | `https://statsapi.mlb.com/api` | 고정 데이터 중계 대상(3-2) |

**SIM_SCENARIO**

- CANCELED: 취소 시각부터 MLB 공식 상태 목록(`/api/v1/gameStatus`)의 Postponed 값(`Final / D / Postponed / DO / F`)으로 응답하고, 경기 내용은 취소 시점에서 멈춘다. 실제 취소 경기의 응답 전체를 녹화해 검증하지는 못했다.
- FAULT: 지정한 구간에 지정한 API의 응답을 망가뜨린다. TARGET / START / DURATION은 쉼표로 여러 구간을 지정할 수 있다(개수가 같아야 함).
  - HTTP_5XX: 503 / TIMEOUT: 연결을 잡고 응답하지 않음 / BROKEN_JSON: 200, 본문 절반만 전송
  - MISSING_SCORE: `runs` 제거 / MISSING_STATUS: `gameData.status` 제거 (LIVE 전용)
  - MISSING_PLAYS: `allPlays` 제거 (PLAY_BY_PLAY 전용)
- 다른 시나리오의 변수를 지정하면 시작을 거부한다.

**SIM_FORCE_RESULT**

- 점수는 조정하지 않는다. 경기 시작 전에 시뮬레이션한 결과가 지정한 결과와 다르면 **시드를 바꿔 경기 전체를 다시 시뮬레이션**한다.
- 시드는 `SIM_SEED → SIM_SEED+1 → SIM_SEED+2 …` 순서로 시도하고, **처음으로 지정한 결과가 나온 경기**를 쓴다.
  - 순서가 정해져 있으므로 같은 설정이면 같은 경기가 나온다.
- 최종 점수는 항상 마지막 타석 직후 점수와 같다. 그래서 타석 기록과 최종 점수가 어긋나지 않는다.
- 1만 개 시드 안에서 찾지 못하면 예외를 내고 서버 시작을 멈춘다.
- 실제로 쓰인 시드는 `SIM_SEED`와 다를 수 있다. 기본 설정(42)에서 선택되는 경기는 다음과 같다.

| 지정 | 선택 시드 | 결과 |
|---|---|---|
| RANDOM | 42 | 원정 승 3:0 (67타석, 약 9분) |
| HOME | 44 | 홈 승 3:0 (9회 초 종료) |
| VISIT | 42 | 원정 승 3:0 |
| NONE | 78 | 무승부 0:0 (13회 말 종료, 99타석, 약 13분) |

평균 경기 시간은 약 68타석 × 4구 × 2초 ≈ 9분이다. 시드 5개로 확인한 결과는 63~72타석, 8.4~9.6분이었다. 최대 13회까지 가면 약 13분이다.

### 6. 응답 생성 규칙

- **녹화본**: `statsapi-sim/src/main/resources/recorded/`
  - gamePk 823570, 2026-09-20 PHI(143) @ NYM(121), 최종 7:2
  - **`fields` 파라미터 없이** 녹화한 전체 응답이다. 투구 데이터와 구종이 포함되어 있다.
  - `schedule.json`만 같은 날짜의 전체 일정(15경기)이다.
- 응답 틀은 녹화본을 그대로 쓰고, **변동 필드만 생성한 값으로 교체**한다. 나머지는 녹화본 값을 유지하며 타입과 구조는 바꾸지 않는다.
- 변동 필드 표: `statsapi-sim/docs/variable-fields.md`
  - **1등급(앱이 읽는 필드)**: 반드시 교체한다.
  - **2등급(1등급과 묶여 있어 어긋나면 응답이 모순되는 필드)**: 예를 들어 `scoringPlays`, `playsByInning`, linescore의 `innings[]`, boxscore의 `players` 맵이 있다.
  - **1등급과 2등급을 모두 교체**하고, 나머지는 녹화본 값을 유지한다.
  - **잔존 값 검사 테스트**를 둔다. 교체 대상 필드에 녹화 경기의 값(gamePk 823570, 녹화본 선수 ID, 7:2 점수 등)이 남아 있지 않은지 확인한다.
- 팀: **PHI 143(원정), NYM 121(홈)로 확정**한다. 둘 다 `TeamMaster`에 있다.
- 선수: 팀마다 타자 9명과 투수 1명이다. 수비 8개 포지션은 타자 중에서 배정한다(지명타자 구성).
  - 선수 ID는 **홈/원정 별도 enum**으로 고정하고, 두 팀의 ID가 겹치지 않게 한다.
  - ID는 `PlayerMaster`에 있는 값이어야 한다.
  - 선수 이름은 숫자(1, 2, 3…)로 한다.
  - 선정 방법: 녹화본 타순 중 `PlayerMaster`에 있는 선수로 채우고, 모자라면 시드 데이터의 같은 팀 선수로 보충한다.
- 투구 데이터: 구종은 녹화본의 FF(`{"code":"FF","description":"Four-Seam Fastball"}`)로 고정하고, 구속 등은 고정값을 쓴다.
- 경기 날짜 관련 필드는 서버 시작 시점을 기준으로 한다.
- 일정 조회
  - 앱은 기동할 때 **오늘 기준 −1일부터 +5일까지 7일치**를 날짜별로 조회한다.
  - `date`가 **경기 시작 시각의 UTC 날짜**와 같으면 가상 경기 1개를 돌려주고, 다르면 빈 `dates`를 돌려준다.
- 가상 경기 gamePk는 **990001**로 고정한다.
- 타석 결과 문자열 (녹화본 값)

| 결과 | result.event / eventType | 마지막 공 call.code |
|---|---|---|
| 아웃 | Groundout / field_out (1루 아웃) | X (In play, out(s)) |
| 단타 | Single / single | D (In play, no out), 득점 시 E (In play, run(s)) |
| 홈런 | Home Run / home_run | E (In play, run(s)) |

  - 앞선 투구: 볼 `B`(Ball), 스트라이크 `C`(Called Strike). 구종 FF, `pitchData`는 녹화본 첫 FF 투구 값.
  - `playEvents`에는 투구만 넣는다(녹화본의 action, pickoff 이벤트 제외).
- 선수 이름 숫자: 원정 타자 1~9, 원정 투수 10, 홈 타자 11~19, 홈 투수 20. 선수 enum은 `roster/AwayPlayer`, `roster/HomePlayer`.
- 시작 전 playByPlay는 `allPlays: []`이고 `currentPlay` 키가 없다. 진행 중 타석은 `isComplete=false`이고 `result`에 event/eventType/description 키가 없다.
- `fields=` 파라미터는 무시하고 녹화본과 같은 구조로 응답한다.
- 알 수 없는 `gamePk` 요청에는 404를 응답한다.

### 7. 마스터 데이터

- `TeamMaster`(30건)와 `PlayerMaster`(1160건)는 **메인 DB에서 복사**해 sim DB에 넣는다.
- sim에서는 Flyway를 끈다(`application-sim.yml`). DB를 시작할 때마다 새로 만들고, 스키마 다음에 시드까지 넣어야 하기 때문이다. main은 앱이 시작할 때 Flyway가 같은 파일을 적용한다.
- 대신 **MySQL 초기화 스크립트(`/docker-entrypoint-initdb.d`)**로 넣는다. 파일명 순서대로 실행된다.

| 순서 | 파일 | 내용 |
|---|---|---|
| 01 | `db/migration/V1__baseline_schema.sql` | 스키마 |
| 02 | `db/migration/V2__bet_system_constraints.sql` | 베팅 정합성 제약과 `bet_settlement` |
| 02 | `db/migration/V3__result_description_text.sql` | 타석 설명 컬럼을 TEXT로 변경 |
| 02 | `db/migration/V4__play_event_description_text.sql` | 이벤트 설명 컬럼을 TEXT로 변경 |
| 02 | `db/migration/V5__matches_game_pk_start_unique.sql` | 경기 UNIQUE를 (game_pk, 시작 시각)으로 변경 |
| 02 | `db/migration/V6__mission_system.sql` | 미션 테이블과 초기 미션, `coin_reason`으로 이름 변경 |
| 03 | `statsapi-sim/seed/03_master_seed.sql` | 마스터 데이터 |

- 시드를 다시 만들려면 `./statsapi-sim/seed/export-master-seed.sh`를 실행한다. main 프로필의 mysql이 떠 있어야 한다.
- `db/migration`에 V7 이상이 추가되면 compose에도 같은 순서로 마운트를 추가해야 한다.
- 앱이 기동할 때 팀/선수 동기화는 3-2 중계를 거쳐 실제 데이터로 갱신된다.

### 8. 검증 기준

- 가상 서버 응답이 앱의 응답 클래스로 파싱되는지 확인하는 **계약 테스트**
- NORMAL 시나리오: 폴링 → 정산 → 불변식 위반 0건
- `SIM_FORCE_RESULT`별 정산 결과: HOME, VISIT, 무승부(환불)
- 같은 시드로 두 번 실행했을 때 같은 결과(재현성)
- 테스트 원칙
  - 기대값은 설계 규칙으로 직접 계산해서 넣는다. 구현 코드를 호출해서 만들지 않는다.
  - 테스트가 실패하면 기대값을 구현에 맞추지 않고, 실패 원인부터 보고한다.

### 9. 진행 단계

| 단계 | 내용 | 상태                     |
|---|---|------------------------|
| 1 | 응답 JSON 녹화 | ✅ 완료 (fields 없이 다시 녹화) |
| 2 | 가상 서버 프로젝트 생성, Docker화, sim compose 구성, 마스터 시드, 고정 데이터 중계 | ✅ 완료                   |
| 3 | 경기 시뮬레이션 로직과 단위 테스트(순수 Java), SIM_FORCE_RESULT 재시뮬레이션 | ✅ 완료 (테스트 44개 통과)      |
| 4-1 | 메인 앱 수비 DTO 결함 수정(`defense` 래퍼)과 회귀 테스트, 응답 DTO 구조 점검 | ✅ 완료                   |
| 4 | 엔드포인트 5개와 응답 생성, 잔존 값 검사, 대표 응답 출력(`./gradlew exportSamples` → `samples/`), 메인 앱 계약 테스트(`SimContractTest`), SIM_* 환경변수 연결과 잘못된 값 시 시작 거부 | ✅ 완료                   |
| 5 | sim 스택 연결, 정상 종료 시나리오 E2E (`docs/E2E.md`, `e2e/run_e2e.py`, 결과 `e2e/results/`) | ✅ 완료 (7회 실행 전부 통과) |
| 6 | 시나리오 확장(취소, 오류) (`e2e/run_scenarios.py`, 결과는 `docs/E2E.md`) | ✅ 완료 (11개 시나리오 통과) |

### 10. 알려진 한계

- 무승부, 단타 위주 규칙 등 실제 경기를 단순화한 부분이 있다.
- `SIM_FORCE_RESULT=NONE`이면 13회까지 진행되어 경기 시간이 약 13분으로 길어진다.
- 결과를 강제하면 실제로 쓰인 시드가 `SIM_SEED`와 다를 수 있다. 재현할 때는 같은 `SIM_SEED`와 `SIM_FORCE_RESULT` 조합을 쓴다.
- 고정 데이터 중계는 실제 MLB API에 의존한다. 가상 서버가 인터넷에 연결되어 있어야 한다. **E2E 실행에도 인터넷 연결이 필요하다**(앱 기동 시 팀/선수 동기화가 중계를 거침).
- 진행 중 타석의 `about.endTime`(마지막 공개 투구 시각)과 `menOnBase`(현재 주자)는 실제 진행 중 응답으로 검증하지 못했다. 시즌 중 녹화해 확인한다.
- ~~메인 앱 결함: `DefenseLocationResponse`가 linescore의 `defense` 래퍼를 반영하지 않아 수비 필드가 모두 null~~ → 4-1에서 메인 앱을 수정했다. 가상 서버는 녹화본 구조(`defense` 래퍼)대로 응답한다.
- ~~메인 앱 결함: `allPlays`가 없는 종료 응답을 받으면 타석이 빠진 채 FINAL로 확정~~ → 메인 앱에 타석 완전성 검사를 추가해 해결했다(f6, f7로 확인).
- 시즌이 시작되면 실제 경기 1~2개로 최종 확인한다.

---

**결정 이력**
- 변동 필드: 1등급과 2등급 모두 교체, 잔존 값 검사 테스트
- 팀: PHI 143(원정) / NYM 121(홈). 선수: 녹화본 타순 중 `PlayerMaster`에 있는 선수, 부족하면 시드의 같은 팀 선수
- 일정: `date`가 경기 시작 시각의 UTC 날짜와 같을 때만 가상 경기 1개
- 수비 래퍼 결함: 메인 앱 수정(4-1)
- 고정 데이터 중계: 앱이 쓰는 세 경로만, 나머지는 404
