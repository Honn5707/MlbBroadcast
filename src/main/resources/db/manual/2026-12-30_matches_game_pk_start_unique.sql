-- 운영 DB 수동 적용 (V5__matches_game_pk_start_unique.sql과 같은 내용). 기존 데이터는 유지되고, 여러 번 실행해도 안전함
-- 적용하지 않으면 연기되어 다시 열리는 경기를 저장할 수 없음 (uk_matches_game_pk 중복 오류)

-- 1) 새 UNIQUE 추가 (앱이 ddl-auto=update로 이미 만들었으면 건너뜀)
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'matches' AND INDEX_NAME = 'uk_matches_game_pk_start') = 0,
    'ALTER TABLE matches ADD CONSTRAINT uk_matches_game_pk_start UNIQUE (game_pk, scheduled_started_time)',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 기존 game_pk 단독 UNIQUE 제거
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'matches' AND INDEX_NAME = 'uk_matches_game_pk') > 0,
    'ALTER TABLE matches DROP INDEX uk_matches_game_pk',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 확인: uk_matches_game_pk_start만 2행(game_pk, scheduled_started_time) 출력
SELECT INDEX_NAME, COLUMN_NAME FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'matches' AND INDEX_NAME LIKE 'uk_matches_game_pk%' ORDER BY INDEX_NAME, SEQ_IN_INDEX;
