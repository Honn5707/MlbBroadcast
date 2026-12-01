#!/usr/bin/env python3
"""sim 서버(app-sim)용 JWT 발급 (sim 전용 서명 키 사용. 운영 서버에서는 서명 검증 실패)

사용 (프로젝트 루트에서):
  python3 -I statsapi-sim/e2e/sim_token.py            # 회원 1 토큰
  python3 -I statsapi-sim/e2e/sim_token.py 3          # 회원 3 토큰
  python3 -I statsapi-sim/e2e/sim_token.py 1 2 9      # 여러 회원
  python3 -I statsapi-sim/e2e/sim_token.py --all      # 시드 회원 1~9 전부
  python3 -I statsapi-sim/e2e/sim_token.py 1 --hours 24 --curl   # 유효 시간 지정 + curl 예시 출력

- 회원 id는 sim DB 시드 회원(statsapi-sim/seed/04_sim_members.sql, 1~9) 기준
- 서명 키는 docker-compose.yml app-sim의 JWT_SECRET을 읽음 (앱 TokenProvider와 같은 HMAC, sub = 회원 id)
- 출력은 토큰만 한 줄씩이라 셸에서 바로 사용 가능:  TOKEN=$(python3 -I statsapi-sim/e2e/sim_token.py 1)
"""
import argparse, base64, hashlib, hmac, json, os, re, sys, time

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
COMPOSE = os.path.join(ROOT, 'docker-compose.yml')
SEED_MEMBERS = list(range(1, 10))


def sim_jwt_secret():
    """docker-compose.yml의 app-sim 서비스 블록에서 JWT_SECRET 값을 읽음"""
    with open(COMPOSE, encoding='utf-8') as f:
        text = f.read()
    block = re.search(r'^  app-sim:\n(.*?)(?=^  \S)', text, re.S | re.M)
    if not block:
        sys.exit('docker-compose.yml에서 app-sim 서비스를 찾지 못했습니다')
    m = re.search(r'^\s+JWT_SECRET:\s*["\']?([^"\'\n#]+?)["\']?\s*$', block.group(1), re.M)
    if not m:
        sys.exit('app-sim에 JWT_SECRET이 없습니다 (sim 전용 키가 설정되어야 합니다)')
    secret = m.group(1).strip()
    if secret.startswith('${'):
        sys.exit('app-sim JWT_SECRET이 환경변수 참조입니다. sim 전용 고정 값이어야 합니다: ' + secret)
    if len(secret) < 32:
        sys.exit(f'JWT_SECRET이 HS256에 짧습니다({len(secret)}자). 32자 이상이어야 합니다')
    return secret


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b'=').decode()


def token(member_id, secret, hours):
    now = int(time.time())
    header = b64url(json.dumps({'alg': 'HS256', 'typ': 'JWT'}, separators=(',', ':')).encode())
    payload = b64url(json.dumps({'sub': str(member_id), 'iat': now, 'exp': now + int(hours * 3600)}, separators=(',', ':')).encode())
    signature = hmac.new(secret.encode(), f'{header}.{payload}'.encode(), hashlib.sha256).digest()
    return f'{header}.{payload}.{b64url(signature)}'


def main():
    ap = argparse.ArgumentParser(description='sim 서버(app-sim)용 JWT 발급')
    ap.add_argument('members', nargs='*', type=int, help='회원 id (기본 1)')
    ap.add_argument('--all', action='store_true', help='시드 회원 1~9 전부')
    ap.add_argument('--hours', type=float, default=3, help='유효 시간(시간, 기본 3)')
    ap.add_argument('--curl', action='store_true', help='토큰과 함께 curl 사용 예시 출력')
    args = ap.parse_args()

    members = SEED_MEMBERS if args.all else (args.members or [1])
    unknown = [m for m in members if m not in SEED_MEMBERS]
    if unknown:
        print(f'주의: {unknown}는 시드 회원(1~9)이 아닙니다. sim DB에 없으면 인증 후 MEMBER_NOT_FOUND가 납니다', file=sys.stderr)

    secret = sim_jwt_secret()
    multiple = len(members) > 1
    for m in members:
        t = token(m, secret, args.hours)
        print(f'{m}\t{t}' if multiple else t)
        if args.curl:
            print(f'  curl -H "Authorization: Bearer {t}" http://localhost:8090/api/me', file=sys.stderr)
            print(f'  curl -X POST -H "Authorization: Bearer {t}" -H "Content-Type: application/json" '
                  f'-d \'{{"matchId":1,"betSide":"HOME","amount":1000}}\' http://localhost:8090/api/bets', file=sys.stderr)


if __name__ == '__main__':
    main()
