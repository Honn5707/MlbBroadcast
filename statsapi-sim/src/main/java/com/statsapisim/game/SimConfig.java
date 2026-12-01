package com.statsapisim.game;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

//설계 5장 설정 변수
public record SimConfig(
        Duration startDelay,
        Duration pitchInterval,
        int pitchesPerAtBat,
        double outRate,
        double hitRate,
        double hrRate,
        int minInnings,
        int maxInnings,
        long seed,
        Scenario scenario,
        ForceResult forceResult
) {
    public static final long DEFAULT_SEED = 42L;

    //마지막 투구 전까지 볼 3 + 스트라이크 2 = 5구가 타석을 끝내지 않고 던질 수 있는 최대치
    static final int MAX_PITCHES_PER_AT_BAT = 3 + 2 + 1;
    private static final double RATE_TOLERANCE = 1e-9;

    public SimConfig {
        Objects.requireNonNull(startDelay, "startDelay");
        Objects.requireNonNull(pitchInterval, "pitchInterval");
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(forceResult, "forceResult");
        if(startDelay.isNegative()) throw new IllegalArgumentException("SIM_START_DELAY_MIN은 0 이상이어야 합니다");
        if(pitchInterval.isZero() || pitchInterval.isNegative()) throw new IllegalArgumentException("SIM_PITCH_INTERVAL_SEC는 0보다 커야 합니다");
        if(pitchesPerAtBat < 1 || pitchesPerAtBat > MAX_PITCHES_PER_AT_BAT)
            throw new IllegalArgumentException("SIM_PITCHES_PER_AT_BAT는 1~" + MAX_PITCHES_PER_AT_BAT + " 이어야 합니다 (볼 ≤ 3, 스트라이크 ≤ 2): " + pitchesPerAtBat);
        if(outRate <= 0 || hitRate < 0 || hrRate < 0)
            throw new IllegalArgumentException("타석 결과 확률은 음수일 수 없고 아웃 확률은 0보다 커야 합니다");
        if(Math.abs(outRate + hitRate + hrRate - 1.0) > RATE_TOLERANCE)
            throw new IllegalArgumentException("SIM_OUT_RATE + SIM_HIT_RATE + SIM_HR_RATE 는 1.0 이어야 합니다: " + (outRate + hitRate + hrRate));
        if(minInnings < 1 || maxInnings < minInnings)
            throw new IllegalArgumentException("이닝 설정이 올바르지 않습니다: min=" + minInnings + ", max=" + maxInnings);
    }

    public SimConfig withSeed(long newSeed){
        return new SimConfig(startDelay, pitchInterval, pitchesPerAtBat, outRate, hitRate, hrRate,
                minInnings, maxInnings, newSeed, scenario, forceResult);
    }

    public static SimConfig defaults(){
        return fromEnv(Map.of());
    }

    //환경변수(SIM_*)에서 읽고, 없으면 설계 5장 기본값
    public static SimConfig fromEnv(Map<String, String> env){
        return new SimConfig(
                Duration.ofMinutes(longValue(env, "SIM_START_DELAY_MIN", 5)),
                Duration.ofSeconds(longValue(env, "SIM_PITCH_INTERVAL_SEC", 2)),
                (int) longValue(env, "SIM_PITCHES_PER_AT_BAT", 4),
                doubleValue(env, "SIM_OUT_RATE", 0.80),
                doubleValue(env, "SIM_HIT_RATE", 0.18),
                doubleValue(env, "SIM_HR_RATE", 0.02),
                (int) longValue(env, "SIM_MIN_INNINGS", 9),
                (int) longValue(env, "SIM_MAX_INNINGS", 13),
                longValue(env, "SIM_SEED", DEFAULT_SEED),
                enumValue(env, "SIM_SCENARIO", Scenario.class, Scenario.NORMAL),
                enumValue(env, "SIM_FORCE_RESULT", ForceResult.class, ForceResult.RANDOM)
        );
    }

    private static <E extends Enum<E>> E enumValue(Map<String, String> env, String key, Class<E> type, E defaultValue){
        String value = stringValue(env, key, null);
        if(value == null) return defaultValue;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e){
            throw new IllegalArgumentException(key + " 값은 " + java.util.Arrays.toString(type.getEnumConstants()) + " 중 하나여야 합니다: " + value, e);
        }
    }

    private static String stringValue(Map<String, String> env, String key, String defaultValue){
        String value = env.get(key);
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }

    private static long longValue(Map<String, String> env, String key, long defaultValue){
        String value = stringValue(env, key, null);
        if(value == null) return defaultValue;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e){
            throw new IllegalArgumentException(key + " 값이 정수가 아닙니다: " + value, e);
        }
    }

    private static double doubleValue(Map<String, String> env, String key, double defaultValue){
        String value = stringValue(env, key, null);
        if(value == null) return defaultValue;
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e){
            throw new IllegalArgumentException(key + " 값이 숫자가 아닙니다: " + value, e);
        }
    }
}
