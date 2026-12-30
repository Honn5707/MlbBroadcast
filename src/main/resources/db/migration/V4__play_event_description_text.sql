-- 이벤트 설명(MLB API 문장)도 타석 설명(V3)과 같은 외부 문장이라 길이를 제한하지 않음. 255자를 넘으면 그 타석부터 저장이 실패함
-- 운영 DB는 ddl-auto=update가 기존 컬럼 타입을 바꾸지 않으므로 db/manual/2026-12-30_play_event_description_text.sql로 직접 적용
alter table play_event modify column description text;
