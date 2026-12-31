-- 연기된 경기는 CANCELED로 남기고, 다시 열리는 경기를 같은 game_pk의 새 행으로 저장 -> game_pk 단독 UNIQUE를 (game_pk, 시작 시각)으로 변경
-- Flyway 도입 전의 앱(ddl-auto=update)이나 수동 SQL이 일부를 이미 적용했을 수 있어, 있는지 확인하고 실행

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
