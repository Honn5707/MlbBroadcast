# 엔드포인트별 변동 필드 표 (초안)

기준 녹화본: `src/main/resources/recorded/` — gamePk 823570, 2026-09-20 PHI(143) @ NYM(121), Final 7:2 (fields 파라미터 없이 녹화).
`schedule.json`만 같은 날짜의 전체 일정(15경기).

- **1등급**: 앱이 실제로 읽는 필드 — 반드시 생성값으로 교체
- **2등급**: 1등급과 구조적으로 묶여 있어 어긋나면 응답이 모순되는 필드 — 교체 (확정)
- 그 외: 녹화본 값을 그대로 유지 (타입·구조 변경 없음)

| 경로 | 녹화본 | 1등급 (앱이 읽음) | 2등급 (정합성) |
|---|---|---|---|
| `/v1/schedule` | schedule.json | `dates[0].games[]`(가상 경기 1개), `gamePk`, `gameDate`, `season`, `teams.{home,away}.team.id` | `dates[0].date`, `officialDate`, `status.*`, `teams.*.team.name/link`, `score`, `isWinner`, `isTie`, `link`, `calendarEventID`, `total*` 카운트 |
| `/v1/game/{pk}/playByPlay` | playByPlay.json | `currentPlay`: `atBatIndex`, `count`, `matchup`, `pitchIndex`, `runnerIndex`, `runners`, `playEvents`<br>`allPlays[]`: `atBatIndex`, `about.{inning,isTopInning,isComplete}`, `matchup.{batter,pitcher}.id`, `result.description`, `playEvents[].{type,pitchNumber,details.{event,description,type},pitchData.{startSpeed,endSpeed}}` | `result.{event,eventType,isOut,awayScore,homeScore}`, `about.{halfInning,isScoringPlay,startTime,endTime}`, `matchup.{postOnFirst,postOnSecond,postOnThird,batSide,pitchHand}`, `matchup.splits.{menOnBase,batter,pitcher}`, `scoringPlays`, `playsByInning` |
| `/v1/game/{pk}/boxscore` | boxscore.json | `teams.{home,away}.battingOrder` | `teams.*.team`, `batters`, `pitchers`, `bench`, `bullpen`, `players` 맵(키 `ID{id}`) |
| `/v1/game/{pk}/linescore` | linescore.json | `defense.{catcher,first,second,third,shortstop,left,center,right}.id` | `defense.{pitcher,batter,onDeck,inHole,team}`, `offense`, `currentInning*`, `inningState/Half`, `isTopInning`, `innings[]`, `teams.*.runs`, `balls/strikes/outs` |
| `/v1.1/game/{pk}/feed/live` | live.json | `gameData.status.{abstractGameState,detailedState}`, `liveData.linescore.teams.{home,away}.runs` | `gamePk`, `gameData.{game.pk,datetime,teams}`, `liveData.{plays,linescore,boxscore}` (위 3개 엔드포인트와 동일 상태에서 생성) |

## 녹화본 관찰 사항
- `matchup`의 상황/선수 필드 규칙 (녹화본 79타석 전부 일치로 검증)
  - `splits.menOnBase`: **타석 종료 후 주자**(`postOn*`) 기준. 없음 `Empty` / 1루만 `Men_On` / 2루·3루 주자 `RISP` / 만루 `Loaded` (진행 중 타석은 현재 주자)
  - `batSide`: 타자의 타석 방향, 스위치 타자(`S`)는 투수 반대편 / `pitchHand`: 투수의 투구 손 (선수 정보는 `gameData.players`)
  - `splits.batter` = `vs_` + 투구 손 + `HP`, `splits.pitcher` = `vs_` + 타석 방향 + `HB`
- `live.liveData.plays` == `playByPlay` (allPlays, currentPlay 모두 동일)
- `live.liveData.linescore`는 단독 linescore에서 `offense.second`, `teams.*.isWinner`만 빠짐
- `live.liveData.boxscore`는 단독 boxscore에서 `players.*.person.boxscoreName`만 빠짐
- linescore의 수비는 `defense` 객체 아래에 있음 → 앱 `DefenseLocationResponse`를 4-1에서 `defense` 래퍼 구조로 수정함
- `playsByInning.hits`는 안타만이 아니라 완료된 모든 타구(안타 `H`, 아웃 `O`)를 담는다. 좌표는 결과별 녹화본 첫 타구 값을 재사용
- 직구 구종 틀: `details.type = {"code":"FF","description":"Four-Seam Fastball"}` (녹화본 80구)
