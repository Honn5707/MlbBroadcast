-- 미션 시스템 (docs/design/Mission/MissionSystemDesign.md)

-- 1) point_reason의 CHECK 제거. 예전 ddl-auto=update가 만든 DB에만 있음
--    사유 5개만 허용해 MISSION_REWARD 저장이 실패하고, CHECK가 참조하는 컬럼은 이름을 바꿀 수 없음
SET @ddl = (SELECT IF(COUNT(*) = 0, 'DO 0',
                      CONCAT('ALTER TABLE coin_transaction ', GROUP_CONCAT(CONCAT('DROP CHECK `', c.CONSTRAINT_NAME, '`') SEPARATOR ', ')))
            FROM information_schema.TABLE_CONSTRAINTS t
            JOIN information_schema.CHECK_CONSTRAINTS c ON c.CONSTRAINT_SCHEMA = t.CONSTRAINT_SCHEMA AND c.CONSTRAINT_NAME = t.CONSTRAINT_NAME
            WHERE t.TABLE_SCHEMA = DATABASE() AND t.TABLE_NAME = 'coin_transaction' AND c.CHECK_CLAUSE LIKE '%point_reason%');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 재화 이름을 코인으로 통일. (bet_id, 사유) UNIQUE는 바뀐 컬럼을 그대로 따라감
alter table coin_transaction rename column point_reason to coin_reason;

-- 3) 미션 지급 기록. 미션 지급은 bet_id가 NULL이라 (bet_id, 사유) UNIQUE로 중복을 막지 못함
alter table coin_transaction
    add column mission_log_id bigint,
    add constraint uk_coin_transaction_mission_log unique (mission_log_id);

create table mission (
    id             bigint       not null auto_increment,
    code           varchar(32)  not null,
    name           varchar(255) not null,
    type           varchar(16)  not null,
    condition_desc varchar(255) not null,
    reward_coin    integer      not null,
    is_active      bit          not null,
    created_at     datetime(6)  not null,
    primary key (id),
    constraint uk_mission_code unique (code)
) engine=InnoDB;

create table mission_log (
    id         bigint      not null auto_increment,
    mission_id bigint      not null,
    member_id  bigint      not null,
    period_key varchar(16) not null,
    cleared_at datetime(6) not null,
    primary key (id),
    constraint uk_mission_log_member_mission_period unique (member_id, mission_id, period_key)
) engine=InnoDB;

-- 4) 초기 미션. _utf8mb4: sim의 MySQL 초기화 스크립트는 접속 문자셋이 latin1이라 지정하지 않으면 한글이 깨짐
insert into mission (code, name, type, condition_desc, reward_coin, is_active, created_at) values
    ('SIGN_UP', _utf8mb4'회원가입', 'ACHIEVEMENT', _utf8mb4'가입한 회원, 회원당 1번', 1000, 1, utc_timestamp(6)),
    ('ATTENDANCE', _utf8mb4'출석체크', 'DAILY', _utf8mb4'로그인 후 하루 1번 (매일 0시 초기화)', 200, 1, utc_timestamp(6));
