package com.statsapisim.response;

import com.statsapisim.game.GameSimulator;
import com.statsapisim.game.SimulatedGame;
import com.statsapisim.roster.SimPlayer;
import com.statsapisim.roster.SimTeam;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

//잔존 값 검사 (C-13): 생성 응답 어디에도 녹화 경기 gamePk(823570)와, 녹화본 선수 중 enum에 없는 선수 ID가 없어야 함
class ResidualValueTest {

    static final int RECORDED_GAME_PK = 823570;

    //녹화본에 등장하는 선수 ID: gameData.players / boxscore players 키 + playByPlay matchup
    static Set<Integer> recordedPlayerIds(){
        Set<Integer> ids = new HashSet<>();
        Fixtures.TEMPLATES.live().at("/gameData/players").propertyNames().forEach(k -> ids.add(Integer.parseInt(k.substring(2))));
        for(String side : List.of("away", "home")){
            Fixtures.TEMPLATES.boxscore().at("/teams/" + side + "/players").propertyNames().forEach(k -> ids.add(Integer.parseInt(k.substring(2))));
        }
        for(JsonNode play : Fixtures.TEMPLATES.playByPlay().get("allPlays")){
            ids.add(play.at("/matchup/batter/id").asInt());
            ids.add(play.at("/matchup/pitcher/id").asInt());
        }
        return ids;
    }

    static Set<Integer> enumIds(){
        Set<Integer> ids = new HashSet<>();
        for(SimTeam team : SimTeam.values()) for(SimPlayer player : team.players()) ids.add(player.id());
        return ids;
    }

    @ParameterizedTest
    @ValueSource(longs = {42, 44, 78})
    void 녹화_경기_gamePk와_enum에_없는_선수_ID가_남아있지_않다(long seed) {
        Set<Integer> forbidden = recordedPlayerIds();
        forbidden.removeAll(enumIds());
        assertThat(forbidden).as("검사 대상 녹화 선수 ID").hasSizeGreaterThan(20);
        forbidden.add(RECORDED_GAME_PK);

        SimulatedGame game = GameSimulator.simulate(Fixtures.config().withSeed(seed));
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, game);
        LocalDate date = LocalDate.parse("2026-12-01");

        for(Instant instant : List.of(Fixtures.START.minusSeconds(1), Fixtures.START, Fixtures.pitch(game.totalPitches() / 2),
                Fixtures.pitch(game.totalPitches()))){
            clock.now = instant;
            GameView view = responses.view();
            Map<String, JsonNode> all = Map.of(
                    "schedule", responses.schedule(view, date),
                    "playByPlay", responses.playByPlay(view),
                    "boxscore", responses.boxscore(view),
                    "linescore", responses.linescore(view),
                    "live", responses.live(view));
            all.forEach((name, node) -> {
                List<String> found = new ArrayList<>();
                scan(node, "$", forbidden, found);
                assertThat(found).as(name + " @ " + instant).isEmpty();
            });
        }
    }

    //숫자 값, 문자열(링크/slug 포함), 객체 키(ID123)에서 금지 값 탐색
    static void scan(JsonNode node, String path, Set<Integer> forbidden, List<String> found){
        if(node.isObject()){
            for(Map.Entry<String, JsonNode> e : node.properties()){
                String key = e.getKey();
                if(key.startsWith("ID") && key.length() > 2 && key.substring(2).chars().allMatch(Character::isDigit)
                        && forbidden.contains(Integer.parseInt(key.substring(2)))) found.add(path + "." + key + " (키)");
                scan(e.getValue(), path + "." + key, forbidden, found);
            }
        } else if(node.isArray()){
            for(int i = 0; i < node.size(); i++) scan(node.get(i), path + "[" + i + "]", forbidden, found);
        } else if(node.isIntegralNumber()){
            if(forbidden.contains(node.asInt())) found.add(path + " = " + node.asInt());
        } else if(node.isString()){
            String text = node.asString();
            for(Integer id : forbidden){
                String s = String.valueOf(id);
                int at = text.indexOf(s);
                //앞뒤가 숫자가 아닌 위치에서만 (다른 숫자의 일부는 제외)
                while(at >= 0){
                    boolean left = at == 0 || !Character.isDigit(text.charAt(at - 1));
                    boolean right = at + s.length() == text.length() || !Character.isDigit(text.charAt(at + s.length()));
                    if(left && right){ found.add(path + " = \"" + text + "\""); break; }
                    at = text.indexOf(s, at + 1);
                }
            }
        }
    }

    //대조군: 검사기가 녹화본 원본에서는 금지 값을 찾아내야 함 (검사기가 동작하는지 확인)
    @org.junit.jupiter.api.Test
    void 검사기는_녹화본_원본의_잔존_값을_찾아낸다() {
        Set<Integer> forbidden = recordedPlayerIds();
        forbidden.removeAll(enumIds());
        forbidden.add(RECORDED_GAME_PK);
        for(JsonNode template : List.of(Fixtures.TEMPLATES.live(), Fixtures.TEMPLATES.playByPlay(), Fixtures.TEMPLATES.boxscore(), Fixtures.TEMPLATES.linescore())){
            List<String> found = new ArrayList<>();
            scan(template, "$", forbidden, found);
            assertThat(found).isNotEmpty();
        }
    }
}
