-- sim 전용 테스트 회원 (mysql-sim 초기화에서만 실행, 운영 DB에는 마운트되지 않음)
-- 잔액 불변식(coin_remain = coin_transaction 합계)을 지키기 위해 시작 잔액과 같은 CHARGE 기록을 함께 넣음
-- 토큰: statsapi-sim/e2e 스크립트가 sim 전용 JWT_SECRET(docker-compose.yml app-sim)으로 sub=회원 id 토큰을 발급
INSERT INTO members (id, provider_id, provider_type, nickname, created_at, coin_remain) VALUES
 (1, 'sim-member-1', 'GOOGLE', 'sim-1', '2026-12-01 00:00:00.000000', 10000),
 (2, 'sim-member-2', 'GOOGLE', 'sim-2', '2026-12-01 00:00:00.000000', 10000),
 (3, 'sim-member-3', 'GOOGLE', 'sim-3', '2026-12-01 00:00:00.000000', 5000),
 (4, 'sim-member-4', 'GOOGLE', 'sim-4', '2026-12-01 00:00:00.000000', 3000),
 (5, 'sim-member-5', 'GOOGLE', 'sim-5', '2026-12-01 00:00:00.000000', 500),
 (6, 'sim-member-6', 'GOOGLE', 'sim-6', '2026-12-01 00:00:00.000000', 20000),
 (7, 'sim-member-7', 'GOOGLE', 'sim-7', '2026-12-01 00:00:00.000000', 1000),
 (8, 'sim-member-8', 'GOOGLE', 'sim-8', '2026-12-01 00:00:00.000000', 10000),
 (9, 'sim-member-9', 'GOOGLE', 'sim-9', '2026-12-01 00:00:00.000000', 10000);

INSERT INTO coin_transaction (member_id, point_reason, amount, created_at, bet_id) VALUES
 (1, 'CHARGE', 10000, '2026-12-01 00:00:00.000000', NULL),
 (2, 'CHARGE', 10000, '2026-12-01 00:00:00.000000', NULL),
 (3, 'CHARGE', 5000,  '2026-12-01 00:00:00.000000', NULL),
 (4, 'CHARGE', 3000,  '2026-12-01 00:00:00.000000', NULL),
 (5, 'CHARGE', 500,   '2026-12-01 00:00:00.000000', NULL),
 (6, 'CHARGE', 20000, '2026-12-01 00:00:00.000000', NULL),
 (7, 'CHARGE', 1000,  '2026-12-01 00:00:00.000000', NULL),
 (8, 'CHARGE', 10000, '2026-12-01 00:00:00.000000', NULL),
 (9, 'CHARGE', 10000, '2026-12-01 00:00:00.000000', NULL);
