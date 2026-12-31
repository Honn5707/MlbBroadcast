-- 타석 설명(MLB API 문장)은 비디오 판독 문구가 붙으면 255자를 넘어 저장이 실패함 (2026 시즌 실제 경기의 약 5%)
alter table match_play_log modify column result_description text;
