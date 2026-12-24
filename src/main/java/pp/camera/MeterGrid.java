package pp.camera;

/**
 * Render-thread decision for GL_NEAREST metering. Cache only the current
 * framebuffer dimensions. Stripe phase error is a diagnostic model of point
 * sampling, not a guarantee for isolated pixels or arbitrary patterns.
 */
final class MeterGrid {
    record Size(int width, int height) {}
    private static final int EDGE = 320;
    private int lastWidth, lastHeight;
    private Size cached;
    private final int[] counts = new int[64];

    Size forFrame(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid framebuffer size");
        if (width != lastWidth || height != lastHeight) {
            int longest = Math.max(width, height);
            boolean large=(long)width*height>4_000_000;
            cached = new Size(axis(width, longest,large), axis(height, longest,large));
            lastWidth = width;
            lastHeight = height;
        }
        return cached;
    }

    private int axis(int size, int longest,boolean large) {
        if (longest <= EDGE) return size;
        int target = Math.max(1, (int)((2L * size * EDGE + longest) / (2L * longest)));
        // Tiny landscape/portrait axes would otherwise collapse to one sample.
        target=Math.min(size,Math.max(64,target));
        if (target == size) return target;
        int low = target - Math.min(15, Math.max(1, target / 20));
        int initial = target;
        while (initial > low && gcd(size, initial) != 1) initial--;
        if (gcd(size, initial) != 1) initial = target;
        // On large frames a grid rounded down on both axes can repeatedly land
        // on the same texture features. Permit a slightly denser short axis.
        if(large && size<longest && gcd(size,target)!=1){
            int radius=initial==target?target-low:target-initial;
            int high=Math.min(Math.min(size,EDGE),target+radius);
            for(int n=target+1;n<=high;n++){
                if(gcd(size,n)==1 && error(size,n)*20<=(long)size*n) return n;
            }
        }
        long initialError = error(size, initial);
        // Preserve the previously measured grid at or below five percentage points.
        if (initialError * 20 <= (long)size * initial) return initial;

        int best = initial;
        long bestError = initialError;
        int high = large && size < longest ? Math.min(Math.min(EDGE,size),2*target-low) : target;
        for (int n = high; n >= low; n--) {
            if (n == initial) continue;
            long value = error(size, n);
            long a = value * best, b = bestError * n;
            if (a < b || (a == b && n > best)) {
                best = n;
                bestError = value;
            }
        }
        return best;
    }

    private static int gcd(int a, int b) {
        while (b != 0) { int r = a % b; a = b; b = r; }
        return a;
    }

    // Exact max absolute frequency error times size*n. No float tie-breaking.
    // Seven histograms of periods 2..8, in disjoint rows of eight counters.
    private long error(int size, int n) {
        java.util.Arrays.fill(counts, 0);
        for (int i = 0; i < n; i++) {
            int pixel = (int)((2L*i + 1) * size / (2*n));
            for (int p = 2; p <= 8; p++) counts[(p-2)*8 + pixel%p]++;
        }
        long worst = 0;
        for (int p = 2; p <= 8; p++) {
            for (int phase = 0; phase < p; phase++) {
                long actual = counts[(p-2)*8 + phase];
                long expected = ((long)size + p - 1 - phase) / p;
                worst = Math.max(worst, Math.abs(actual*size - expected*n));
            }
        }
        return worst;
    }
}
