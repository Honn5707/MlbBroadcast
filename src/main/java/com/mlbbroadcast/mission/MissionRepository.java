package com.mlbbroadcast.mission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MissionRepository extends JpaRepository<Mission, Long> {

    Optional<Mission> findByCodeAndActiveTrue(String code);

    List<Mission> findByActiveTrueOrderById();
}
