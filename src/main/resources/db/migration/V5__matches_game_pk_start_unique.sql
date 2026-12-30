-- 연기된 경기는 CANCELED로 남기고, 다시 열리는 경기를 같은 game_pk의 새 행으로 저장 -> game_pk 단독 UNIQUE를 (game_pk, 시작 시각)으로 변경
-- 운영 DB는 ddl-auto=update가 기존 UNIQUE를 지우지 않으므로 db/manual/2026-12-30_matches_game_pk_start_unique.sql로 직접 적용
alter table matches add constraint uk_matches_game_pk_start unique (game_pk, scheduled_started_time);
alter table matches drop index uk_matches_game_pk;
