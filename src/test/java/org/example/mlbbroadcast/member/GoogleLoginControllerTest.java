package org.example.mlbbroadcast.member;

import com.mlbbroadcast.configuration.GlobalExceptionHandler;
import com.mlbbroadcast.configuration.OauthProperties;
import com.mlbbroadcast.member.GoogleLoginController;
import com.mlbbroadcast.member.GoogleOauthClient;
import com.mlbbroadcast.member.MemberService;
import com.mlbbroadcast.member.dto.TotalLoginResponse;
import com.mlbbroadcast.security.JwtAccessDeniedHandler;
import com.mlbbroadcast.security.JwtAuthenticationEntryPoint;
import com.mlbbroadcast.security.JwtAuthenticator;
import com.mlbbroadcast.security.SecurityConfig;
import com.mlbbroadcast.security.SecurityErrorResponseWriter;
import com.mlbbroadcast.util.TokenProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

//실제 SecurityFilterChain을 포함해 로그인 시작/복귀를 검증
@WebMvcTest
@ContextConfiguration(classes = {
        SecurityConfig.class, JwtAuthenticator.class, JwtAuthenticationEntryPoint.class,
        JwtAccessDeniedHandler.class, SecurityErrorResponseWriter.class, GlobalExceptionHandler.class,
        GoogleLoginController.class, GoogleOauthClient.class, OauthProperties.class})
class GoogleLoginControllerTest {
    private static final String CONSOLE_PATH = "/login/oauth2/code/google";
    private static final String REDIRECT_URI = "http://localhost:8080" + CONSOLE_PATH;

    @Autowired
    MockMvc mockMvc;
    @Autowired
    OauthProperties oauthProperties;
    @MockitoBean
    MemberService memberService;
    @MockitoBean
    RestClient googleRestClient;
    @MockitoBean
    TokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        oauthProperties.setGoogleOauthId("client-id");
        oauthProperties.setGoogleRedirectUri(REDIRECT_URI);
    }

    private MockHttpServletResponse start() throws Exception {
        return mockMvc.perform(get("/api/auth/google/start")).andExpect(status().isFound()).andReturn().getResponse();
    }

    private static Map<String, String> query(MockHttpServletResponse response) {
        return UriComponentsBuilder.fromUriString(response.getRedirectedUrl()).build().getQueryParams().toSingleValueMap();
    }

    private static MockHttpServletRequestBuilder callback(String path, String savedState, String verifier) {
        MockHttpServletRequestBuilder request = get(path);
        if (savedState != null) request.cookie(new Cookie("oauth_state", savedState));
        if (verifier != null) request.cookie(new Cookie("oauth_verifier", verifier));
        return request;
    }

    private void expectRejected(ResultActions result, String errorCode) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(errorCode))
                .andExpect(cookie().maxAge("oauth_state", 0))
                .andExpect(cookie().maxAge("oauth_verifier", 0));
        verify(memberService, never()).googleAuth(any(), any());
    }

    @Test
    @DisplayName("시작: 구글로 이동시키고, 주소의 state = 쿠키, code_challenge = 쿠키 verifier의 SHA-256")
    void startRedirect() throws Exception {
        MockHttpServletResponse response = start();
        String verifier = response.getCookie("oauth_verifier").getValue();
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));

        assertThat(response.getRedirectedUrl()).startsWith("https://accounts.google.com/o/oauth2/v2/auth?").doesNotContain(verifier);
        assertThat(query(response))
                .containsEntry("client_id", "client-id")
                .containsEntry("redirect_uri", "http%3A%2F%2Flocalhost%3A8080%2Flogin%2Foauth2%2Fcode%2Fgoogle")
                .containsEntry("response_type", "code")
                .containsEntry("scope", "openid")
                .containsEntry("state", response.getCookie("oauth_state").getValue())
                .containsEntry("code_challenge", challenge)
                .containsEntry("code_challenge_method", "S256");
    }

    @Test
    @DisplayName("시작: 쿠키는 HttpOnly, SameSite=Lax, 5분이고 http 환경에서는 Secure가 없다")
    void startCookies() throws Exception {
        assertThat(start().getHeaders("Set-Cookie")).hasSize(2).allSatisfy(header ->
                assertThat(header).contains("HttpOnly", "SameSite=Lax", "Max-Age=300", "Path=/").doesNotContain("Secure"));
    }

    @Test
    @DisplayName("시작: 복귀 주소가 https면 쿠키에 Secure가 붙는다")
    void secureCookieOnHttps() throws Exception {
        oauthProperties.setGoogleRedirectUri("https://example.com" + CONSOLE_PATH);
        assertThat(start().getHeaders("Set-Cookie")).hasSize(2).allSatisfy(header -> assertThat(header).contains("Secure"));
    }

    @Test
    @DisplayName("시작: 호출할 때마다 state와 verifier가 다르다 (32바이트 = 43자)")
    void valuesAreRandom() throws Exception {
        MockHttpServletResponse first = start();
        MockHttpServletResponse second = start();
        for (String name : new String[]{"oauth_state", "oauth_verifier"}) {
            assertThat(first.getCookie(name).getValue()).hasSize(43).isNotEqualTo(second.getCookie(name).getValue());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {CONSOLE_PATH, "/api/auth/google/callback"})
    @DisplayName("복귀: 시작에서 받은 쿠키와 state가 일치하면 로그인하고 쿠키를 지운다")
    void success(String path) throws Exception {
        MockHttpServletResponse started = start();
        String verifier = started.getCookie("oauth_verifier").getValue();
        when(memberService.googleAuth("code-1", verifier)).thenReturn(new TotalLoginResponse(true, null, "signUp:abc"));

        mockMvc.perform(get(path).param("code", "code-1").param("state", query(started).get("state")).cookie(started.getCookies()))
                .andExpect(status().isOk())
                .andExpect(cookie().maxAge("oauth_state", 0))
                .andExpect(cookie().maxAge("oauth_verifier", 0));
        verify(memberService).googleAuth("code-1", verifier);
    }

    @Test
    @DisplayName("공격: 우리 서버가 발급한 공격자의 state라도 피해자 쿠키와 다르면 거절한다")
    void attackerIssuedState() throws Exception {
        String attackerState = query(start()).get("state");
        MockHttpServletResponse victim = start();

        expectRejected(mockMvc.perform(get(CONSOLE_PATH).param("code", "attacker-code").param("state", attackerState)
                .cookie(victim.getCookies())), "OAUTH_STATE_MISMATCH");
    }

    @Test
    @DisplayName("복귀: state 쿠키, verifier 쿠키, 주소의 state 중 하나라도 없으면 거절한다")
    void missingValues() throws Exception {
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, null, "v").param("code", "c").param("state", "s")), "OAUTH_STATE_MISMATCH");
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, "s", null).param("code", "c").param("state", "s")), "OAUTH_STATE_MISMATCH");
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, "s", "v").param("code", "c")), "OAUTH_STATE_MISMATCH");
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, "", "v").param("code", "c").param("state", "")), "OAUTH_STATE_MISMATCH");
    }

    @Test
    @DisplayName("복귀: 사용자가 구글 화면에서 취소하면 OAUTH_CANCELED")
    void canceled() throws Exception {
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, "s", "v").param("error", "access_denied").param("state", "s")), "OAUTH_CANCELED");
    }

    @Test
    @DisplayName("복귀: state는 맞지만 code가 없으면 INVALID_REQUEST")
    void missingCode() throws Exception {
        expectRejected(mockMvc.perform(callback(CONSOLE_PATH, "s", "v").param("state", "s")), "INVALID_REQUEST");
    }
}
