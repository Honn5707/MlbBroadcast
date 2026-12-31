package org.example.mlbbroadcast.mission;

import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.configuration.GlobalExceptionHandler;
import com.mlbbroadcast.mission.MissionController;
import com.mlbbroadcast.mission.MissionService;
import com.mlbbroadcast.mission.MissionType;
import com.mlbbroadcast.mission.dto.MissionClaimResponse;
import com.mlbbroadcast.mission.dto.MissionResponse;
import com.mlbbroadcast.security.JwtAccessDeniedHandler;
import com.mlbbroadcast.security.JwtAuthenticationEntryPoint;
import com.mlbbroadcast.security.JwtAuthenticator;
import com.mlbbroadcast.security.SecurityConfig;
import com.mlbbroadcast.security.SecurityErrorResponseWriter;
import com.mlbbroadcast.util.TokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {
        SecurityConfig.class, JwtAuthenticator.class, JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class, SecurityErrorResponseWriter.class,
        GlobalExceptionHandler.class, MissionController.class})
class MissionApiTest {
    @Autowired MockMvc mockMvc;
    @MockitoBean TokenProvider tokenProvider;
    @MockitoBean MissionService missionService;

    @BeforeEach
    void login() {
        when(tokenProvider.validateToken("valid")).thenReturn(7L);
    }

    @Test
    @DisplayName("토큰이 없으면 목록과 수령 모두 401")
    void noToken() throws Exception {
        mockMvc.perform(get("/api/missions")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/missions/ATTENDANCE/claim")).andExpect(status().isUnauthorized());
        verifyNoInteractions(missionService);
    }

    @Test
    @DisplayName("목록: 미션 정보와 현재 기간의 수령 여부")
    void list() throws Exception {
        when(missionService.getMissions(7L)).thenReturn(List.of(new MissionResponse("ATTENDANCE", "출석체크", MissionType.DAILY, "설명", 200, true)));

        mockMvc.perform(get("/api/missions").header("Authorization", "Bearer valid"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("ATTENDANCE"))
                .andExpect(jsonPath("$[0].type").value("DAILY"))
                .andExpect(jsonPath("$[0].rewardCoin").value(200))
                .andExpect(jsonPath("$[0].claimed").value(true));
    }

    @Test
    @DisplayName("수령: 회원은 토큰에서만 읽고, 본문의 회원 ID와 금액은 무시한다")
    void claimIgnoresBody() throws Exception {
        when(missionService.claim(7L, "ATTENDANCE")).thenReturn(new MissionClaimResponse("ATTENDANCE", 200, 1200));

        mockMvc.perform(post("/api/missions/ATTENDANCE/claim").header("Authorization", "Bearer valid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"memberId\": 1, \"rewardCoin\": 999999}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("ATTENDANCE"))
                .andExpect(jsonPath("$.rewardCoin").value(200))
                .andExpect(jsonPath("$.coinRemain").value(1200));
        verify(missionService).claim(7L, "ATTENDANCE");
    }

    @Test
    @DisplayName("없는 미션은 404 MISSION_NOT_FOUND, 이미 받았으면 409 MISSION_ALREADY_CLAIMED")
    void errors() throws Exception {
        when(missionService.claim(7L, "NOPE")).thenThrow(new BusinessException(ErrorCode.MISSION_NOT_FOUND));
        when(missionService.claim(7L, "SIGN_UP")).thenThrow(new BusinessException(ErrorCode.MISSION_ALREADY_CLAIMED));

        mockMvc.perform(post("/api/missions/NOPE/claim").header("Authorization", "Bearer valid"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("MISSION_NOT_FOUND"));
        mockMvc.perform(post("/api/missions/SIGN_UP/claim").header("Authorization", "Bearer valid"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("MISSION_ALREADY_CLAIMED"));
    }
}
