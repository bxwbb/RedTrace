package io.github.bxwbb.simulate;

/** 模拟世界时间：[时:分:秒#刻]，每秒 20 刻。 */
public record SimulationTimestamp(long hour, long minute, long second, int tick) {
    public static final SimulationTimestamp ZERO = new SimulationTimestamp(0, 0, 0, 0);

    public SimulationTimestamp {
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59
                || second < 0 || second > 59 || tick < 0 || tick > 19) {
            throw new IllegalArgumentException("无效的模拟时间");
        }
    }

    public static SimulationTimestamp fromGameTicks(long gameTicks) {
        long safeTicks = Math.max(0, gameTicks);
        long totalSeconds = safeTicks / 20;
        int subSecondTick = (int) (safeTicks % 20);
        long totalMinutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        long minutes = totalMinutes % 60;
        long hours = (totalMinutes / 60) % 24;
        return new SimulationTimestamp(hours, minutes, seconds, subSecondTick);
    }

    @Override
    public String toString() {
        return hour + ":" + minute + ":" + second + "#" + tick;
    }
}
