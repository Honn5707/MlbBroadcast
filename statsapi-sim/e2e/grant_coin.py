#!/usr/bin/env python3
"""sim DB 회원에게 임시 코인 지급 (신규 회원은 0코인으로 시작하므로 베팅 검증용)

사용 (프로젝트 루트에서, sim 스택 실행 중):
  python3 -I statsapi-sim/e2e/grant_coin.py                       # 회원 목록과 잔액
  python3 -I statsapi-sim/e2e/grant_coin.py --id 10 5000          # 회원 10에게 5000코인
  python3 -I statsapi-sim/e2e/grant_coin.py --nickname slugger 5000

- compose의 mysql-sim 서비스에만 접속하므로 운영 DB(mysql)에는 지급할 수 없음
- 잔액과 CHARGE 기록을 한 트랜잭션에서 함께 변경 (잔액 = coin_transaction 합계 유지)
- sim DB는 메모리에만 있어 스택을 다시 시작하면 가입한 회원과 지급한 코인이 모두 사라짐
"""
import argparse, os, re, subprocess, sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
MAX_AMOUNT = 1_000_000


def sql(query):
    r = subprocess.run(['docker', 'compose', '--profile', 'sim', 'exec', '-T', 'mysql-sim', 'mysql', '-usim', '-psim',
                        '--default-character-set=utf8mb4', '-N', '-B', 'simmlbbroadcast'],
                       input=query, cwd=ROOT, capture_output=True, text=True)
    if r.returncode != 0:
        errors = [line for line in r.stderr.splitlines() if 'Using a password' not in line]
        sys.exit('sim DB 실행 실패 (sim 스택이 떠 있는지 확인): ' + '\n'.join(errors))
    return [line.split('\t') for line in r.stdout.splitlines()]


def main():
    ap = argparse.ArgumentParser(description='sim DB 회원에게 임시 코인 지급. 인자 없이 실행하면 회원 목록 출력')
    target = ap.add_mutually_exclusive_group()
    target.add_argument('--id', type=int, help='회원 id')
    target.add_argument('--nickname', help='회원 닉네임')
    ap.add_argument('amount', nargs='?', type=int, help=f'지급할 코인 (1 ~ {MAX_AMOUNT})')
    args = ap.parse_args()

    if args.id is None and args.nickname is None:
        if args.amount is not None:
            ap.error('--id 또는 --nickname으로 회원을 지정해야 합니다')
        rows = sql('SELECT id, nickname, coin_remain FROM members ORDER BY id;')
        print('id\t닉네임\t잔액')
        for row in rows:
            print('\t'.join(row))
        return
    if args.amount is None or not 1 <= args.amount <= MAX_AMOUNT:
        ap.error(f'지급할 코인은 1 ~ {MAX_AMOUNT}이어야 합니다')
    if args.nickname is not None and not re.fullmatch(r'[가-힣a-zA-Z0-9-]+', args.nickname):
        ap.error('닉네임은 한글, 영문, 숫자, -만 사용할 수 있습니다')

    where = f'id = {args.id}' if args.id is not None else f"nickname = '{args.nickname}'"
    found = sql(f'SELECT id FROM members WHERE {where};')
    if not found:
        sys.exit(f'회원을 찾을 수 없습니다: {where}')
    member_id = int(found[0][0])

    # 앱과 같은 회원 행 락. 중간에 실패하면 접속이 끊기며 모두 롤백됨
    rows = sql(f"""
        START TRANSACTION;
        SELECT coin_remain FROM members WHERE id = {member_id} FOR UPDATE;
        INSERT INTO coin_transaction (member_id, point_reason, amount, created_at, bet_id)
        VALUES ({member_id}, 'CHARGE', {args.amount}, UTC_TIMESTAMP(6), NULL);
        UPDATE members SET coin_remain = coin_remain + {args.amount} WHERE id = {member_id};
        SELECT coin_remain FROM members WHERE id = {member_id};
        COMMIT;
    """)
    print(f'회원 {member_id}: {rows[0][0]} -> {rows[1][0]} (+{args.amount})')


if __name__ == '__main__':
    main()
