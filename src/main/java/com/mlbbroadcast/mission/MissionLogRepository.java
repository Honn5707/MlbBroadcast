package com.mlbbroadcast.mission;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MissionLogRepository extends JpaRepository<MissionLog, Long> {

    boolean existsByMemberIdAndMissionIdAndPeriodKey(Long memberId, Long missionId, String periodKey);
}
