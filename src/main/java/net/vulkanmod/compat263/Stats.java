package net.vulkanmod.compat263;

/**
 * 轻量帧统计：每 N 帧打一行，回答“时间到底花在翻译层的哪一段”。
 *
 * 参照 Vulky 的 FrameProfiler（emu / gpuWait / acquire / other 四段），
 * 我们只测自己能动的那两段：
 *   push  = 描述符翻译（分配 / 更新 / 绑定）
 *   begin = dynamic rendering → beginRenderPass 的翻译（含 framebuffer 查表）
 * 剩余时间 = 帧总时间 - push - begin，属于 MC 自己的区块构建与命令录制。
 *
 * 开销：每次 nanoTime 约 20~30ns；push 每帧几百次 → 每帧 ~10µs，可忽略。
 * 只在累积到 N 帧时格式化一次字符串，热路径零分配。
 */
public final class Stats {

    private static final int REPORT_EVERY = 300;

    private static long lastSubmit = 0L;
    private static long frames = 0L;
    private static long frameNanos = 0L;
    private static long worstFrame = 0L;

    private static long pushNanos = 0L;
    private static long pushCount = 0L;
    private static long allocCount = 0L;

    private static long beginNanos = 0L;
    private static long beginCount = 0L;
    private static long rpBegins = 0L;

    private Stats() {
    }

    /** 每帧（每次队列提交）调用一次 */
    public static void onSubmit() {
        long now = System.nanoTime();
        if (lastSubmit != 0L) {
            long d = now - lastSubmit;
            frameNanos += d;
            frames++;
            if (d > worstFrame) {
                worstFrame = d;
            }
        }
        lastSubmit = now;
        if (frames > 0 && frames % REPORT_EVERY == 0) {
            report();
        }
    }

    public static void pushNanos(long d) {
        pushNanos += d;
        pushCount++;
    }

    public static void setAllocated() {
        allocCount++;
    }

    public static void beginNanos(long d) {
        beginNanos += d;
        beginCount++;
    }

    public static void rpBegin() {
        rpBegins++;
    }

    private static void report() {
        double avgMs = frameNanos / 1.0e6 / frames;
        double pushMs = pushNanos / 1.0e6 / frames;
        double beginMs = beginNanos / 1.0e6 / frames;
        double otherMs = avgMs - pushMs - beginMs;
        double fps = avgMs > 0.0 ? 1000.0 / avgMs : 0.0;
        CompatConfig.log(String.format(
                java.util.Locale.ROOT,
                "stats %.1f fps | avg %.1fms = push %.2fms + begin %.2fms + other %.2fms | "
                        + "push %d/f (alloc %d) | begin %d/f (rp %d) | worst %.0fms",
                fps, avgMs, pushMs, beginMs, otherMs,
                pushCount / frames, allocCount / frames,
                beginCount / frames, rpBegins / frames,
                worstFrame / 1.0e6));
        frameNanos = 0L;
        worstFrame = 0L;
        frames = 0L;
        pushNanos = 0L;
        pushCount = 0L;
        allocCount = 0L;
        beginNanos = 0L;
        beginCount = 0L;
        rpBegins = 0L;
    }
}