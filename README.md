# MLB 승부예측 사이트 (가명)

## 소개

MLB API를 활용해 경기 진행 상황을 실시간 중계하고, 사용자는 원하는 팀에 베팅한다. 베팅한 팀이 승리하면 서비스 내 코인을 보상으로 획득한다.

MVP 단계에서는 모놀리식으로 개발하며, 트래픽 테스트를 거쳐 멀티 아키텍처 시스템으로 강화할 예정이다.

## 설계 문서

시스템별 상세 설계(상태 전이, 시퀀스 다이어그램, 정책, ADR)는 아래 문서에서 관리한다.

| 문서                                                                                      | 설명 |
|-----------------------------------------------------------------------------------------|---|
| [인증/인가 (AuthSystem)](src/main/java/docs/design/AuthSystem/AuthSystem.md)                | JWT 인증/인가 정책, 에러 응답, ADR, 검증 결과 |
| [매치 시스템 (MatchSystemDesign)](src/main/java/docs/design/MatchSystem/MatchSystemDesign.md) | MLB API 동기화, 경기 상태 전이, 폴링·저장 정책, 실시간 중계 API |
| [베팅 시스템 (BetSystemDesign)](src/main/java/docs/design/Bet/BetSystemDesign.md)            | 베팅 상태, 베팅 생성·정산 시퀀스, 보정 스캔 |
| [미션 시스템 (MissionSystemDesign)](src/main/java/docs/design/Mission/MissionSystemDesign.md) | 미션 종류, 코인 수령 처리, 중복 지급 방지 |
| [가상 MLB API (statsapi-sim)](statsapi-sim/docs/DESIGN.md)                                | 비시즌 검증용 가상 API 설계, 경기 모델, 설정 변수 |
| [E2E 절차서](statsapi-sim/docs/E2E.md)                                                    | 정상·취소·오류 시나리오 실행 방법과 결과 |

## 구현 현황

| 기능 | 상태 |
|---|---|
| MLB API 동기화(팀, 선수, 일정), 경기 폴링, 타석·투구 저장 | ✅ |
| 실시간 중계 (WebSocket/STOMP) | ✅ |
| 베팅 생성, 정산, 환불, 보정 스캔 | ✅ |
| 회원가입·로그인 (Google), JWT 인증 | ✅ (Kakao, Naver는 미구현) |
| 비시즌 검증용 가상 MLB API (`statsapi-sim`) | ✅ |
| 최애 선수 | 🔶 테이블만 있음, API 없음 |
| 미션 (회원가입 1,000코인, 출석체크 200코인) | ✅ |
| 구글 로그인 `state`·PKCE 검증 | ✅ ([설계](src/main/java/docs/design/AuthSystem/AuthSystem.md)) |
| 경기별 채팅, POG, 뱃지, 코인 상점 | ⬜ 계획 |

## 주요 기능

### 실시간 경기 중계
- 경기 상태(예정/진행중/지연/종료/취소), 현재 타석과 투구 이벤트를 10초 주기로 조회해 WebSocket(STOMP)으로 전송
- 타석은 끝난 뒤 DB에 저장. 폴링 사이에 지나간 타석은 전송되지 않을 수 있지만 DB에는 모두 저장된다
- 종료를 확정하기 전에 타석이 빠짐없이 저장되었는지 검사한다. 불완전하면 확정을 미루고, 30분 동안 진전이 없으면 공식 점수로 확정한다

### 베팅
- 경기 단위 "승리 팀 맞히기". **경기 시작 전까지만** 가능하고, 한 경기에 한 번만 베팅할 수 있다
- 금액: 100 ~ 10,000 코인. 베팅하는 시점에 코인을 차감한다

### 정산
- 경기 종료(FINAL)를 확정하면 자동으로 정산한다
- 적중: `베팅액 × 배율` 지급. 배율 = `2.05 − (승리 팀 베팅 합 / 전체 베팅 합)`, 1.05 ~ 2.05
- 경기 취소(진행 중 취소 포함)나 무승부: 전액 환불. 지연·중단된 경기는 24시간 안에 재개되지 않으면, 예정된 경기는 시작 시각 후 24시간 안에 시작하지 않으면 취소로 처리
- 연기된 경기: 바로 환불하고, 새 날짜의 경기를 새로 등록해 다시 베팅할 수 있다
- 정산이 누락되면 1분 주기의 보정 스캔이 다시 처리한다

### 미션
- 신규 회원은 0코인으로 시작하고, 미션 보상을 직접 받아 베팅한다
- 회원가입 1,000코인(회원당 1번), 출석체크 200코인(매일 0시 KST 초기화)

### 계획 중인 기능
- 최애 선수 지정(최대 3명)과 인기 선수 표시, 경기별 채팅
- POG(Player Of Game) 선정과 추가 보상, 코인으로 칭호·아이콘 구매

## 실행 방법

필요한 것: Docker, Java 21 (E2E 스크립트는 Python 3)

```bash
cp .env.example .env        # 값 채우기 (DB, JWT_SECRET, Google OAuth)

# 실제 MLB API 사용 (http://localhost:8080)
docker compose --profile main up -d --build

# 가상 MLB API 사용 (앱 http://localhost:8090, 가상 API http://localhost:9000/statsapi-sim)
docker compose --profile sim down && docker compose --profile sim up -d --build
```

- sim은 시작할 때마다 빈 DB와 시드 데이터로 시작하고, 5분 뒤 시작하는 가상 경기 1개를 만든다
- sim용 토큰 발급: `python3 -I statsapi-sim/e2e/sim_token.py 1`
- sim용 코인 지급: `python3 -I statsapi-sim/e2e/grant_coin.py --id 10 5000` (인자 없이 실행하면 회원 목록과 잔액)
- 직접 가입한 회원으로 sim에서 베팅하려면 `SIM_APP_PORT=8080`으로 띄운다. 구글 복귀 주소가 8080으로 등록되어 있기 때문이다 (main과 동시에 실행 불가)

### DB 스키마 변경

스키마는 Flyway가 관리한다. main 앱은 시작할 때 `src/main/resources/db/migration/`에서 아직 적용하지 않은 파일을 버전 순서대로 실행하므로, SQL을 직접 실행할 필요가 없다. 적용 기록은 DB의 `flyway_schema_history` 테이블에 남는다.

- Flyway 도입 전에 만들어진 main DB는 V2까지 적용된 것으로 보고 V3부터 실행한다. 빈 DB는 V1부터 실행한다
- 엔티티와 DB 구조가 다르면 앱이 시작하지 않는다 (`ddl-auto: validate`). 엔티티를 바꾸면 새 파일(V7, V8, …)을 함께 추가한다
- **이미 적용된 파일은 수정하지 않는다** (주석 포함). 내용이 바뀌면 앱이 시작하지 않는다
- sim은 Flyway를 쓰지 않고 MySQL 초기화 스크립트로 같은 파일을 실행한다. 새 파일을 추가하면 `docker-compose.yml`의 `mysql-sim`에도 추가한다
- MySQL은 실패한 스키마 변경을 되돌리지 못하므로, 데이터가 있는 DB는 배포 전에 백업한다

```bash
# main의 mysql이 떠 있을 때, 프로젝트 루트에서
docker compose --profile main exec -T mysql sh -c 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction "$MYSQL_DATABASE"' > ../mlbbroadcast-backup.sql
```

`src/main/resources/db/manual/`의 SQL 2개는 Flyway 도입 전에 직접 실행하던 기록이다. 다시 실행하지 않는다.

## 테스트

```bash
./gradlew test                                                    # 메인 앱 (Docker 필요: Testcontainers MySQL)
(cd statsapi-sim && ./gradlew test)                               # 가상 MLB API
python3 -I statsapi-sim/e2e/run_scenarios.py --all --parallel 3   # 취소·오류 E2E (약 1시간, 이미지 빌드 후)
```

- E2E로 정상 경기, 결과별 정산(홈 승/원정 승/무승부), 취소, API 오류를 검증했다. 결과는 [E2E 절차서](statsapi-sim/docs/E2E.md#실행-결과) 참고
- 알려진 실패 1건: `MlbBroadcastApplicationTests`. 테스트(`org.example`)와 앱(`com.mlbbroadcast`)의 패키지가 달라 설정 클래스를 찾지 못한다

## ERD

```mermaid
erDiagram
    TEAM_MASTER ||--o{ PLAYER_MASTER : has
    TEAM_MASTER ||--o{ MATCHES : plays
    TEAM_MASTER ||--o{ TEAM_RECORD : has
    MATCHES ||--o{ TEAM_RECORD : generates
    MATCHES ||--o{ LINE_UP : has
    MATCHES ||--o{ MATCH_PLAY_LOG : has
    MATCH_PLAY_LOG ||--o{ PLAY_EVENT : has
    PLAYER_MASTER ||--o{ LINE_UP : in
    PLAYER_MASTER ||--o{ MATCH_PLAY_LOG : "batter/pitcher"
    PLAYER_MASTER ||--o{ PLAYER_HITTER_RECORD : has
    PLAYER_MASTER ||--o{ PLAYER_PITCHER_RECORD : has
    PLAYER_MASTER ||--o{ FAVORITE_PLAYER : is_favorited
    MEMBERS ||--o{ FAVORITE_PLAYER : has
    MEMBERS ||--o{ BET : places
    MATCHES ||--o{ BET : has
    MATCHES ||--o| BET_SETTLEMENT : settles
    MEMBERS ||--o{ COIN_TRANSACTION : has
    MEMBERS ||--o{ MISSION_LOG : claims
    MISSION ||--o{ MISSION_LOG : has
    MISSION_LOG |o--o| COIN_TRANSACTION : rewards
    BET |o--o{ COIN_TRANSACTION : settles_into

    TEAM_MASTER {
        long id PK
        string full_name
        string short_name
        enum division
        int external_id
        boolean is_active
    }

    PLAYER_MASTER {
        long id PK
        long team_id FK
        string position
        string name
        int jersey_number
        int external_id
    }

    MATCHES {
        long id PK
        long home_team_id FK
        long visit_team_id FK
        int home_team_score
        int visit_team_score
        enum win_side
        enum match_status
        localdatetime scheduled_started_time
        localdatetime real_started_time
        localdatetime ended_time
        string season_year
        int game_pk
        localdatetime delayed_since
        enum polling_phase
    }

    TEAM_RECORD {
        long id PK
        long team_id FK
        long match_id FK
        double team_avg
        double team_obp
        double team_slg
        double team_ops
        double team_era
        double team_whip
    }

    LINE_UP {
        long id PK
        long match_id FK
        long player_id FK "nullable"
        long team_id FK
        int batting_order
        int external_id
    }

    MATCH_PLAY_LOG {
        long id PK
        long match_id FK
        int at_bat_index
        long batter_id FK "nullable"
        long pitcher_id FK "nullable"
        int batter_external_id
        int pitcher_external_id
        string result_description
        int inning
        boolean is_top_inning
    }

    PLAY_EVENT {
        long id PK
        long match_play_log_id FK
        string event
        int pitch_index
        string description
        double start_speed
        double end_speed
        string pitch_type_description
    }

    PLAYER_HITTER_RECORD {
        long id PK
        long player_id FK "nullable"
        int player_external_id
        string season_year
        int team_external_id
        double player_avg
        double player_obp
        double player_slg
        double player_ops
        localdatetime updated_at
    }

    PLAYER_PITCHER_RECORD {
        long id PK
        long player_id FK "nullable"
        int player_external_id
        string season_year
        int team_external_id
        double player_era
        double player_whip
        localdatetime updated_at
    }

    MEMBERS {
        long id PK
        string provider_id
        enum provider_type
        string nickname
        localdatetime created_at
        int coin_remain
    }

    FAVORITE_PLAYER {
        long id PK
        long member_id FK
        long player_id FK
        localdatetime created_at
    }

    BET {
        long id PK
        long match_id FK
        long member_id FK
        int amount
        enum bet_side
        enum status
        int retry_count
        localdatetime created_at
        localdatetime settled_at
    }

    BET_SETTLEMENT {
        long id PK
        long match_id FK
        enum win_side
        decimal odds
        long win_amount
        long total_amount
        localdatetime created_at
    }

    COIN_TRANSACTION {
        long id PK
        long member_id FK
        enum coin_reason
        int amount
        localdatetime created_at
        long bet_id FK "nullable"
        long mission_log_id FK "nullable"
    }

    MISSION {
        long id PK
        string code
        string name
        enum type
        string condition_desc
        int reward_coin
        boolean is_active
        localdatetime created_at
    }

    MISSION_LOG {
        long id PK
        long mission_id FK
        long member_id FK
        string period_key
        localdatetime cleared_at
    }
```

### Enum

| Enum | 값 |
|---|---|
| Division | AL_EAST, AL_CENTRAL, AL_WEST, NL_EAST, NL_CENTRAL, NL_WEST |
| PlayerPosition | PITCHER, CATCHER, FIRST_BASE, SECOND_BASE, THIRD_BASE, SHORTSTOP, LEFT_FIELD, CENTER_FIELD, RIGHT_FIELD, DESIGNATED_HITTER |
| Provider | GOOGLE, KAKAO, NAVER |
| Side | NONE, VISIT, HOME |
| MatchStatus | SCHEDULED, LIVE, DELAYED, FINAL, CANCELED, MATCH_SUSPENDED_UNKNOWN |
| PollingPhase | WAITING_START, STATUS, LIVE_PLAY |
| BetStatus | PENDING, WON, LOST, CANCELED, NONE, ERROR, FAILED |
| CoinReason | CHARGE, BET_PLACED, BET_REWARD, BET_REFUND, MISSION_REWARD |
| MissionType | DAILY, WEEKLY, MONTHLY, ACHIEVEMENT |

> 경기 상태 전이는 [매치 시스템 설계 5장](src/main/java/docs/design/MatchSystem/MatchSystemDesign.md#5-경기-상태-전이), 베팅 상태는 [베팅 시스템 설계 3장](src/main/java/docs/design/Bet/BetSystemDesign.md#3-베팅-상태)을 참고.

## 디렉토리 구조

도메인 단위로 패키지를 나누고, 각 도메인 하위에 entity / repository / service / dto를 둔다.

```
src/main/java
├── com/mlbbroadcast
│   ├── MlbBroadcastApplication.java
│   ├── bet              # 베팅 생성, 정산(settlement)
│   ├── coin             # 코인 거래 내역
│   ├── mission          # 미션 목록, 코인 수령
│   ├── match            # 경기, 상태 전이, 폴링, 타석/투구 로그, 이벤트, 실시간 중계
│   ├── member           # 회원, 구글 로그인(OAuth 통신 포함), 가입
│   ├── player           # 선수 마스터, 시즌 기록, 최애 선수
│   ├── team             # 팀 마스터, 경기별 팀 기록
│   ├── external         # 외부 API 클라이언트 (MLB Stats API), 재시도
│   ├── security         # JWT 필터, 인증/인가 핸들러, STOMP 인증
│   ├── websocket        # 웹소켓 세션 관리
│   ├── configuration    # 설정, 예외/에러 코드, Redis·WebSocket·스케줄러 설정
│   ├── common           # 여러 도메인이 공유하는 타입 (Side, PlayerPosition)
│   └── util             # 토큰 발급, Redis 유틸
└── docs/design          # 시스템별 설계 문서
```

```
statsapi-sim             # 비시즌 검증용 가상 MLB API (별도 Gradle 프로젝트, 운영 이미지에 포함하지 않음)
├── src                  # 경기 시뮬레이터, 응답 생성, 취소·오류 시나리오
├── seed                 # sim DB 시드 (팀, 선수, 테스트 회원)
├── e2e                  # E2E 스크립트와 결과
└── docs                 # 설계, E2E 절차, 변동 필드 표
```

## ADR (전체 공통)

> 시스템별 결정 사항은 각 설계 문서의 ADR/결정 사항 항목을 참고.

- 외부 API는 폴링 방식으로 호출하며, 외부 API의 index(atBatIndex 등)에 맞춰 필요한 내용만 저장한다.
- 실시간성 데이터(현재 타석)는 캐시에 두고, 타석이 끝난 뒤 DB에 저장한다.
- `player_hitter_record`, `player_pitcher_record`에는 `season_year` 컬럼을 두는 의도적 비정규화를 적용한다. 정규화하면 빈도가 잦은 조회 쿼리에서 조인이 자주 발생해 비효율적이다.
- 디렉토리는 도메인 중심으로 설계하여 유연하게 확장할 수 있도록 한다.
- MatchService → BetService는 스프링 이벤트 리스너로 연결하여 추후 확장에 대비한다. 반면 CoinTransaction → MemberService는 같은 트랜잭션 안에서 일관되고 빠르게 처리되어야 하므로 직접 호출한다.
- 경기 데이터는 타석 단위(`MatchPlayLog`)에 더해 투구 단위(`PlayEvent`) 엔티티로 나누어 저장한다.
