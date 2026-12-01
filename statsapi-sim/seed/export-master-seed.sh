#!/usr/bin/env sh
# 메인 DB(compose mysql 서비스)의 team_master / player_master 데이터를 sim 시드 SQL로 추출
# 사용: 프로젝트 루트에서 `docker compose --profile main up -d mysql` 후 ./statsapi-sim/seed/export-master-seed.sh
# 스키마는 db/migration(V1, V2)이 mysql-sim 초기화에서 먼저 생성하므로 데이터만 추출한다 (--no-create-info)
set -eu

OUT="$(cd "$(dirname "$0")" && pwd)/03_master_seed.sql"
CONTAINER="${MAIN_MYSQL_CONTAINER:-mlbbroadcast-mysql-1}"

{
  echo "-- 메인 DB에서 추출한 마스터 데이터 (생성: $(date -u +%Y-%m-%dT%H:%M:%SZ))"
  echo "-- 재생성: statsapi-sim/seed/export-master-seed.sh"
  docker exec "$CONTAINER" sh -c 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" \
      --no-create-info --complete-insert --skip-extended-insert --skip-comments \
      --skip-add-locks --skip-disable-keys --skip-triggers --set-gtid-purged=OFF \
      mlbbroadcast team_master player_master' 2>/dev/null
} > "$OUT"

echo "작성 완료: $OUT"
grep -c "^INSERT INTO \`team_master\`" "$OUT" | sed 's/^/team_master rows: /'
grep -c "^INSERT INTO \`player_master\`" "$OUT" | sed 's/^/player_master rows: /'
