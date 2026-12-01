# sim 스택 E2E 절차서 (NORMAL 시나리오)

## 전제
- **E2E 실행에는 인터넷 연결이 필요하다.** 앱 기동 시 팀/선수 동기화(`/v1/teams`, `/v1/teams/{id}/roster`)가 가상 서버의 실제 MLB API 중계(설계 3-2)를 거치기 때문이다.
- Docker, Python 3 (표준 라이브러리만 사용).
- 프로젝트 루트의 `.env`가 있어야 한다(app-sim이 `env_file`로 읽음). 단, sim의 `JWT_SECRET`은 compose의 sim 전용 값이 우선한다.

## 준비물 (sim 전용, 운영 영향 없음)
| 항목 | 위치 | 설명 |
|---|---|---|
| 테스트 회원 9명 + 시작 잔액 | `statsapi-sim/seed/04_sim_members.sql` | mysql-sim 초기화에서만 실행. 시작 잔액과 같은 `CHARGE` 기록을 함께 넣어 잔액 불변식을 유지 |
| JWT 서명 키 | `docker-compose.yml` app-sim `JWT_SECRET` | sim 전용 52자 문자열(HS256에 충분). sim 토큰은 운영 서버에서 검증 실패 |
| 토큰 발급(단독) | `e2e/sim_token.py` | `python3 -I statsapi-sim/e2e/sim_token.py 3` -> 회원 3 토큰. `--all`(1~9), `--hours`, `--curl`. 키는 compose app-sim `JWT_SECRET`에서 읽음 |
| 토큰 발급 | `e2e/run_e2e.py` `jwt_for()` | sim 전용 키로 HS256 토큰(`sub` = 회원 id)을 직접 생성. 앱에 발급 API를 추가하지 않음 |

## 수동 기동 / sim DB 조회
```bash
docker compose --profile sim down && docker compose --profile sim up -d --build   # 매번 빈 DB + 시드로 시작
```
- sim DB는 컨테이너 안에 있다. DB 도구 접속: `localhost:3307` / `simmlbbroadcast` / `sim` / `sim`
- 호스트의 `localhost:3306`은 로컬 MySQL(Homebrew)이며 sim 스택과 무관하다. 그곳의 `simmlbbroadcast`는 이전 구성에서 남은 DB다.
- mysql-sim/redis-sim 데이터는 tmpfs(메모리)라 **재시작해도 비워진다**. `docker compose restart`나 Docker Desktop 재시작은 순서 없이 동시에 재시작하므로 app-sim이 DB 초기화 전에 떠서 한 번 실패할 수 있다. app-sim은 `restart: on-failure:5`로 자동 재시도해 새 DB에 새 경기를 등록한다.

## 실행
```bash
# 시나리오 1회 (스택 재생성 -> 베팅 -> LIVE -> FINAL -> 정산 -> 검증). 결과: statsapi-sim/e2e/results/{name}.json
python3 -I statsapi-sim/e2e/run_e2e.py --name <이름> --force RANDOM|HOME|VISIT|NONE \
    [--seed 42] [--pitch-interval 2] [--start-delay 5] [--status-check 5m] [--no-build]

# 재현성 비교 (점수, 타석 수, 지급액, 잔액만. 시각과 자동 생성 ID 제외)
python3 -I statsapi-sim/e2e/compare_runs.py statsapi-sim/e2e/results/a.json statsapi-sim/e2e/results/b.json
```

## 모니터링 (프로젝트 루트에서, 별도 터미널)
```bash
./statsapi-sim/e2e/watch.sh           # 대시보드 5초 갱신: 진행 중 실행, 가상 경기(이닝/아웃/점수), 앱 DB(상태/저장 타석/베팅/정산), 최근 로그, 완료 결과
./statsapi-sim/e2e/watch.sh log       # 진행 중 E2E 로그 실시간 (PASS/FAIL)
./statsapi-sim/e2e/watch.sh app       # app-sim 로그 실시간 (전송/저장/정산/오류만)
./statsapi-sim/e2e/watch.sh sim       # statsapi-sim 로그 실시간
./statsapi-sim/e2e/watch.sh summary   # 완료된 실행 결과 요약 (results/*.json)
```
- 실행 중에는 Mac이 잠자기에 들어가지 않게 한다(덮개 열기/전원 연결). 잠자기 중에는 Docker VM이 멈춰 폴링 간격과 웹소켓 측정이 오염된다(06 실행에서 확인).

## 설정
| 설정 | 기본 | 빠른 설정 (개발 중 반복) | 비고 |
|---|---|---|---|
| `SIM_START_DELAY_MIN` | 5 | 3 | 앱 기동(일정 등록) ~ 시작 사이 베팅 창 확보. 1은 앱 기동 시간 때문에 창이 거의 없음 |
| `SIM_PITCH_INTERVAL_SEC` | 2 | 1 | 타석 8초 -> 4초. 경기 약 9분 -> 4.5분. 경기 내용(점수/타석)은 바뀌지 않음 |
| `SIM_APP_STATUS_CHECK_INTERVAL` (앱 `game-status-check-interval`) | 5m | 1m | 경기 종료 후 FINAL 확정까지의 지연. **개발 중 반복에서만 1m. 최종 검증은 5m** |

## 앱 폴링 동작 (검증 시 고려)
- 시작 감지: 예정 시각부터 60초마다 상태 조회 -> LIVE 전환은 최대 약 60초 지연. 이 구간에는 SCHEDULED지만 베팅은 시각 기준으로 마감(BET_CLOSED).
- LIVE 중: 10초마다 playByPlay 조회. 타석(4구 x 투구 간격)이 10초보다 짧으면 웹소켓 전송에서는 중간 타석이 건너뛰어진다. DB 저장은 allPlays 기준으로 미저장 완료 타석을 모두 저장한다.
- FINAL 확정: 현재 타석 데이터가 `game-status-check-interval` 동안 바뀌지 않으면 상태를 재확인 -> 종료 후 약 그 시간만큼 지연.

## 베팅 시나리오
| 회원 | 시작 잔액 | 요청 | 기대 |
|---|---|---|---|
| (토큰 없음) | - | HOME 1,000 | 401 |
| sim-1 | 10,000 | HOME 3,000 | 성공 |
| sim-2 | 10,000 | VISIT 5,000 | 성공 |
| sim-3 | 5,000 | HOME 1,000 | 성공 |
| sim-4 | 3,000 | VISIT 2,500 | 성공 |
| sim-5 | 500 | HOME 1,000 | 400 LACK_COIN |
| sim-6 | 20,000 | HOME 10,000 -> HOME 200 | 성공 -> 409 BET_ALREADY_PLACED |
| sim-7 | 1,000 | VISIT 100 | 성공 |
| sim-8 | 10,000 | HOME 50 / HOME 10,001 | 400 BET_INVALID_AMOUNT x2 |
| sim-9 | 10,000 | 시작 시각 직후, LIVE 감지 전 HOME 1,000 | 409 BET_CLOSED |

## 기대값 계산 (스크립트가 정수 연산으로 직접 계산)
- 배율(x10000 정수, 4자리 버림) = `(20500 * t - 10000 * w) // t`, 지급액 = `금액 * 배율 // 10000`
- 성공 베팅 t = 21,600, HOME 합 14,000, VISIT 합 7,600 -> HOME 승 1.4018 / VISIT 승 1.6981 / 무승부 전액 환불
- 회원별 최종 잔액 = 시작 잔액 - 베팅액 + 지급액(또는 환불액)
- 경기 결과는 설계 5장 시드 표(시드 42: RANDOM/VISIT -> 원정 승 0:3 67타석, HOME -> 홈 승 3:0, NONE -> 0:0 99타석)와 독립 비교

## 검증 항목 (run_e2e.py)
1. 일정 등록(SCHEDULED, 팀 121/143), 시작 시각 이후 LIVE 전환(지연 시간 기록)
2. 저장 타석 수/투구 수 = 가상 서버 타임라인, 타석 index 누락·중복 없음
3. FINAL 점수, bet_settlement(배율 정수 비교), Bet 상태, coin_transaction, 회원별 최종 잔액
4. 불변식: 잔액 = coin_transaction 합계 / 종료 경기 PENDING 0 / Bet마다 BET_PLACED 1건 / WON이면 BET_REWARD 1건
5. `--force HOME|VISIT|NONE` 결과와 지급/환불
6. `compare_runs.py`로 같은 설정 2회 비교

실패 항목은 결과 파일의 `causeIfFail`(앱 / 가상 서버 / 설계)로 분류한다. 실패해도 기대값은 바꾸지 않는다.
