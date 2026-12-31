# 미션 시스템 설계

## 1. 개요와 원칙

회원은 베팅 지급을 제외하면 **미션 보상으로만** 코인을 얻는다. 회원이 미션 수령 API를 호출할 때만 지급한다.

- 회원가입·로그인 시 자동 지급은 하지 않는다.
- 모든 지급은 `CoinTransaction`에 기록한다.
- 지급액은 서버가 `Mission`에서 읽는다. 클라이언트가 보낸 금액은 받지 않는다.
- 회원 식별은 JWT로 한다. 요청 본문의 회원 ID는 받지 않는다.

## 2. 미션 목록과 타입

처음에는 두 가지만 만들고 추후 확장한다.

| code | 미션 명 | 타입 | 코인 | 수령 조건 |
| --- | --- | --- | --- | --- |
| `SIGN_UP` | 회원가입 | `ACHIEVEMENT` | 1,000 | 가입한 회원, 회원당 1번 |
| `ATTENDANCE` | 출석체크 | `DAILY` | 200 | 로그인 상태로 호출, KST 하루 1번 |

`period_key`는 같은 기간의 중복 수령을 막는 값이다.

| 타입 | 의미 | period_key 예 | 초기 구현 |
| --- | --- | --- | --- |
| `DAILY` | 일일 | `2026-12-31` | 사용 |
| `ACHIEVEMENT` | 도전과제 | `ONCE` | 사용 |
| `WEEKLY` | 주간 (ISO 주차) | `2026-W53` | 확장용 |
| `MONTHLY` | 월간 | `2026-12` | 확장용 |

- 날짜 경계는 **KST 00:00**이다. `period_key`는 주입한 `Clock`의 현재 시각을 `Asia/Seoul`로 바꿔 만든다.
- `period_key`가 바뀌면 다시 받을 수 있으므로 초기화 배치는 없다.
- 주간은 ISO 주 기준 연도를 쓴다. 2027-01-01은 `2026-W53`이다.
- 이미 가입한 회원도 `SIGN_UP`을 한 번 받을 수 있다.

## 3. 데이터 모델

마이그레이션 `V6__mission_system.sql`이 테이블과 초기 미션 두 개를 만든다.

**Mission** (미션 정의)

| 컬럼 | 설명 |
| --- | --- |
| `id` | PK |
| `code` | 프로그램이 미션을 구분하는 값, UNIQUE |
| `name` | 화면에 보이는 미션 명 |
| `type` | `DAILY`, `WEEKLY`, `MONTHLY`, `ACHIEVEMENT` |
| `condition_desc` | 미션 조건 설명. 판정 로직은 `code`별로 코드에 둔다 |
| `reward_coin` | 클리어 코인 |
| `is_active` | 수령 가능 여부 |
| `created_at` | 미션 생성일 |

**MissionLog** (수령 기록)

| 컬럼 | 설명 |
| --- | --- |
| `id` | PK |
| `mission_id` | 미션 ID |
| `member_id` | 클리어한 회원 ID |
| `period_key` | 수령 기간 |
| `cleared_at` | 클리어 시각 (UTC) |

제약: `UNIQUE(member_id, mission_id, period_key)`

**CoinTransaction 변경**

- `mission_log_id`(NULL 허용)를 추가하고 `UNIQUE(mission_log_id)`를 건다.
- 미션 지급은 `bet_id`가 NULL이라 기존 `(bet_id, 사유)` UNIQUE로는 중복을 막지 못한다.

## 4. API와 지급 처리

모든 미션은 같은 수령 API를 쓰고, 지급은 하나의 트랜잭션에서 끝낸다. 두 API 모두 인증이 필요하다.

| API | 역할 | 응답 |
| --- | --- | --- |
| `GET /api/missions` | 활성 미션 목록과 현재 기간의 수령 여부 | `[{ code, name, type, conditionDesc, rewardCoin, claimed }]` |
| `POST /api/missions/{code}/claim` | 미션 코인 수령 (요청 본문 없음) | `{ code, rewardCoin, coinRemain }` |

**수령 처리 순서**

1. 회원 행을 비관적 락으로 조회한다(베팅과 같은 `findByIdForUpdate`).
2. `code`로 미션을 조회하고 활성 여부를 확인한다.
3. 타입에 맞는 `period_key`를 만든다.
4. `MissionLog`를 저장하고 바로 flush해 중복을 잔액 변경 전에 걸러낸다.
5. `CoinTransaction`에 `MISSION_REWARD`, `+reward_coin`, `mission_log_id`를 기록한다.
6. `coin_remain`을 늘리고 커밋한다.

| 상황 | 응답 |
| --- | --- |
| 토큰 없음 | 401 `AUTHENTICATION_REQUIRED` |
| 없는 미션 또는 비활성 미션 | 404 `MISSION_NOT_FOUND` |
| 같은 기간에 이미 수령 | 409 `MISSION_ALREADY_CLAIMED` |
| 회원 락 대기 3초 초과 | 503 `STORAGE_UNAVAILABLE` (공통 처리. 지급되지 않았으므로 다시 요청하면 된다) |

## 5. 명칭 변경 (코인으로 통일)

| 이전 | 현재 |
| --- | --- |
| `PointReason` | `CoinReason` |
| `CoinTransaction.pointReason` | `coinReason` |
| 컬럼 `coin_transaction.point_reason` | `coin_reason` |
| `SIGNUP_BONUS` (코드에서 쓰지 않았음) | `MISSION_REWARD`로 대체 |

기존 main DB에는 예전 `ddl-auto: update`가 만든 "사유 5개만 허용" CHECK가 있어, V6이 이름을 바꾸기 전에 제거한다.

## 6. 미션 추가 방법

1. 새 마이그레이션 파일에서 `mission`에 행을 추가한다. 한글은 `_utf8mb4'...'`로 적는다(sim 초기화 스크립트에서 깨지지 않도록).
2. "로그인한 회원"보다 까다로운 조건이 있으면 `MissionService.claim`에 `code`별 판정을 추가한다. **판정 없이 행만 추가하면 로그인한 회원 누구나 받을 수 있다.**

## 7. 검증 기준

어떤 경우에도 한 기간에 한 번만 지급하고, 잔액은 거래 합계와 같아야 한다.

- [x] 같은 회원이 출석을 동시에 16번 요청하면 1번만 성공한다. (자동 테스트, sim 실제 앱)
- [x] 회원가입 미션은 다시 요청하면 409다. (자동 테스트, sim 실제 앱)
- [x] KST 23:59와 다음 날 00:00의 출석이 각각 성공한다.
- [x] 거래 기록 저장이 실패하면 `MissionLog`와 잔액도 롤백된다.
- [x] 지급 후 `coin_remain` = `CoinTransaction` 합계다.
- [x] 이름 변경 후 기존 베팅 테스트와 E2E가 통과한다. (2026-12-31, 취소·오류 12개와 정상 경기 1회)

테스트: `MissionDatabaseIntegrationTest`(실제 MySQL), `MissionApiTest`, `MissionTypeTest`, `ExistingDatabaseMigrationTest`
