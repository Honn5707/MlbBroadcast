#!/usr/bin/env python3
"""sim 스택 E2E: 스택 기동 -> 베팅 -> LIVE -> 타석 저장 -> FINAL -> 정산 -> 불변식 검증

사용 (프로젝트 루트에서):
  python3 -I statsapi-sim/e2e/run_e2e.py --name normal-fast --force RANDOM --pitch-interval 1 --start-delay 3 --status-check 1m

기대값 원칙
- 배율/지급액/잔액은 베팅 설계 문서 규칙으로 이 스크립트가 정수 연산으로 직접 계산한다 (실수 금지)
    배율(4자리 버림, x10000 정수) = (20500 * t - 10000 * w) // t,  지급액 = 금액 * 배율 // 10000
- 경기 결과는 설계 문서 5장 시드 표(아래 SEED_TABLE)를 독립 기대값으로도 비교한다
  (경기 내용은 시드/확률/투구 수/이닝 설정으로만 정해지고 시작 지연, 투구 간격과 무관 - 설계 4장)
- 테스트가 실패해도 기대값을 바꾸지 않는다
"""
import argparse, base64, hashlib, hmac, json, os, re, socket, struct, subprocess, sys, threading, time
import urllib.request, urllib.error
from datetime import datetime, timezone, timedelta

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
APP = 'http://localhost:8090'
SIM = 'http://localhost:9000/statsapi-sim/api'
GAME_PK = 990001
JWT_SECRET = 'statsapi-sim-only-jwt-secret-not-for-production-0001'   # docker-compose.yml app-sim과 동일 (sim 전용)

# 설계 문서 5장 시드 표 (기본 확률/투구 수/이닝, SIM_SEED=42). (결과, 홈, 원정, 타석 수 또는 None=문서에 없음)
SEED_TABLE = {
    'RANDOM': ('VISIT', 0, 3, 67),
    'HOME':   ('HOME', 3, 0, None),
    'VISIT':  ('VISIT', 0, 3, 67),
    'NONE':   ('NONE', 0, 0, 99),
}
PITCHES_PER_AT_BAT = 4

# 시드 회원 (statsapi-sim/seed/04_sim_members.sql)
START_BALANCE = {1: 10000, 2: 10000, 3: 5000, 4: 3000, 5: 500, 6: 20000, 7: 1000, 8: 10000, 9: 10000}

# 베팅 시나리오 (승인안 4 + 추가 2건). expect: 'OK' 또는 (HTTP 상태, errorCode)
PRE_START_BETS = [
    (1, 'HOME', 3000, 'OK'),
    (2, 'VISIT', 5000, 'OK'),
    (3, 'HOME', 1000, 'OK'),
    (4, 'VISIT', 2500, 'OK'),
    (5, 'HOME', 1000, (400, 'LACK_COIN')),
    (6, 'HOME', 10000, 'OK'),
    (6, 'HOME', 200, (409, 'BET_ALREADY_PLACED')),
    (7, 'VISIT', 100, 'OK'),
    (8, 'HOME', 50, (400, 'BET_INVALID_AMOUNT')),
    (8, 'HOME', 10001, (400, 'BET_INVALID_AMOUNT')),
]
LATE_BET = (9, 'HOME', 1000, (409, 'BET_CLOSED'))   # 시작 시각 직후, LIVE 감지 전


def log(msg):
    print(f'[{datetime.now().strftime("%H:%M:%S")}] {msg}', flush=True)


# ---------------- 기대값 (정수 연산) ----------------
def odds4(w, t):
    return (20500 * t - 10000 * w) // t


def payout(amount, odds):
    return amount * odds // 10000


def expected_settlement(bets, win):
    """bets: [(member, side, amount)] 성공 베팅. win: HOME/VISIT/NONE -> 회원별 지급/환불, 상태, 배율"""
    t = sum(a for _, _, a in bets)
    w = sum(a for _, s, a in bets if s == win)
    result = {'total': t, 'win': w, 'odds4': None, 'bets': {}}
    if win == 'NONE':
        for m, s, a in bets:
            result['bets'][m] = {'status': 'NONE', 'reward': 0, 'refund': a}
        return result
    o = odds4(w, t)
    result['odds4'] = o
    for m, s, a in bets:
        if s == win:
            result['bets'][m] = {'status': 'WON', 'reward': payout(a, o), 'refund': 0}
        else:
            result['bets'][m] = {'status': 'LOST', 'reward': 0, 'refund': 0}
    return result


# ---------------- 인프라 ----------------
def sh(cmd, env=None, check=True):
    r = subprocess.run(cmd, cwd=ROOT, env=env, capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f'{cmd} 실패: {r.stderr[-2000:]}')
    return r.stdout


def container(service):
    return sh(['docker', 'compose', '--profile', 'sim', 'ps', '-q', service]).strip()


def sql(query):
    out = sh(['docker', 'exec', container('mysql-sim'), 'mysql', '-usim', '-psim', '-N', '-B', 'simmlbbroadcast', '-e', query])
    return [line.split('\t') for line in out.strip().splitlines() if line]


def http(method, url, body=None, token=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(req, timeout=20) as res:
            return res.status, json.loads(res.read() or b'null')
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, raw.decode(errors='replace')


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b'=').decode()


def jwt_for(member_id, hours=3):
    now = int(time.time())
    header = b64url(json.dumps({'alg': 'HS256', 'typ': 'JWT'}, separators=(',', ':')).encode())
    payload = b64url(json.dumps({'sub': str(member_id), 'iat': now, 'exp': now + hours * 3600}, separators=(',', ':')).encode())
    sig = hmac.new(JWT_SECRET.encode(), f'{header}.{payload}'.encode(), hashlib.sha256).digest()
    return f'{header}.{payload}.{b64url(sig)}'


# ---------------- STOMP over WebSocket (구독 수신 기록) ----------------
class StompListener(threading.Thread):
    def __init__(self, match_id, token):
        super().__init__(daemon=True)
        self.match_id, self.token = match_id, token
        self.messages = []          # (수신 시각, atBatIndex, 공개 투구 수)
        self.error = None
        self.connected = threading.Event()
        self.stop = False

    def _send(self, text):
        payload = text.encode()
        mask = os.urandom(4)
        header = bytes([0x81])
        n = len(payload)
        if n < 126:
            header += bytes([0x80 | n])
        elif n < 65536:
            header += bytes([0x80 | 126]) + struct.pack('>H', n)
        else:
            header += bytes([0x80 | 127]) + struct.pack('>Q', n)
        self.sock.sendall(header + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(payload)))

    def _recv_exact(self, n):
        buf = b''
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError('웹소켓 연결 종료')
            buf += chunk
        return buf

    def _recv_frame(self):
        b1, b2 = self._recv_exact(2)
        opcode, n = b1 & 0x0F, b2 & 0x7F
        if n == 126:
            n = struct.unpack('>H', self._recv_exact(2))[0]
        elif n == 127:
            n = struct.unpack('>Q', self._recv_exact(8))[0]
        if b2 & 0x80:
            mask = self._recv_exact(4)
            data = bytes(b ^ mask[i % 4] for i, b in enumerate(self._recv_exact(n)))
        else:
            data = self._recv_exact(n)
        return bool(b1 & 0x80), opcode, data

    def run(self):
        try:
            self.sock = socket.create_connection(('localhost', 8090), timeout=None)
            key = base64.b64encode(os.urandom(16)).decode()
            self.sock.sendall((f'GET /ws HTTP/1.1\r\nHost: localhost:8090\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
                               f'Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Protocol: v12.stomp\r\n'
                               f'Origin: http://localhost\r\n\r\n').encode())
            resp = b''
            while b'\r\n\r\n' not in resp:
                resp += self.sock.recv(1)
            if b' 101 ' not in resp.split(b'\r\n')[0]:
                raise ConnectionError('핸드셰이크 실패: ' + resp.decode(errors='replace'))
            self._send(f'CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:0,0\nAuthorization:Bearer {self.token}\n\n\x00')
            buffer, pending = b'', b''
            while not self.stop:
                fin, opcode, data = self._recv_frame()
                if opcode == 9:
                    continue
                if opcode == 8:
                    break
                pending += data
                if not fin:
                    continue
                buffer += pending
                pending = b''
                while b'\x00' in buffer:
                    frame, buffer = buffer.split(b'\x00', 1)
                    frame = frame.lstrip(b'\r\n')
                    if not frame:
                        continue
                    self._handle(frame.decode(errors='replace'))
        except Exception as e:
            if not self.stop:
                self.error = repr(e)

    def _handle(self, frame):
        command, _, rest = frame.partition('\n')
        headers, _, body = rest.partition('\n\n')
        if command == 'CONNECTED':
            self._send(f'SUBSCRIBE\nid:sub-0\ndestination:/topic/matches/{self.match_id}\n\n\x00')
            self.connected.set()
        elif command == 'MESSAGE':
            try:
                play = json.loads(body)
                self.messages.append((time.time(), play.get('atBatIndex'), len(play.get('playEvents') or [])))
            except Exception:
                self.messages.append((time.time(), None, None))
        elif command == 'ERROR':
            self.error = 'STOMP ERROR: ' + frame[:300]


# ---------------- 실행 ----------------
class Checks:
    def __init__(self):
        self.items = []

    def check(self, item, name, ok, detail, cause_if_fail=None):
        self.items.append({'item': item, 'name': name, 'pass': bool(ok), 'detail': detail, 'causeIfFail': None if ok else cause_if_fail})
        log(f'{"PASS" if ok else "FAIL"} [{item}] {name}: {detail}')


def wait_until(desc, fn, timeout, interval=3):
    deadline = time.time() + timeout
    while time.time() < deadline:
        value = fn()
        if value:
            return value
        time.sleep(interval)
    raise TimeoutError(f'{desc}: {timeout}s 초과')


def parse_dt(text):
    text = text.strip()
    fmt = '%Y-%m-%d %H:%M:%S.%f' if '.' in text else '%Y-%m-%d %H:%M:%S'
    return datetime.strptime(text, fmt).replace(tzinfo=timezone.utc)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--name', required=True)
    ap.add_argument('--force', default='RANDOM', choices=['RANDOM', 'HOME', 'VISIT', 'NONE'])
    ap.add_argument('--seed', type=int, default=42)
    ap.add_argument('--pitch-interval', type=int, default=2)
    ap.add_argument('--start-delay', type=int, default=5)
    ap.add_argument('--status-check', default='5m')
    ap.add_argument('--no-build', action='store_true')
    args = ap.parse_args()

    checks = Checks()
    report = {'name': args.name, 'config': vars(args), 'startedAt': datetime.now(timezone.utc).isoformat()}
    env = dict(os.environ, SIM_SEED=str(args.seed), SIM_FORCE_RESULT=args.force, SIM_PITCH_INTERVAL_SEC=str(args.pitch_interval),
               SIM_START_DELAY_MIN=str(args.start_delay), SIM_APP_STATUS_CHECK_INTERVAL=args.status_check)

    log(f'sim 스택 재생성: {args.name} force={args.force} seed={args.seed} pitch={args.pitch_interval}s delay={args.start_delay}m statusCheck={args.status_check}')
    sh(['docker', 'compose', '--profile', 'sim', 'down', '--remove-orphans'], env=env)
    up = ['docker', 'compose', '--profile', 'sim', 'up', '-d', '--force-recreate'] + ([] if args.no_build else ['--build'])
    sh(up, env=env)

    # 가상 서버의 경기 생성 로그
    def sim_created():
        m = re.search(r'가상 경기 생성: (.*)', sh(['docker', 'logs', container('statsapi-sim')], check=False))
        return m.group(1) if m else None
    created = wait_until('가상 서버 경기 생성', sim_created, 300)
    report['simCreated'] = created
    log('가상 서버: ' + created)

    # 1) 일정 등록
    def registered():
        rows = sql(f'SELECT id, match_status, scheduled_started_time, home_team_id, visit_team_id FROM matches WHERE game_pk={GAME_PK}')
        return rows[0] if rows else None
    row = wait_until('앱 일정 등록', registered, 600)
    match_id, status0, scheduled = int(row[0]), row[1], parse_dt(row[2])
    team_ids = {r[0]: int(r[1]) for r in sql('SELECT id, external_id FROM team_master')}
    checks.check(1, '일정 조회로 경기 등록', status0 == 'SCHEDULED' and team_ids.get(row[3]) == 121 and team_ids.get(row[4]) == 143,
                 f'matchId={match_id}, status={status0}, 시작={scheduled.isoformat()}, 홈={team_ids.get(row[3])}, 원정={team_ids.get(row[4])}', '앱')
    now = datetime.now(timezone.utc)
    if now >= scheduled:
        checks.check(1, '베팅 창(등록 ~ 시작) 확보', False, f'등록 시점에 이미 시작 시각 경과 ({now.isoformat()})', '설계(빠른 설정)')
    report['bettingWindowSec'] = (scheduled - now).total_seconds()

    # 웹소켓 구독 (시작 전 연결)
    listener = StompListener(match_id, jwt_for(1))
    listener.start()
    checks.check('ws', '웹소켓 구독 연결', listener.connected.wait(30), listener.error or 'CONNECTED + SUBSCRIBE', '앱')

    # 베팅 (SCHEDULED 구간)
    status, body = http('POST', APP + '/api/bets', {'matchId': match_id, 'betSide': 'HOME', 'amount': 1000})
    checks.check(4, 'Authorization 없이 /api/bets -> 401', status == 401, f'{status} {body}', '앱')
    placed = []
    bet_log = []
    for member, side, amount, expect in PRE_START_BETS:
        status, body = http('POST', APP + '/api/bets', {'matchId': match_id, 'betSide': side, 'amount': amount}, jwt_for(member))
        got = 'OK' if status == 200 else (status, body.get('errorCode') if isinstance(body, dict) else body)
        bet_log.append({'member': member, 'side': side, 'amount': amount, 'expect': expect, 'got': got})
        checks.check(4, f'베팅 sim-{member} {side} {amount}', got == expect, f'기대={expect}, 실제={got}', '앱')
        if status == 200:
            placed.append((member, side, amount))
            exp_remain = START_BALANCE[member] - amount
            checks.check(4, f'베팅 응답 잔액 sim-{member}', body.get('coinRemain') == exp_remain, f'기대={exp_remain}, 실제={body.get("coinRemain")}', '앱')
    report['bets'] = bet_log

    # 시작 시각 직후, LIVE 감지 전 베팅 -> BET_CLOSED
    wait_until('시작 시각 경과', lambda: datetime.now(timezone.utc) >= scheduled + timedelta(seconds=2), 900, 0.5)
    db_status = sql(f'SELECT match_status FROM matches WHERE id={match_id}')[0][0]
    member, side, amount, expect = LATE_BET
    status, body = http('POST', APP + '/api/bets', {'matchId': match_id, 'betSide': side, 'amount': amount}, jwt_for(member))
    got = 'OK' if status == 200 else (status, body.get('errorCode') if isinstance(body, dict) else body)
    checks.check(4, '시작 직후·LIVE 감지 전 베팅 거절', got == expect and db_status == 'SCHEDULED',
                 f'기대={expect}, 실제={got}, 요청 시 DB 상태={db_status}', '앱' if db_status == 'SCHEDULED' else '설계(감지 시점)')
    if status == 200:
        placed.append((member, side, amount))

    # LIVE 전환
    t_live = wait_until('LIVE 전환', lambda: sql(f"SELECT 1 FROM matches WHERE id={match_id} AND match_status IN ('LIVE','FINAL')") and time.time(), 300, 1)
    lag = t_live - scheduled.timestamp()
    report['liveDetectLagSec'] = round(lag, 1)
    checks.check(1, '시작 시각 이후 LIVE 전환', 0 <= lag <= 75, f'시작 후 {lag:.1f}초에 감지 (상태 폴링 60초 + 여유 15초 이내)', '앱')

    # FINAL + 정산 완료 대기
    def settled():
        st = sql(f'SELECT match_status FROM matches WHERE id={match_id}')[0][0]
        pending = sql(f"SELECT COUNT(*) FROM bet WHERE match_id={match_id} AND status IN ('PENDING','ERROR')")[0][0]
        return st == 'FINAL' and pending == '0' and time.time()
    t_final = wait_until('FINAL + 정산', settled, 3600, 5)
    time.sleep(3)
    listener.stop = True

    # 가상 서버 FINAL 응답 (가상 서버 타임라인)
    _, pbp = http('GET', f'{SIM}/v1/game/{GAME_PK}/playByPlay')
    _, ls = http('GET', f'{SIM}/v1/game/{GAME_PK}/linescore')
    sim_at_bats = len(pbp['allPlays'])
    sim_home, sim_away = ls['teams']['home']['runs'], ls['teams']['away']['runs']
    sim_win = 'HOME' if sim_home > sim_away else 'VISIT' if sim_away > sim_home else 'NONE'
    sim_end = max(datetime.strptime(p['about']['endTime'], '%Y-%m-%dT%H:%M:%S.%fZ').replace(tzinfo=timezone.utc) for p in pbp['allPlays'])
    report['finalDetectLagSec'] = round(t_final - sim_end.timestamp(), 1)

    # DB 경기 결과
    m = sql(f'SELECT match_status, home_team_score, visit_team_score, win_side FROM matches WHERE id={match_id}')[0]
    db_home, db_away, db_win = int(m[1]), int(m[2]), m[3]
    checks.check(3, 'DB 최종 점수 = 가상 서버 최종 점수', (db_home, db_away, db_win) == (sim_home, sim_away, sim_win),
                 f'DB={db_home}:{db_away} {db_win}, 가상 서버={sim_home}:{sim_away} {sim_win}', '앱')
    default_game = args.seed == 42
    if default_game:
        exp = SEED_TABLE[args.force]
        checks.check(3, '설계 5장 시드 표(독립 기대값)', (db_win, db_home, db_away) == exp[:3],
                     f'기대={exp[0]} {exp[1]}:{exp[2]}, DB={db_win} {db_home}:{db_away}', '가상 서버')
        if exp[3] is not None:
            checks.check(2, '설계 5장 시드 표 타석 수', sim_at_bats == exp[3], f'기대={exp[3]}, 가상 서버={sim_at_bats}', '가상 서버')
    if args.force != 'RANDOM':
        checks.check(5, f'SIM_FORCE_RESULT={args.force} 결과', db_win == args.force, f'DB win_side={db_win}', '가상 서버')

    # 2) 타석 저장
    n_log = int(sql(f'SELECT COUNT(*) FROM match_play_log WHERE match_id={match_id}')[0][0])
    idx = [int(r[0]) for r in sql(f'SELECT at_bat_index FROM match_play_log WHERE match_id={match_id} ORDER BY at_bat_index')]
    n_events = int(sql(f'SELECT COUNT(*) FROM play_event e JOIN match_play_log l ON e.match_play_log_id=l.id WHERE l.match_id={match_id}')[0][0])
    checks.check(2, '저장 타석 수 = 가상 서버 타석 수', n_log == sim_at_bats, f'DB={n_log}, 가상 서버={sim_at_bats}', '앱')
    checks.check(2, '타석 index 누락/중복 없음', idx == list(range(sim_at_bats)),
                 f'누락={sorted(set(range(sim_at_bats)) - set(idx))[:20]}, 중복={len(idx) - len(set(idx))}', '앱')
    checks.check(2, '저장 투구 수 = 타석 수 x 4', n_events == sim_at_bats * PITCHES_PER_AT_BAT, f'DB={n_events}, 기대={sim_at_bats * PITCHES_PER_AT_BAT}', '앱')

    # 3) 정산
    exp = expected_settlement(placed, db_win)
    report['expectedSettlement'] = exp
    srow = sql(f'SELECT win_side, odds, win_amount, total_amount FROM bet_settlement WHERE match_id={match_id}')
    if db_win == 'NONE':
        checks.check(3, '무승부 -> bet_settlement 없음(환불)', not srow, f'rows={srow}', '앱')
    else:
        ok = bool(srow) and srow[0][0] == db_win and int(srow[0][1].replace('.', '')) == exp['odds4'] \
            and int(srow[0][2]) == exp['win'] and int(srow[0][3]) == exp['total']
        checks.check(3, 'bet_settlement (배율 4자리 버림 정수 비교)', ok,
                     f'DB={srow}, 기대 odds={exp["odds4"] / 10000:.4f}(정수 {exp["odds4"]}) w={exp["win"]} t={exp["total"]}', '앱')
    bets = {int(r[0]): (r[1], int(r[2])) for r in sql(f'SELECT member_id, status, id FROM bet WHERE match_id={match_id}')}
    for member, e in exp['bets'].items():
        got = bets.get(member, (None,))[0]
        checks.check(3, f'Bet 상태 sim-{member}', got == e['status'], f'기대={e["status"]}, 실제={got}', '앱')
    tx = sql(f'SELECT t.member_id, t.point_reason, t.amount, t.bet_id FROM coin_transaction t WHERE t.bet_id IS NOT NULL')
    for member, e in exp['bets'].items():
        bet_id = bets[member][1]
        mine = [r for r in tx if int(r[3]) == bet_id]
        placed_amt = next(a for mm, _, a in placed if mm == member)
        rewards = [int(r[2]) for r in mine if r[1] == 'BET_REWARD']
        refunds = [int(r[2]) for r in mine if r[1] == 'BET_REFUND']
        spent = [int(r[2]) for r in mine if r[1] == 'BET_PLACED']
        ok = spent == [-placed_amt] and rewards == ([e['reward']] if e['reward'] else []) and refunds == ([e['refund']] if e['refund'] else [])
        checks.check(3, f'coin_transaction sim-{member}', ok, f'PLACED={spent}, REWARD={rewards}(기대 {e["reward"]}), REFUND={refunds}(기대 {e["refund"]})', '앱')

    # 회원별 최종 잔액 = 시작 잔액 - 베팅액 + 지급액/환불액
    balances = {int(r[0]): int(r[1]) for r in sql('SELECT id, coin_remain FROM members')}
    expected_balance = {}
    for member, start in START_BALANCE.items():
        bet_amt = sum(a for mm, _, a in placed if mm == member)
        e = exp['bets'].get(member, {'reward': 0, 'refund': 0})
        expected_balance[member] = start - bet_amt + e['reward'] + e['refund']
        checks.check(3, f'최종 잔액 sim-{member}', balances.get(member) == expected_balance[member],
                     f'기대={expected_balance[member]}, DB={balances.get(member)}', '앱')

    # 4) 불변식
    inv = sql('SELECT m.id, m.coin_remain, COALESCE(SUM(t.amount),0) FROM members m LEFT JOIN coin_transaction t ON t.member_id=m.id GROUP BY m.id, m.coin_remain HAVING m.coin_remain <> COALESCE(SUM(t.amount),0)')
    checks.check(4, '불변식: 회원 잔액 = coin_transaction 합계', not inv, f'위반={inv}', '앱')
    inv = sql("SELECT COUNT(*) FROM bet b JOIN matches m ON b.match_id=m.id WHERE m.match_status IN ('FINAL','CANCELED') AND b.status='PENDING'")
    checks.check(4, '불변식: 종료 경기에 PENDING 0건', inv[0][0] == '0', f'PENDING={inv[0][0]}', '앱')
    inv = sql("SELECT b.id, (SELECT COUNT(*) FROM coin_transaction t WHERE t.bet_id=b.id AND t.point_reason='BET_PLACED') c FROM bet b HAVING c <> 1")
    checks.check(4, '불변식: Bet마다 BET_PLACED 1건', not inv, f'위반={inv}', '앱')
    inv = sql("SELECT b.id, (SELECT COUNT(*) FROM coin_transaction t WHERE t.bet_id=b.id AND t.point_reason='BET_REWARD') c FROM bet b WHERE b.status='WON' HAVING c <> 1")
    checks.check(4, '불변식: WON이면 BET_REWARD 1건', not inv, f'위반={inv}', '앱')

    # 웹소켓 전송 (타석 건너뜀 분석)
    ws_idx = sorted({i for _, i, _ in listener.messages if i is not None})
    report['websocket'] = {'messages': len(listener.messages), 'distinctAtBats': len(ws_idx), 'atBats': sim_at_bats,
                           'missingAtBats': sorted(set(range(sim_at_bats)) - set(ws_idx)), 'error': listener.error}
    log(f'웹소켓: 메시지 {len(listener.messages)}건, 전송된 타석 {len(ws_idx)}/{sim_at_bats}')

    report['outcome'] = {   # 재현성 비교 대상 (시각/자동 생성 ID 제외)
        'score': [db_home, db_away], 'winSide': db_win, 'atBats': n_log, 'pitches': n_events,
        'odds4': exp['odds4'], 'payouts': {str(m): exp['bets'][m]['reward'] + exp['bets'][m]['refund'] for m in exp['bets']},
        'dbPayouts': {str(int(r[0])): int(r[1]) for r in sql("SELECT member_id, SUM(amount) FROM coin_transaction WHERE point_reason IN ('BET_REWARD','BET_REFUND') GROUP BY member_id")},
        'balances': {str(k): v for k, v in sorted(balances.items())},
    }
    report['checks'] = checks.items
    report['pass'] = all(c['pass'] for c in checks.items)
    out = os.path.join(os.path.dirname(__file__), 'results', args.name + '.json')
    with open(out, 'w') as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    log(f'결과: {"PASS" if report["pass"] else "FAIL"} ({sum(c["pass"] for c in checks.items)}/{len(checks.items)}) -> {out}')
    return 0 if report['pass'] else 1


if __name__ == '__main__':
    sys.exit(main())
