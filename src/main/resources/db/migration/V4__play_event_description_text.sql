-- 이벤트 설명(MLB API 문장)도 타석 설명(V3)과 같은 외부 문장이라 길이를 제한하지 않음. 255자를 넘으면 그 타석부터 저장이 실패함
alter table play_event modify column description text;
