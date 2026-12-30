#!/usr/bin/env python3
"""6단계 시나리오 E2E: 취소(CANCELED)와 API 오류(FAULT)

사용 (프로젝트 루트, 이미지 빌드 후):
  python3 -I statsapi-sim/e2e/run_scenarios.py --list
  python3 -I statsapi-sim/e2e/run_scenarios.py --all --parallel 3
  python3 -I statsapi-sim/e2e/run_scenarios.py c1-cancel-at-start f1-5xx

시나리오마다 별도 compose 프로젝트(e2e-{이름})와 포트를 써서 동시에 실행한다. 기존 sim 스택은 건드리지 않는다.
기대값은 설계 문서(BetSystemDesign.md, MatchSystemDesign.md)에서 손으로 계산해 승인받은 표. 실패해도 바꾸지 않는다.
"""
import argparse, json, os, subprocess, sys, time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import run_e2e as e2e

END = 268          # 시드 42: 67타석 * 4구 * 1초
FAST, DEFAULT = 60, 300   # 앱의 상태 재확인 주기(초). FAST는 반복용, DEFAULT가 앱 기본값


def fault(ftype, check, targets, starts, durations):
    return {'kind': 'fault', 'check': check, 'env': {'SIM_SCENARIO': 'FAULT', 'SIM_FAULT_TYPE': ftype, 'SIM_FAULT_TARGET': targets,
            'SIM_FAULT_START_SEC': starts, 'SIM_FAULT_DURATION_SEC': durations}, 'type': ftype}


def two_windows(ftype, check):
    """경기 중 playByPlay 60초 + 종료 후 feed/live (재확인 주기 + 90초)"""
    return fault(ftype, check, 'PLAY_BY_PLAY,LIVE', f'120,{END}', f'60,{check + 90}')


SCENARIOS = {
    'p1-5xx-forever':      dict(fault('HTTP_5XX', FAST, 'LIVE', '240', '0'), kind='persistent'),
    'f1b-5xx-default5m':   dict(two_windows('HTTP_5XX', DEFAULT), rescan=True),
    'c2-cancel-while-live': {'kind': 'canceled', 'check': DEFAULT, 'cancel_after': 120, 'env': {'SIM_SCENARIO': 'CANCELED', 'SIM_CANCEL_AFTER_SEC': '120'}},
    'c1-cancel-at-start':  {'kind': 'canceled', 'check': DEFAULT, 'cancel_after': 0, 'env': {'SIM_SCENARIO': 'CANCELED', 'SIM_CANCEL_AFTER_SEC': '0'}},
    'f1-5xx':              two_windows('HTTP_5XX', FAST),
    'f2-timeout':          two_windows('TIMEOUT', FAST),
    'f3-broken-json':      two_windows('BROKEN_JSON', FAST),
    'f4-missing-score':    fault('MISSING_SCORE', FAST, 'LIVE', str(END), str(FAST + 90)),
    'f5-missing-status':   fault('MISSING_STATUS', FAST, 'LIVE', str(END), str(FAST + 90)),
    'f6-missing-plays':    fault('MISSING_PLAYS', FAST, 'PLAY_BY_PLAY', str(END - 13), str(13 + FAST + 90)),
    # 타석 목록이 끝내 오지 않음: 보류 한도(여기서는 60초로 단축, 앱 기본 30분)를 넘으면 확정하고 정산
    'f7-missing-plays-forever': dict(fault('MISSING_PLAYS', FAST, 'PLAY_BY_PLAY', str(END - 13), '0'), kind='forced', hold=60),
    # 40번 타석 저장이 계속 실패(DB CHECK 제약으로 재현): 전송과 종료 감지는 이어지고, 한도를 넘으면 확정하고 정산
    'f8-save-keeps-failing': {'kind': 'forced', 'check': FAST, 'hold': 60, 'env': {'SIM_SCENARIO': 'NORMAL'}, 'fail_at_bat': 40},
}

# ---- 승인된 기대값 표 ----
BET_AMOUNT = {1: 3000, 2: 5000, 3: 1000, 4: 2500, 6: 10000, 7: 100}
EXPECTED = {
    'canceled':  {'balance': {1: 10000, 2: 10000, 3: 5000, 4: 3000, 5: 500, 6: 20000, 7: 1000, 8: 10000, 9: 10000},
                  'status': {m: 'CANCELED' for m in BET_AMOUNT}, 'REFUND': dict(BET_AMOUNT), 'REWARD': {}, 'settlement': []},
    'settled':   {'balance': {1: 7000, 2: 13490, 3: 4000, 4: 4745, 5: 500, 6: 10000, 7: 1069, 8: 10000, 9: 10000},
                  'status': {1: 'LOST', 2: 'WON', 3: 'LOST', 4: 'WON', 6: 'LOST', 7: 'WON'}, 'REFUND': {},
                  'REWARD': {2: 8490, 4: 4245, 7: 169}, 'settlement': [['VISIT', '1.6981', '7600', '21600']]},
    'unsettled': {'balance': {1: 7000, 2: 5000, 3: 4000, 4: 500, 5: 500, 6: 10000, 7: 900, 8: 10000, 9: 10000},
                  'status': {m: 'PENDING' for m in BET_AMOUNT}, 'REFUND': {}, 'REWARD': {}, 'settlement': []},
}

INVARIANTS = {
    '1. 잔액 = 거래 합계': "SELECT m.id, m.coin_remain, COALESCE(SUM(t.amount),0) s FROM members m LEFT JOIN coin_transaction t ON t.member_id=m.id GROUP BY m.id, m.coin_remain HAVING m.coin_remain <> s",
    '2. 종료 경기에 PENDING/ERROR 없음': "SELECT b.id, b.status FROM bet b JOIN matches m ON m.id=b.match_id WHERE m.match_status IN ('FINAL','CANCELED') AND b.status IN ('PENDING','ERROR')",
    '3. BET_PLACED 1건(-베팅액)': "SELECT b.id, COUNT(t.id) c, COALESCE(SUM(t.amount),0) s FROM bet b LEFT JOIN coin_transaction t ON t.bet_id=b.id AND t.point_reason='BET_PLACED' GROUP BY b.id, b.amount HAVING c <> 1 OR s <> -b.amount",
    '4. WON이면 BET_REWARD 1건': "SELECT b.id, COUNT(t.id) c FROM bet b LEFT JOIN coin_transaction t ON t.bet_id=b.id AND t.point_reason='BET_REWARD' WHERE b.status='WON' GROUP BY b.id HAVING c <> 1",
    '5. CANCELED/NONE이면 BET_REFUND 1건(베팅액)': "SELECT b.id, COUNT(t.id) c, COALESCE(SUM(t.amount),0) s FROM bet b LEFT JOIN coin_transaction t ON t.bet_id=b.id AND t.point_reason='BET_REFUND' WHERE b.status IN ('CANCELED','NONE') GROUP BY b.id, b.amount HAVING c <> 1 OR s <> b.amount",
    '6. LOST면 지급/환불 없음': "SELECT b.id, t.point_reason FROM bet b JOIN coin_transaction t ON t.bet_id=b.id WHERE b.status='LOST' AND t.point_reason IN ('BET_REWARD','BET_REFUND')",
    '7. 미종료 경기에 지급/환불/정산 없음': "SELECT m.id, 'tx' k FROM matches m JOIN bet b ON b.match_id=m.id JOIN coin_transaction t ON t.bet_id=b.id WHERE m.match_status NOT IN ('FINAL','CANCELED') AND t.point_reason IN ('BET_REWARD','BET_REFUND') UNION ALL SELECT m.id, 'settlement' FROM matches m JOIN bet_settlement s ON s.match_id=m.id WHERE m.match_status NOT IN ('FINAL','CANCELED')",
    '9. 종료 경기의 타석 번호가 0부터 연속': "SELECT m.id, COUNT(l.id) c, MIN(l.at_bat_index) f, MAX(l.at_bat_index) t FROM matches m JOIN match_play_log l ON l.match_id=m.id WHERE m.match_status='FINAL' GROUP BY m.id HAVING f <> 0 OR c <> t + 1",
    '8. ended_time은 종료 경기에만': "SELECT id, match_status, ended_time FROM matches WHERE (match_status IN ('FINAL','CANCELED')) <> (ended_time IS NOT NULL)",
}


def utcnow():
    return datetime.now(timezone.utc)


def money_state(match_id):
    bets = e2e.sql(f'SELECT member_id, status, retry_count, settled_at IS NOT NULL FROM bet WHERE match_id={match_id}')
    tx = e2e.sql("SELECT member_id, point_reason, amount FROM coin_transaction WHERE point_reason IN ('BET_REWARD','BET_REFUND') ORDER BY id")
    return {
        'balance': {int(r[0]): int(r[1]) for r in e2e.sql('SELECT id, coin_remain FROM members')},
        'status': {int(r[0]): r[1] for r in bets},
        'REFUND': [(int(r[0]), int(r[2])) for r in tx if r[1] == 'BET_REFUND'],
        'REWARD': [(int(r[0]), int(r[2])) for r in tx if r[1] == 'BET_REWARD'],
        'settlement': e2e.sql(f'SELECT win_side, odds, win_amount, total_amount FROM bet_settlement WHERE match_id={match_id}'),
        'retry': sum(int(r[2]) for r in bets), 'settledAt': sum(int(r[3]) for r in bets)}


def compare(state, exp):
    """기대와 다른 항목만. 지급/환불은 건수까지 비교(중복 기록 검출)"""
    diff = {}
    for k in ('balance', 'status', 'settlement'):
        if state[k] != exp[k]:
            diff[k] = {'expected': exp[k], 'actual': state[k]}
    for k in ('REFUND', 'REWARD'):
        if sorted(state[k]) != sorted(exp[k].items()):
            diff[k] = {'expected': sorted(exp[k].items()), 'actual': sorted(state[k])}
    return diff


def run(name, slot):
    sc = SCENARIOS[name]
    ports = {'SIM_APP_PORT': str(18090 + slot), 'SIM_API_PORT': str(19000 + slot), 'SIM_DB_PORT': str(13307 + slot)}
    os.environ.update(sc['env'], **ports, COMPOSE_PROJECT_NAME='e2e-' + name, SIM_SEED='42', SIM_FORCE_RESULT='RANDOM',
                      SIM_PITCH_INTERVAL_SEC='1', SIM_START_DELAY_MIN='2', SIM_APP_STATUS_CHECK_INTERVAL=f"{sc['check']}s",
                      SIM_APP_INCOMPLETE_FINAL_LIMIT=f"{sc['hold']}s" if 'hold' in sc else '30m')
    e2e.APP = 'http://localhost:' + ports['SIM_APP_PORT']
    checks, report = e2e.Checks(), {'name': name, 'config': {**sc['env'], 'statusCheckSec': sc['check']}, 'startedAt': utcnow().isoformat()}
    compose = ['docker', 'compose', '--profile', 'sim']
    try:
        e2e.sh(compose + ['down', '-v', '--remove-orphans'])
        e2e.sh(compose + ['up', '-d', '--no-build'])
        verify(sc, checks, report)
    except Exception as ex:
        checks.check('실행', '시나리오 진행', False, repr(ex), '확인 필요')
    finally:
        for svc in ('app-sim', 'statsapi-sim'):
            try:
                with open(os.path.join(HERE, 'results', f'{name}.{svc}.log'), 'w') as f:
                    f.write(subprocess.run(['docker', 'logs', e2e.container(svc)], capture_output=True, text=True).stdout)
            except Exception as ex:
                print('로그 저장 실패', svc, ex)
        subprocess.run(compose + ['down', '-v', '--remove-orphans'], cwd=e2e.ROOT, capture_output=True)
    report['checks'] = checks.items
    report['pass'] = all(c['pass'] for c in checks.items)
    with open(os.path.join(HERE, 'results', name + '.json'), 'w') as f:
        json.dump(report, f, ensure_ascii=False, indent=2, default=str)
    e2e.log(f"결과 {name}: {'PASS' if report['pass'] else 'FAIL'} ({sum(c['pass'] for c in checks.items)}/{len(checks.items)})")
    return 0 if report['pass'] else 1


def verify(sc, checks, report):
    row = e2e.wait_until('앱 일정 등록', lambda: next(iter(try_sql(f'SELECT id, match_status, scheduled_started_time FROM matches WHERE game_pk={e2e.GAME_PK}')), None), 100, 1)
    mid, start = int(row[0]), e2e.parse_dt(row[2])
    left = (start - utcnow()).total_seconds()
    checks.check('베팅', '시작 전 베팅 시간 확보', row[1] == 'SCHEDULED' and left > 5, f'{left:.0f}초', '실행 환경')
    for member, side, amount, expect in e2e.PRE_START_BETS:
        got = bet(mid, member, side, amount)
        checks.check('베팅', f'sim-{member} {side} {amount}', got == expect, f'기대={expect}, 실제={got}', '앱')
    one = lambda: e2e.sql(f'SELECT match_status, home_team_score, visit_team_score, win_side, ended_time, real_started_time FROM matches WHERE id={mid}')[0]

    if sc['kind'] == 'canceled':
        cancel = start + timedelta(seconds=sc['cancel_after'])
        limit = 75 if sc['cancel_after'] == 0 else sc['check'] + 40
        e2e.wait_until('CANCELED 전이', lambda: one()[0] == 'CANCELED', (cancel - utcnow()).total_seconds() + limit + 30, 1)
        r = one()
        ended = e2e.parse_dt(r[4]) if r[4] != 'NULL' else None
        lag = (ended - cancel).total_seconds() if ended else None
        checks.check('경기', f'CANCELED 전이, ended_time = 감지 시각(취소 후 0~{limit}초)', ended and 0 <= lag <= limit, f'취소 {lag}초 후, ended_time={r[4]}', '앱')
        checks.check('경기', '점수/승리팀 없음', r[1:4] == ['NULL'] * 3, r[1:4], '앱')
        checks.check('경기', '취소 전 LIVE 여부', (r[5] != 'NULL') == (sc['cancel_after'] > 0), f'real_started_time={r[5]}', '앱')
        e2e.wait_until('환불', lambda: money_state(mid)['status'][1] != 'PENDING', 30, 1); time.sleep(3)
        settled(checks, mid, 'canceled', '취소 직후')
        got = bet(mid, *e2e.LATE_BET[:3])
        checks.check('베팅', '취소 후 신규 베팅 거절', got == e2e.LATE_BET[3], got, '앱')
        rescan(checks, mid, ended, 'canceled')
    else:
        got = (e2e.wait_until('시작 시각', lambda: utcnow() >= start + timedelta(seconds=2), 200, 0.5), bet(mid, *e2e.LATE_BET[:3]))[1]
        checks.check('베팅', '시작 직후 베팅 거절', got == e2e.LATE_BET[3], got, '앱')
        t = e2e.wait_until('LIVE', lambda: one()[0] == 'LIVE' and utcnow(), 90, 1)
        report['liveLagSec'] = round((t - start).total_seconds(), 1)
        persistent = sc['kind'] == 'persistent'
        if sc['kind'] == 'forced':
            return forced(sc, checks, report, mid, start, one)
        w = list(zip(*(sc['env'][k].split(',') for k in ('SIM_FAULT_TARGET', 'SIM_FAULT_START_SEC', 'SIM_FAULT_DURATION_SEC'))))
        recover = start + timedelta(seconds=END + 900 if persistent else max(int(s) + int(d) for _, s, d in w))
        bad, samples = [], 0
        while utcnow() < recover - timedelta(seconds=2):       # 오류 구간 내내 5초마다: LIVE 유지, 정산 없음
            r, diff = one(), compare(money_state(mid), EXPECTED['unsettled'])
            samples += 1
            if r[0] != 'LIVE' or r[4] != 'NULL' or diff:
                bad.append({'at': f'+{(utcnow() - start).total_seconds():.0f}s', 'match': r, 'diff': diff})
            time.sleep(5)
        checks.check('오류 중', 'LIVE 유지 / PENDING 6건 / 지급·환불·정산 0건 / ended_time 없음', not bad, f'{samples}회 확인, 위반 {len(bad)}회 {bad[:1]}', '앱')
        injected = subprocess.run(['docker', 'logs', e2e.container('statsapi-sim')], capture_output=True, text=True).stdout
        for target, *_ in w:
            n = injected.count(f"오류 주입: type={sc['type']}, target={target}")
            checks.check('주입', f'{target}에 오류가 실제로 전달됨', n > 0, f'{n}회', '가상 서버')
        if persistent:
            s = money_state(mid)
            checks.check('지속 오류', 'FAILED/ERROR 전이 없음, retry_count 0', set(s['status'].values()) == {'PENDING'} and s['retry'] == 0, f"{s['status']}, retry={s['retry']}", '앱')
            settled(checks, mid, 'unsettled', '종료 15분 후')
        else:
            limit = sc['check'] + 60
            e2e.wait_until('복구 후 FINAL', lambda: one()[0] == 'FINAL' and 'PENDING' not in money_state(mid)['status'].values(), limit + 30, 1); time.sleep(3)
            r = one()
            ended = e2e.parse_dt(r[4])
            lag = (ended - recover).total_seconds()
            checks.check('복구', f'복구 이후 FINAL (0~{limit}초)', 0 <= lag <= limit, f'복구 {lag:+.1f}초', '앱')
            checks.check('복구', '점수 0:3 VISIT', r[1:4] == ['0', '3', 'VISIT'], r[1:4], '앱')
            idx = [int(x[0]) for x in e2e.sql(f'SELECT at_bat_index FROM match_play_log WHERE match_id={mid} ORDER BY at_bat_index')]
            checks.check('복구', '타석 67개 누락 없음', idx == list(range(67)), f'{len(idx)}개, 누락={sorted(set(range(67)) - set(idx))}', '앱')
            ev = e2e.sql(f'SELECT COUNT(*) FROM play_event e JOIN match_play_log l ON l.id=e.match_play_log_id WHERE l.match_id={mid}')[0][0]
            checks.check('복구', '투구 268개', ev == '268', ev, '앱')
            settled(checks, mid, 'settled', '복구 후')
            if sc.get('rescan'):
                rescan(checks, mid, ended, 'settled')
    invariants(checks, report)


def forced(sc, checks, report, mid, start, one):
    """경기 종료 후 마지막 갱신(최대 10초) + 재확인 주기에 첫 보류 -> hold초 뒤 확정. 그 전에는 정산 없음"""
    earliest = start + timedelta(seconds=END - 10 + sc['check'] + sc['hold'])
    latest = start + timedelta(seconds=END + 10 + sc['check'] + sc['hold'] + 40)
    if 'fail_at_bat' in sc:
        e2e.sh(['docker', 'exec', e2e.container('mysql-sim'), 'mysql', '-uroot', '-psim-root', 'simmlbbroadcast', '-e',
                f"ALTER TABLE match_play_log ADD CONSTRAINT ck_e2e_fail_save CHECK (at_bat_index <> {sc['fail_at_bat']})"])
    bad = []
    while utcnow() < earliest - timedelta(seconds=2):
        if one()[0] != 'LIVE' or compare(money_state(mid), EXPECTED['unsettled']):
            bad.append(one())
        time.sleep(5)
    checks.check('보류', f'한도({sc["hold"]}초) 전에는 확정/정산 없음', not bad, f'위반 {len(bad)}회', '앱')
    e2e.wait_until('한도 초과 후 FINAL', lambda: one()[0] == 'FINAL' and 'PENDING' not in money_state(mid)['status'].values(), (latest - utcnow()).total_seconds() + 30, 1); time.sleep(3)
    r = one()
    ended = e2e.parse_dt(r[4])
    checks.check('보류', '한도 초과 후 확정', earliest <= ended <= latest, f'경기 종료 {(ended - start).total_seconds() - END:.0f}초 후', '앱')
    checks.check('보류', '공식 점수로 확정 0:3 VISIT', r[1:4] == ['0', '3', 'VISIT'], r[1:4], '앱')
    settled(checks, mid, 'settled', '강제 확정 후')
    logs = subprocess.run(['docker', 'logs', e2e.container('app-sim')], capture_output=True, text=True).stdout
    checks.check('보류', '확정 보류 WARN, 강제 확정 ERROR 1건', '확정 보류' in logs and logs.count('보류 한도(') == 1, f"WARN {logs.count('FINAL 확정 보류')}건, ERROR {logs.count('보류 한도(')}건", '앱')
    if 'fail_at_bat' in sc:
        after = logs[logs.index('타석 저장 실패'):] if '타석 저장 실패' in logs else ''
        checks.check('저장 실패', '저장이 실패한 뒤에도 실시간 전송이 이어짐', after.count('실시간 타석데이터를 전송') >= 8, f"실패 {logs.count('타석 저장 실패')}회, 이후 전송 {after.count('실시간 타석데이터를 전송')}회", '앱')
    report['savedAtBats'] = e2e.sql(f'SELECT COUNT(*) FROM match_play_log WHERE match_id={mid}')[0][0]
    invariants(checks, report)


def invariants(checks, report):
    report['invariants'] = {}
    for title, q in INVARIANTS.items():
        rows = e2e.sql(q)
        report['invariants'][title] = rows
        checks.check('불변식', title, not rows, f'{len(rows)}행 {rows[:3] if rows else ""}', '앱')


def try_sql(q):
    try:
        return e2e.sql(q)
    except RuntimeError:
        return []


def bet(mid, member, side, amount):
    status, body = e2e.http('POST', e2e.APP + '/api/bets', {'matchId': mid, 'betSide': side, 'amount': amount}, e2e.jwt_for(member))
    return 'OK' if status == 200 else (status, body.get('errorCode') if isinstance(body, dict) else body)


def settled(checks, mid, key, when):
    s = money_state(mid)
    diff = compare(s, EXPECTED[key])
    checks.check('정산', f'{when}: 베팅 상태/잔액/지급·환불 건별 금액/배율', not diff, diff or f"합계 잔액={sum(s['balance'].values())}, 환불 {len(s['REFUND'])}건, 지급 {len(s['REWARD'])}건", '앱')
    want = 0 if key == 'unsettled' else 6
    checks.check('정산', f'{when}: settled_at {want}건', s['settledAt'] == want, s['settledAt'], '앱')


def rescan(checks, mid, ended, key):
    """보정 스캔(종료 5분 후, 1분 주기)이 지나고 앱을 재시작해도 다시 정산되지 않는지"""
    e2e.wait_until('보정 스캔 통과', lambda: utcnow() >= ended + timedelta(minutes=7), 500, 2)
    settled(checks, mid, key, '보정 스캔 후')
    before = utcnow()
    e2e.sh(['docker', 'restart', e2e.container('app-sim')])
    e2e.wait_until('앱 재시작', reachable, 90, 1)
    e2e.wait_until('재시작 후 스캔', lambda: utcnow() >= before + timedelta(seconds=100), 110, 2)
    settled(checks, mid, key, '앱 재시작 후')


def reachable():
    try:
        return e2e.http('GET', e2e.APP + '/api/me')[0] == 401
    except OSError:
        return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('names', nargs='*')
    ap.add_argument('--all', action='store_true')
    ap.add_argument('--list', action='store_true')
    ap.add_argument('--parallel', type=int, default=3)
    ap.add_argument('--slot', type=int, help=argparse.SUPPRESS)
    a = ap.parse_args()
    if a.list:
        print('\n'.join(SCENARIOS)); return 0
    names = list(SCENARIOS) if a.all else a.names
    unknown = [n for n in names if n not in SCENARIOS]
    if unknown or not names:
        ap.error(f'시나리오 이름 확인: {unknown or "(없음)"}')
    if a.slot is not None:
        return run(names[0], a.slot)

    def child(item):
        i, name = item
        time.sleep(4 * min(i, a.parallel))
        with open(os.path.join(HERE, 'results', name + '.log'), 'w') as f:
            code = subprocess.run([sys.executable, '-I', os.path.abspath(__file__), name, '--slot', str(i)], stdout=f, stderr=subprocess.STDOUT).returncode
        e2e.log(f'{name} exit={code}')
        return code
    with ThreadPoolExecutor(a.parallel) as pool:
        return max(pool.map(child, enumerate(names)))


if __name__ == '__main__':
    sys.exit(main())
