package com.mlbbroadcast.mission;

import com.mlbbroadcast.mission.dto.MissionClaimResponse;
import com.mlbbroadcast.mission.dto.MissionResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

//인증 필요 (SecurityConfig.PROTECTED_PATHS). 회원은 토큰의 memberId, 지급액은 Mission에서만 결정 (요청 본문을 받지 않음)
@RestController
@RequestMapping("/api/missions")
@RequiredArgsConstructor
public class MissionController {
    private final MissionService missionService;

    @GetMapping
    public ResponseEntity<List<MissionResponse>> getMissions(@AuthenticationPrincipal Long memberId){
        return ResponseEntity.ok(missionService.getMissions(memberId));
    }

    @PostMapping("/{code}/claim")
    public ResponseEntity<MissionClaimResponse> claim(@AuthenticationPrincipal Long memberId, @PathVariable String code){
        return ResponseEntity.ok(missionService.claim(memberId, code));
    }
}
