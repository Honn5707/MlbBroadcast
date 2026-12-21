package com.statsapisim.game;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

//SIM_SCENARIO별 동작 설정 (설계 5장)
//CANCELED: 경기 시작 + cancelAfter 부터 Postponed 응답
//FAULT: 구간(window)마다 대상 API에 faultType 오류를 주입
public record ScenarioPlan(Scenario scenario, Duration cancelAfter, FaultType faultType, List<Window> windows) {

    public enum FaultType {
        HTTP_5XX, TIMEOUT, BROKEN_JSON, MISSING_SCORE, MISSING_STATUS, MISSING_PLAYS
    }

    //LIVE: feed/live(경기 상태, 점수), PLAY_BY_PLAY: 타석
    public enum FaultTarget { LIVE, PLAY_BY_PLAY }

    //경기 시작 기준 [start, start + duration). duration 0 = 끝나지 않음
    public record Window(FaultTarget target, Duration start, Duration duration) {
        public boolean contains(Duration sinceStart){
            return sinceStart.compareTo(start) >= 0
                    && (duration.isZero() || sinceStart.compareTo(start.plus(duration)) < 0);
        }
    }

    public static final List<String> KEYS = List.of("SIM_CANCEL_AFTER_SEC", "SIM_FAULT_TYPE", "SIM_FAULT_TARGET",
            "SIM_FAULT_START_SEC", "SIM_FAULT_DURATION_SEC");

    public ScenarioPlan {
        windows = List.copyOf(windows);
    }

    public static ScenarioPlan normal(){
        return new ScenarioPlan(Scenario.NORMAL, Duration.ZERO, null, List.of());
    }

    //TARGET/START/DURATION은 쉼표로 여러 구간 지정 가능 (개수가 같아야 함)
    public static ScenarioPlan fromEnv(Scenario scenario, Map<String, String> env){
        for(String key : KEYS){
            boolean allowed = scenario == Scenario.CANCELED ? key.startsWith("SIM_CANCEL") : scenario == Scenario.FAULT && key.startsWith("SIM_FAULT");
            if(has(env, key) && !allowed)
                throw new IllegalArgumentException(key + "는 SIM_SCENARIO=" + scenario + "에서 사용할 수 없습니다");
        }
        return switch (scenario){
            case NORMAL -> normal();
            case CANCELED -> new ScenarioPlan(scenario, has(env, "SIM_CANCEL_AFTER_SEC")
                    ? seconds("SIM_CANCEL_AFTER_SEC", env.get("SIM_CANCEL_AFTER_SEC")) : Duration.ZERO, null, List.of());
            case FAULT -> fault(env);
        };
    }

    private static ScenarioPlan fault(Map<String, String> env){
        for(String key : KEYS) if(key.startsWith("SIM_FAULT") && !has(env, key))
            throw new IllegalArgumentException("SIM_SCENARIO=FAULT에는 " + key + "가 필요합니다");
        FaultType type = enumValue("SIM_FAULT_TYPE", FaultType.class, env.get("SIM_FAULT_TYPE"));
        String[] targets = env.get("SIM_FAULT_TARGET").split(",", -1);
        String[] starts = env.get("SIM_FAULT_START_SEC").split(",", -1);
        String[] durations = env.get("SIM_FAULT_DURATION_SEC").split(",", -1);
        if(targets.length != starts.length || starts.length != durations.length)
            throw new IllegalArgumentException("SIM_FAULT_TARGET / START_SEC / DURATION_SEC의 개수가 다릅니다");
        Set<FaultTarget> supported = switch (type){
            case HTTP_5XX, TIMEOUT, BROKEN_JSON -> Set.of(FaultTarget.values());
            case MISSING_SCORE, MISSING_STATUS -> Set.of(FaultTarget.LIVE);
            case MISSING_PLAYS -> Set.of(FaultTarget.PLAY_BY_PLAY);
        };
        List<Window> windows = new ArrayList<>();
        for(int i = 0; i < targets.length; i++){
            FaultTarget target = enumValue("SIM_FAULT_TARGET", FaultTarget.class, targets[i]);
            if(!supported.contains(target)) throw new IllegalArgumentException(type + "은 " + target + "에 적용할 수 없습니다");
            windows.add(new Window(target, seconds("SIM_FAULT_START_SEC", starts[i]), seconds("SIM_FAULT_DURATION_SEC", durations[i])));
        }
        return new ScenarioPlan(Scenario.FAULT, Duration.ZERO, type, windows);
    }

    //현재 시각에 대상 API가 고장 구간인지
    public boolean isFaulty(FaultTarget target, Duration sinceStart){
        return windows.stream().anyMatch(w -> w.target() == target && w.contains(sinceStart));
    }

    private static boolean has(Map<String, String> env, String key){
        String value = env.get(key);
        return value != null && !value.isBlank();
    }

    private static Duration seconds(String key, String value){
        try {
            long seconds = Long.parseLong(value.trim());
            if(seconds < 0) throw new IllegalArgumentException(key + "는 0 이상이어야 합니다: " + value);
            return Duration.ofSeconds(seconds);
        } catch (NumberFormatException e){
            throw new IllegalArgumentException(key + " 값이 정수가 아닙니다: " + value, e);
        }
    }

    private static <E extends Enum<E>> E enumValue(String key, Class<E> type, String value){
        try {
            return Enum.valueOf(type, value.trim());
        } catch (IllegalArgumentException e){
            throw new IllegalArgumentException(key + " 값은 " + Arrays.toString(type.getEnumConstants()) + " 중 하나여야 합니다: " + value, e);
        }
    }
}
