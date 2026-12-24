package pp.camera;

import java.util.Locale;

final class MeterGridCheck {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    // Independent floating-point oracle, iterating all source pixels.
    private static double worst(int size, int n) {
        double worst = 0;
        for (int p = 2; p <= 8; p++) {
            int[] src = new int[p], dst = new int[p];
            for (int i = 0; i < size; i++) src[i%p]++;
            for (int i = 0; i < n; i++) dst[(int)Math.floor((i+.5)*size/n)%p]++;
            for (int j = 0; j < p; j++) {
                double delta = Math.abs((double)dst[j]/n - (double)src[j]/size);
                worst = Math.max(worst, delta);
            }
        }
        return worst;
    }

    private static int initial(int size, int target) {
        int lo = Math.max(target-15, target-Math.max(1, target/20));
        for (int n=target; n>=lo; n--) {
            boolean coprime = true;
            for (int f=2; f<=n; f++) {
                if (size%f == 0 && n%f == 0) { coprime = false; break; }
            }
            if (coprime) return n;
        }
        return target;
    }

    private static void oracle(int size, int longest, int actual) {
        int target = Math.max(1, (int)Math.round(size*Math.min(1.0, 320.0/longest)));
        target=Math.min(size,Math.max(64,target));
        if (target == size) {
            check(actual == target, "small axis changed");
            return;
        }
        int first = initial(size, target);
        if (worst(size, first) <= .05 + 1e-12) {
            check(actual == first, "unexpected change below threshold");
            return;
        }
        int choice = target;
        double min = Double.POSITIVE_INFINITY;
        for (int n=target; n>=Math.max(target-15, target-Math.max(1, target/20)); n--) {
            double value = worst(size, n);
            if (value < min-1e-12) { min=value; choice=n; }
        }
        check(actual == choice, "oracle mismatch " + size + " got " + actual + " expected " + choice);
    }

    static void run() {
        MeterGrid grid = new MeterGrid();
        for (int[] wh : new int[][]{{1,1},{4000,10},{7680,100},{1,4000000},{320,180},{321,180},{640,480},
                {854,480},{855,481},{959,539},{960,540},{961,541},{1279,720},{1280,720},
                {1281,720},{1440,810},{1680,720},{1919,1080},{1920,1080},{1921,1080},
                {1920,90},{1920,12},{2000,2000},{3440,1080},{4096,512}}) {
            int w = wh[0], h = wh[1];
            MeterGrid.Size s = grid.forFrame(w,h);
            check(s == grid.forFrame(w,h), "cache miss");
            check(s.width() <= 320 && s.height() <= 320 && s.width()>0 && s.height()>0, "bounds");
            oracle(w, Math.max(w,h), s.width());
            oracle(h, Math.max(w,h), s.height());
            MeterGrid.Size portrait = grid.forFrame(h,w);
            check(s.width()==portrait.height() && s.height()==portrait.width(), "transpose");
            if (w == 854 || (w == 1920 && h == 1080))
                check(s.equals(new MeterGrid.Size(319,179)), "benchmark dimensions changed");
            if (w == 1919 || w == 1921 || w == 1279 || w == 959 || w == 961 || w == 1281) {
                double start = worst(w,320), finish = worst(w,s.width());
                check(start > .30 && finish < .02, "alias regression");
                System.out.printf(Locale.ROOT, "%dx%d -> %dx%d worst phase error %.4f -> %.4f pp%n",
                        w,h,s.width(),s.height(),start*100,finish*100);
            }
        }
        for (int i : new int[]{0,-1,Integer.MIN_VALUE}) {
            try { grid.forFrame(i, 480); throw new AssertionError("invalid width accepted"); }
            catch (IllegalArgumentException expected) {}
            try { grid.forFrame(854, i); throw new AssertionError("invalid height accepted"); }
            catch (IllegalArgumentException expected) {}
        }
        check(grid.forFrame(Integer.MAX_VALUE,1).height() == 1, "overflow");
        check(grid.forFrame(3840,2160).equals(new MeterGrid.Size(319,181)), "UHD short axis");
        check(grid.forFrame(2160,3840).equals(new MeterGrid.Size(181,319)), "UHD portrait");
        check(grid.forFrame(2720,1536).equals(new MeterGrid.Size(319,181)), "wide");
        check(grid.forFrame(3840,1051).height()==91 && worst(1051,91)<.05,"ultrawide fallback");
        for(int h=1600;h<=2160;h+=7){
            var s=grid.forFrame(3840,h);
            check(s.width()==319 && s.height()<=320 && worst(h,s.height())<=.05+1e-12,"large stripe coverage");
        }
        // The model is intentionally limited. A single white line can be missed.
        int width=1919, n=grid.forFrame(width,1080).width();
        int first = (int)(.5*width/n);
        check(first > 0, "counterexample not reproduced");
    }

    private static volatile MeterGrid.Size sink;
    private static void time(MeterGrid grid, int loops, boolean alternate) {
        long start=System.nanoTime();
        for (int i=0; i<loops; i++) {
            int side=1919+(alternate ? 2*(i&1) : 0);
            sink=grid.forFrame(side,side);
        }
        System.out.printf(Locale.ROOT,"%s n=%d mean %.3f us%n",alternate?"resize":"cached",loops,
                          (System.nanoTime()-start)/(loops*1000.0));
    }
    public static void main(String[] args) {
        run();
        System.out.println("MeterGridCheck passed (CPU math only)");
        MeterGrid grid = new MeterGrid();
        time(grid,1000,true);
        time(grid,5000,true);
        time(grid,1000000,false);
    }
}
