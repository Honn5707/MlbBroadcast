#!/usr/bin/env bash
# E2E 모니터링 (프로젝트 루트에서 실행)
#   ./statsapi-sim/e2e/watch.sh          대시보드 (5초마다 갱신: 진행 중 실행, 가상 경기, DB 상태, 최근 로그)
#   ./statsapi-sim/e2e/watch.sh log      진행 중인 E2E 실행 로그 실시간 보기 (PASS/FAIL)
#   ./statsapi-sim/e2e/watch.sh app      app-sim 로그 실시간 보기 (전송/저장/정산/오류만)
#   ./statsapi-sim/e2e/watch.sh sim      statsapi-sim 로그 실시간 보기
#   ./statsapi-sim/e2e/watch.sh summary  완료된 실행 결과 요약
# 종료: Ctrl+C
cd "$(dirname "$0")/../.." || exit 1
RESULTS=statsapi-sim/e2e/results
latest_log(){ ls -t "$RESULTS"/*.log 2>/dev/null | head -1; }
db(){ docker exec "$(docker compose --profile sim ps -q mysql-sim 2>/dev/null)" mysql -usim -psim -N -B simmlbbroadcast -e "$1" 2>/dev/null; }

summary(){
  python3 -I - "$RESULTS" <<'PY'
import json, glob, sys, os
rows = sorted(glob.glob(os.path.join(sys.argv[1], '*.json')))
if not rows: print('완료된 결과 없음')
for p in rows:
    r = json.load(open(p)); o = r['outcome']; w = r['websocket']
    fails = [c['name'] for c in r['checks'] if not c['pass']]
    print(f"{os.path.basename(p):42} {'PASS' if r['pass'] else 'FAIL'} {sum(c['pass'] for c in r['checks'])}/{len(r['checks'])}"
          f"  {o['winSide']:5} {o['score'][0]}:{o['score'][1]}  타석 {o['atBats']}  ws {w['distinctAtBats']}/{w['atBats']}"
          f"  LIVE {r['liveDetectLagSec']}s FINAL {r['finalDetectLagSec']}s" + (f"  실패: {fails}" if fails else ''))
PY
}

case "${1:-dash}" in
  log)  f=$(latest_log); echo "== $f"; tail -n 50 -f "$f" ;;
  app)  docker compose --profile sim logs -f --tail 30 app-sim | grep --line-buffered -E "전송|저장|정산|상태|LIVE|FINAL|ERROR|WARN|Started" ;;
  sim)  docker compose --profile sim logs -f --tail 30 statsapi-sim ;;
  summary) summary ;;
  dash)
    while true; do
      clear
      echo "E2E 모니터  $(date '+%H:%M:%S')   (Ctrl+C 종료 / log·app·sim·summary 모드 있음)"
      f=$(latest_log)
      running=$(ps -Ao args= | awk '$1 ~ /[Pp]ython[0-9.]*$/ && /run_e2e\.py/ { for(i=1;i<NF;i++) if($i=="--name") print $(i+1) }' | head -1)
      echo "진행 중: ${running:-없음}   최근 로그: ${f##*/}"
      echo "-------------------------------------------------------------"
      sim=$(curl -s --max-time 3 "http://localhost:9000/statsapi-sim/api/v1/game/990001/linescore")
      if [ -n "$sim" ]; then
        echo "$sim" | python3 -I -c "
import json,sys
try:
    d=json.load(sys.stdin); t=d['teams']
    print(f\"가상 경기: {d['currentInning']}회 {d['inningState']} {d['outs']}아웃  B{d['balls']} S{d['strikes']}   원정 {t['away']['runs']} : 홈 {t['home']['runs']}\")
except Exception as e: print('가상 경기: 응답 해석 실패', e)"
        curl -s --max-time 3 "http://localhost:9000/statsapi-sim/api/v1.1/game/990001/feed/live" | python3 -I -c "
import json,sys
try:
    d=json.load(sys.stdin); print('가상 상태:', d['gameData']['status']['detailedState'], ' 공개 타석:', len(d['liveData']['plays']['allPlays']))
except Exception: pass"
      else
        echo "가상 경기: statsapi-sim 응답 없음 (스택 기동 중이거나 내려감)"
      fi
      m=$(db "SELECT id, match_status, IFNULL(home_team_score,'-'), IFNULL(visit_team_score,'-'), IFNULL(win_side,'-') FROM matches WHERE game_pk=990001")
      if [ -n "$m" ]; then
        read -r id st hs vs ws <<<"$m"
        echo "앱 DB    : matchId=$id 상태=$st 점수(홈:원정)=$hs:$vs win=$ws  저장 타석=$(db "SELECT COUNT(*) FROM match_play_log WHERE match_id=$id")"
        echo "베팅     : $(db "SELECT GROUP_CONCAT(CONCAT(status,'=',c) SEPARATOR ' ') FROM (SELECT status, COUNT(*) c FROM bet WHERE match_id=$id GROUP BY status) x")"
        echo "정산     : $(db "SELECT CONCAT(win_side,' 배율 ',odds,' w=',win_amount,' t=',total_amount) FROM bet_settlement WHERE match_id=$id")"
      else
        echo "앱 DB    : 경기 미등록 (앱 기동/일정 동기화 대기)"
      fi
      echo "-------------------------------------------------------------"
      [ -n "$f" ] && tail -n 12 "$f" | cut -c1-150
      echo "-------------------------------------------------------------"
      echo "완료된 실행:"; summary | cut -c1-170
      sleep 5
    done ;;
  *) sed -n '2,8p' "$0" ;;
esac
