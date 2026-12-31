package com.mlbbroadcast.mission;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

//미션 수령 기록. UNIQUE(member_id, mission_id, period_key): 한 기간에 한 번만 수령
@Entity
@Table(name = "mission_log",
        uniqueConstraints = @UniqueConstraint(name = "uk_mission_log_member_mission_period", columnNames = {"member_id", "mission_id", "period_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MissionLog {
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    private Long id;

    @Column(name = "mission_id", nullable = false)
    private Long missionId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "period_key", nullable = false, length = 16)
    private String periodKey;

    //UTC
    @Column(name = "cleared_at", nullable = false)
    private LocalDateTime clearedAt;

    @Builder
    public MissionLog(Long missionId, Long memberId, String periodKey, LocalDateTime clearedAt) {
        this.missionId = missionId;
        this.memberId = memberId;
        this.periodKey = periodKey;
        this.clearedAt = clearedAt;
    }
}
