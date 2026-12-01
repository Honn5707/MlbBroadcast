package com.statsapisim.roster;

import com.statsapisim.response.Templates;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class RosterTest {

    static final Path SEED = Path.of("seed/03_master_seed.sql");

    @Test
    void enum의_모든_선수와_팀_ID가_seed_SQL에_있고_소속_팀이_맞다() throws IOException {
        String sql = Files.readString(SEED);
        //team_master: (id, division, external_id, ...)
        Map<Integer, Integer> teamInternalId = new HashMap<>();
        Matcher team = Pattern.compile("INSERT INTO `team_master` \\([^)]*\\) VALUES \\((\\d+),'[^']*',(\\d+),").matcher(sql);
        while(team.find()) teamInternalId.put(Integer.parseInt(team.group(2)), Integer.parseInt(team.group(1)));
        //player_master: (id, external_id, jersey_number, name, position, team_id)
        Map<Integer, Integer> playerTeam = new HashMap<>();
        Matcher player = Pattern.compile("INSERT INTO `player_master` \\([^)]*\\) VALUES \\(\\d+,(\\d+),.*,(\\d+)\\);").matcher(sql);
        while(player.find()) playerTeam.put(Integer.parseInt(player.group(1)), Integer.parseInt(player.group(2)));
        assertThat(teamInternalId).hasSize(30);
        assertThat(playerTeam).hasSize(1160);

        for(SimTeam simTeam : SimTeam.values()){
            assertThat(teamInternalId).as("TeamMaster " + simTeam.id()).containsKey(simTeam.id());
            for(SimPlayer p : simTeam.players()){
                assertThat(playerTeam).as("PlayerMaster " + p.id()).containsKey(p.id());
                assertThat(playerTeam.get(p.id())).as("소속 팀 " + p.id()).isEqualTo(teamInternalId.get(simTeam.id()));
            }
        }
    }

    @Test
    void 홈과_원정_선수_ID와_숫자_이름은_겹치지_않는다() {
        Set<Integer> away = SimTeam.AWAY.players().stream().map(SimPlayer::id).collect(Collectors.toSet());
        Set<Integer> home = SimTeam.HOME.players().stream().map(SimPlayer::id).collect(Collectors.toSet());
        assertThat(away).hasSize(10).doesNotContainAnyElementsOf(home);
        assertThat(home).hasSize(10);
        Set<Integer> numbers = new HashSet<>();
        for(SimTeam t : SimTeam.values()) for(SimPlayer p : t.players()) numbers.add(p.number());
        assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20);
        assertThat(SimTeam.AWAY.id()).isNotEqualTo(SimTeam.HOME.id());
    }

    @Test
    void 팀마다_타순_9명과_투수_1명이고_수비_8개_포지션과_DH가_하나씩() {
        for(SimTeam team : SimTeam.values()){
            assertThat(team.lineup()).hasSize(9);
            assertThat(team.lineup().stream().map(SimPlayer::battingSlot)).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
            assertThat(team.players().stream().map(SimPlayer::position)).containsExactlyInAnyOrder(Position.values());
        }
    }

    @Test
    void Position_값은_녹화본_position_객체와_같다() {
        JsonNode box = new Templates(JsonMapper.builder().build()).boxscore();
        Map<String, JsonNode> recorded = new HashMap<>();
        for(String side : new String[]{"away", "home"}){
            for(JsonNode p : box.at("/teams/" + side + "/players")) recorded.put(p.at("/position/abbreviation").asString(), p.get("position"));
        }
        for(Position position : Position.values()){
            JsonNode node = recorded.get(position.abbreviation());
            assertThat(node).as(position.abbreviation()).isNotNull();
            assertThat(node.get("code").asString()).isEqualTo(position.code());
            assertThat(node.get("name").asString()).isEqualTo(position.positionName());
            assertThat(node.get("type").asString()).isEqualTo(position.type());
        }
    }
}
