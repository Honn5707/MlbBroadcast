-- 운영 DB 수동 적용 (V3__result_description_text.sql과 같은 내용). 기존 데이터는 유지됨
-- 컬럼 타입 변경 중에는 match_play_log 쓰기가 막히므로 경기가 없는 시간에 실행할 것
ALTER TABLE match_play_log MODIFY COLUMN result_description TEXT;

-- 확인: DATA_TYPE = text
SELECT DATA_TYPE FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'match_play_log' AND COLUMN_NAME = 'result_description';
