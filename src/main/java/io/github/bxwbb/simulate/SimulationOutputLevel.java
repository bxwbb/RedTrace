package io.github.bxwbb.simulate;

/** 模拟输出日志级别；时间戳背景按级别区分。 */
public enum SimulationOutputLevel {
    INFO(0x1565C0, 0xFFFFFF),
    WARNING(0xF9E2AF, 0x1E1E2E),
    ERROR(0xB71C1C, 0xFFFFFF);

    private final int backgroundColor;
    private final int foregroundColor;

    SimulationOutputLevel(int backgroundColor, int foregroundColor) {
        this.backgroundColor = backgroundColor;
        this.foregroundColor = foregroundColor;
    }

    public int backgroundColor() {
        return backgroundColor;
    }

    public int foregroundColor() {
        return foregroundColor;
    }
}
