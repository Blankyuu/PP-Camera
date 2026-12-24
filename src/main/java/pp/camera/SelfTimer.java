package pp.camera;

/** One-shot delayed shutter on the client thread. No scheduling or image allocation.
 * Call frame once per rendered frame while armed. Handle explicit cancellation first.
 * IDLE leaves normal shooting to the caller. WAIT consumes all shutter presses.
 * FIRE consumes the pending job and requires a fresh output/budget check.
 */
final class SelfTimer {
    enum Action { IDLE, WAIT, FIRE, CANCEL }

    private static final long SECOND = 1_000_000_000L;
    private int delay, width, height;
    private Object world;
    private long start, last;

    int delay() { return delay; }
    boolean running() { return world != null; }

    void cycle() {
        if(!running()) select(nextDelay());
    }
    void select(int seconds) {
        if (running()) throw new IllegalStateException();
        delay=seconds;
    }
    int nextDelay() {
        return switch (delay) {
            case 0 -> 3;
            case 3 -> 5;
            case 5 -> 10;
            default -> 0;
        };
    }

    void cancel() {
        world = null;
        delay = 0;
    }

    int seconds(long now) {
        if (!running()) return 0;
        long elapsed = now - start;
        return elapsed < 0 ? 0 : (int) Math.max(0, delay - elapsed / SECOND);
    }

    Action frame(boolean pressed, long now, Object level, int w, int h,
                 boolean usable, boolean mainSingle) {
        if (delay == 0 || (!running() && !pressed)) return Action.IDLE;
        if (!usable || !mainSingle || level == null || w <= 0 || h <= 0 || (long) w*h > 16_000_000)
            return finish(Action.CANCEL);
        if (!running()) {
            world = level;
            width = w;
            height = h;
            start = last = now;
            return Action.WAIT;
        }

        // nanoTime has an arbitrary origin and can wrap. Compare differences.
        // Missed more than two seconds of monitoring or at least one full
        // second late: do not surprise the player with a stale exposure.
        long gap = now - last, elapsed = now - start;
        if (level != world || w != width || h != height ||
            gap < 0 || gap > 2 * SECOND || elapsed < 0 || elapsed >= (delay + 1) * SECOND)
            return finish(Action.CANCEL);
        last = now;
        return elapsed >= delay * SECOND ? finish(Action.FIRE) : Action.WAIT;
    }

    private Action finish(Action result) {
        cancel();
        return result;
    }
}
