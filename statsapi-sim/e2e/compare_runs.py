#!/usr/bin/env python3
"""재현성 비교: 같은 SIM_SEED/SIM_FORCE_RESULT 두 실행 결과의 점수, 타석 수, 지급액, 잔액만 비교 (시각/자동 생성 ID 제외)
사용: python3 -I statsapi-sim/e2e/compare_runs.py results/a.json results/b.json
"""
import json, sys

KEYS = ['score', 'winSide', 'atBats', 'pitches', 'odds4', 'payouts', 'dbPayouts', 'balances']
a, b = (json.load(open(p)) for p in sys.argv[1:3])
for side in (a, b):
    assert side['config']['seed'] == a['config']['seed'] and side['config']['force'] == a['config']['force'], '설정이 다름'
diff = {k: (a['outcome'][k], b['outcome'][k]) for k in KEYS if a['outcome'][k] != b['outcome'][k]}
print(json.dumps({'same': not diff, 'compared': KEYS, 'diff': diff}, ensure_ascii=False, indent=2))
sys.exit(0 if not diff else 1)
