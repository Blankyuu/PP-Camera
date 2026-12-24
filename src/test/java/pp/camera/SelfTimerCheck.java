package pp.camera;

import static pp.camera.SelfTimer.Action.*;

final class SelfTimerCheck {
    private static final long S = 1_000_000_000L;
    private static final Object LEVEL = new String("world");
    private static final int W = 854, H = 480;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private static SelfTimer.Action frame(SelfTimer t, long now, boolean press) {
        return t.frame(press, now, LEVEL, W, H, true, true);
    }

    private static SelfTimer pending() {
        SelfTimer t = new SelfTimer();
        t.cycle();
        check(frame(t, 0, true) == WAIT && t.running(), "start");
        check(frame(t, S, false) == WAIT && frame(t, 2*S, false) == WAIT, "ticks");
        return t;
    }

    private static void off(SelfTimer t) {
        check(!t.running() && t.delay() == 0 && t.seconds(0) == 0, "clear selection and job");
        check(frame(t, 15*S, false) == IDLE, "no retry");
    }

    private static void interrupted(Object level, int w, int h, boolean usable, boolean mainSingle) {
        SelfTimer t = pending();
        check(t.frame(true, 3*S, level, w, h, usable, mainSingle) == CANCEL, "cancel wins deadline");
        off(t);
        t.cycle();
        check(t.frame(true, 4*S, level, w, h, usable, mainSingle) == CANCEL, "reject invalid start");
        off(t);
    }

    static void run() {
        SelfTimer t = new SelfTimer();
        off(t);
        check(frame(t, 0, true) == IDLE, "normal shutter stays immediate");
        for (int delay : new int[]{3, 5, 10, 0}) {
            t.cycle();
            check(t.delay() == delay && !t.running(), "cycle");
        }
        for (int delay : new int[]{3, 5, 10}) {
            t.cycle();
            if (delay >= 5) t.cycle();
            if (delay == 10) t.cycle();
            check(frame(t, 0, false) == IDLE && !t.running(), "selection alone never fires");
            long start = Long.MAX_VALUE - S/2;
            for (int i=0; i<delay; i++) {
                long now = start + i*S;
                check(frame(t, now, true) == WAIT, "repeat must not restart");
                t.cycle();
                check(t.delay() == delay && t.seconds(now) == delay-i, "frozen countdown");
                check(frame(t, now+S-1, false) == WAIT && t.seconds(now+S-1) == delay-i,
                      "one ns before second");
            }
            long due = start + delay*S;
            check(t.seconds(due) == 0 && frame(t, due, true) == FIRE, "one fire at deadline");
            check(frame(t, due, false) == IDLE, "duplicate poll");
            off(t);
        }
        interrupted(null, W, H, true, true);
        interrupted(LEVEL, 0, H, true, true);
        interrupted(LEVEL, W, -1, true, true);
        interrupted(LEVEL, 4001, 4000, true, true);
        interrupted(LEVEL, W, H, false, true); // focus loss, overlay, menu, reload
        interrupted(LEVEL, W, H, true, false); // other mode or offscreen
        for (int i=0; i<3; i++) {
            t = pending();
            check(t.frame(false, 3*S, i==0 ? new String("world") : LEVEL, W+(i==1?1:0),
                          H+(i==2?1:0), true, true) == CANCEL, "identity or resize");
            off(t);
        }
        t = pending();
        t.cancel(); t.cancel();
        off(t);
        check(frame(t, 3*S, false) == IDLE, "manual cancellation before deadline");
        t = pending();
        check(frame(t, 4*S-1, false) == FIRE, "last acceptable frame");
        t = pending();
        check(frame(t, 4*S, false) == CANCEL, "one second late");
        off(t);
        t = pending();
        check(frame(t, 2*S-1, false) == CANCEL, "clock reversal");
        t.cycle(); t.cycle();
        check(frame(t, -S, true) == WAIT && frame(t, S, false) == WAIT, "gap limit inclusive");
        check(frame(t, 3*S+1, false) == CANCEL, "long stall before deadline");
        off(t);
        t.cycle();
        check(t.frame(true, 0, LEVEL, 4000, 4000, true, true) == WAIT, "16 MP inclusive");
        check(t.frame(false, 120*S, LEVEL, 4000, 4000, true, true) == CANCEL, "sleep");
        off(t);
    }

    public static void main(String[] args) {
        run();
        System.out.println("SelfTimerCheck passed");
    }
}
