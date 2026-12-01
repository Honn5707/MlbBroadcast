package org.example.mlbbroadcast.match;

import com.mlbbroadcast.configuration.DefaultProperties;
import com.mlbbroadcast.external.mlbStatus.MlbApiClient;
import com.mlbbroadcast.external.mlbStatus.dto.defenseLocation.Defense;
import com.mlbbroadcast.external.mlbStatus.dto.defenseLocation.DefenseLocationResponse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

//회귀: linescore 응답의 수비 위치는 defense 객체 아래에 있다 (최상위로 매핑하면 전부 null이 되던 결함)
//실제 MlbApiClient + RestClient 메시지 변환기 경로로 파싱한다
class DefenseLocationResponseParsingTest {

    static final String BASE_URL = "https://statsapi.test/api";
    static final String DEFENSE_FIELDS = "defense,catcher,first,second,third,shortstop,left,right,center,id";
    static final int GAME_PK = 823570;

    @ParameterizedTest
    @ValueSource(strings = {
            //statsapi-sim 녹화본 (fields 없이 받은 전체 linescore)
            "statsapi-sim/src/main/resources/recorded/linescore.json",
            //앱의 defense-location-fields로 실제 MLB API를 호출한 응답
            "statsapi-sim/docs/evidence/linescore-defense-823570.json"
    })
    void linescore의_defense_아래_수비_위치를_파싱한다(String responseFile) throws IOException {
        DefenseLocationResponse response = getDefenseLineUp(Files.readString(Path.of(responseFile)));

        //기대값: 녹화 경기(823570) 종료 시점 수비 팀(PHI)의 linescore.defense 값
        Defense defense = response.defense();
        assertThat(defense).isNotNull();
        assertThat(defense.catcher().id()).isEqualTo(592663);
        assertThat(defense.first().id()).isEqualTo(664761);
        assertThat(defense.second().id()).isEqualTo(650333);
        assertThat(defense.third().id()).isEqualTo(681082);
        assertThat(defense.shortstop().id()).isEqualTo(607208);
        assertThat(defense.left().id()).isEqualTo(669016);
        assertThat(defense.center().id()).isEqualTo(702222);
        assertThat(defense.right().id()).isEqualTo(656537);
    }

    private DefenseLocationResponse getDefenseLineUp(String body){
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(BASE_URL + "/v1/game/" + GAME_PK + "/linescore?fields=" + DEFENSE_FIELDS))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        DefaultProperties properties = new DefaultProperties();
        properties.setMlbApiUrl(BASE_URL);
        properties.getPlayInfo().setDefenseLocationFields(DEFENSE_FIELDS);

        DefenseLocationResponse response = new MlbApiClient(builder, properties).getDefenseLineUp(GAME_PK);
        server.verify();
        return response;
    }
}
