package pp.camera;

/** Detached PNG crop and optional pre-EV display pixels in the same row order. */
record CenterCrop(int left, int top, int width, int height, int[] abgr,
                  int sourceWidth, int sourceHeight, int[] before) {
    CenterCrop(int left, int top, int width, int height, int[] abgr, int sourceWidth, int sourceHeight) {
        this(left, top, width, height, abgr, sourceWidth, sourceHeight, null);
    }

    static CenterCrop from(Photo photo) {
        int w = photo.width, h = photo.height;
        if (w <= 0 || h <= 0 || (long) w*h > 16_000_000 || photo.frames <= 0)
            throw new IllegalArgumentException("Invalid source for center crop");
        int cw = Math.min(w, 256), ch = Math.min(h, 192);
        int left = (w - cw)/2, top = (h - ch)/2;
        int[] data = new int[cw*ch];
        for (int y = 0; y < ch; y++) {
            int row = (top+y)*w+left;
            for (int x = 0; x < cw; x++) data[y*cw+x] = photo.abgr(row+x);
        }
        var result = new CenterCrop(left, top, cw, ch, data, w, h);
        if (!photo.compensated()) return result;
        try {
            int[] before = new int[data.length];
            for (int y = 0; y < ch; y++) {
                int row = (top+y)*w+left;
                for (int x = 0; x < cw; x++) before[y*cw+x] = photo.beforeAbgr(row+x);
            }
            return new CenterCrop(left, top, cw, ch, data, w, h, before);
        } catch (OutOfMemoryError unavailable) {
            return result;
        }
    }

    /** Destination x/y and texture u/v are top-left physical pixels.
     * Both rectangles share the same width/height. No stretching or upscaling.
     */
    record Rect(int x, int y, int u, int v, int width, int height) {}

    Rect fit(int availableWidth, int availableHeight) {
        if (availableWidth <= 0 || availableHeight <= 0)
            return new Rect(0, 0, 0, 0, 0, 0);
        int w = Math.min(availableWidth, width), h = Math.min(availableHeight, height);
        // Center on the original image exactly once. Centering again within a
        // rounded crop would shift an odd source on an odd display by one pixel.
        int u = (sourceWidth-w)/2-left, v = (sourceHeight-h)/2-top;
        return new Rect((availableWidth-w)/2, (availableHeight-h)/2, u, v, w, h);
    }
}
