package pp.camera;

final class CenterCropCheck {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static int color(int i) {
        // Carry the low 24 bits of the source index in RGB. Alpha must be ignored.
        return i | 0x2a000000;
    }

    private static void exercise(int width, int height) {
        var photo = new Photo(width,height);
        photo.add(CenterCropCheck::color);
        var crop = CenterCrop.from(photo);
        check(crop.before()==null, "zero EV allocated a second crop");
        check(crop.sourceWidth() == width && crop.sourceHeight() == height, "source size");
        check(crop.width() == Math.min(256,width) && crop.height() == Math.min(192,height), "crop size");
        check(crop.left() == (width-crop.width())/2 && crop.top() == (height-crop.height())/2, "origin");
        check(crop.abgr().length == crop.width()*crop.height() && crop.abgr().length <= 49152, "bounded");
        for (int y=0; y<crop.height(); y++) {
            for (int x=0; x<crop.width(); x++) {
                int src = (crop.top()+y)*width+crop.left()+x;
                int got = crop.abgr()[y*crop.width()+x];
                check(got == (0xff000000 | src) && got == photo.abgr(src), "ABGR row mapping");
            }
        }
        for (int[] dim : new int[][]{{1,1},{2,2},{95,97},{96,96},{255,191},{256,192},{257,193},
                                     {320,240},{854,480},{853,479},{10,900},{901,11},
                                     {Integer.MAX_VALUE,Integer.MAX_VALUE}}) {
            int w=dim[0], h=dim[1];
            var r = crop.fit(w,h);
            check(r.width()==Math.min(w,crop.width()) && r.height()==Math.min(h,crop.height()), "no resize");
            check(r.x()==(w-r.width())/2 && r.y()==(h-r.height())/2, "physical destination");
            check(r.u()>=0 && r.v()>=0 && r.u()+r.width()<=crop.width() && r.v()+r.height()<=crop.height(),
                  "texture bounds");
            int sx=(width-r.width())/2, sy=(height-r.height())/2;
            for (int y=0; y<r.height(); y++) {
                for (int x=0; x<r.width(); x++) {
                    int texture = (r.v()+y)*crop.width()+r.u()+x;
                    check(crop.abgr()[texture] == (0xff000000 | ((sy+y)*width+sx+x)), "physical 1:1");
                }
            }
        }
        for (int n : new int[]{Integer.MIN_VALUE,-1,0}) {
            check(crop.fit(n,1).width()==0 && crop.fit(1,n).height()==0, "unavailable space");
        }
    }

    private static int encoded(int a, int b, int stops) {
        double x = Math.min(1, (linear(a)+linear(b))*.5*Math.pow(2,stops*.5));
        return (int)Math.round(255*(x<=.0031308 ? 12.92*x : 1.055*Math.pow(x,1/2.4)-.055));
    }
    private static double linear(int c) {
        double x = (c & 255)/255.;
        return x<=.04045 ? x/12.92 : Math.pow((x+.055)/1.055,2.4);
    }

    private static void exposure() {
        int a=0x11ff6900, b=0x22e001ff;
        for (int frames : new int[]{2,4,16}) {
            for (int stops : new int[]{-6,-1,0,1,6}) {
                for (boolean sync : new boolean[]{false,true}) {
                    var photo = new Photo(3,1,stops,sync);
                    for (int i=0; i<frames; i++) {
                        int value = (i&1)==0 ? a : b;
                        photo.add(p -> value);
                    }
                    var crop = CenterCrop.from(photo);
                    int expected=0xff000000, original=0xff000000;
                    for (int shift=0; shift<24; shift+=8) {
                        expected |= encoded(a>>>shift,b>>>shift,stops)<<shift;
                        original |= encoded(a>>>shift,b>>>shift,0)<<shift;
                    }
                    check((crop.before()==null)==(stops==0), "optional neutral crop");
                    for (int i=0; i<3; i++) {
                        check(crop.abgr()[i] == expected, "linear average with EV");
                        check(crop.abgr()[i] == photo.abgr(i), "preview differs from PNG pixels");
                        if (stops!=0) check(crop.before()[i]==original, "pre-EV average or DNG policy");
                    }
                    photo.add(i -> 0);
                    check(crop.abgr()[0]==expected, "snapshot depends on subsequent photo mutation");
                    if (stops!=0) check(crop.before()[0]==original, "pre-EV snapshot changed");
                }
            }
        }
    }

    private static void oddPair() {
        int w=261,h=197;
        var photo=new Photo(w,h,-1,true);
        photo.add(CenterCropCheck::color);
        var crop=CenterCrop.from(photo);
        check(crop.left()==2 && crop.top()==2 && crop.before().length==256*192 &&
                crop.before()!=crop.abgr(), "misaligned or shared crop");
        for (int[] viewport : new int[][]{{854,480},{253,187},{1,1}}) {
            var rect=crop.fit(viewport[0],viewport[1]);
            for (int y=0;y<rect.height();y++) for (int x=0;x<rect.width();x++) {
                int pixel=((h-rect.height())/2+y)*w+(w-rect.width())/2+x;
                int dst=(rect.v()+y)*crop.width()+rect.u()+x;
                check(crop.before()[dst]==(0xff000000|pixel), "pre-EV orientation or centering");
                check(crop.abgr()[dst]==photo.abgr(pixel), "after and before have different origins");
            }
        }
    }

    private static void spatialPair() {
        // One lit subpixel in each box. The dim red is invisible before EV;
        // the saturated red is averaged down to sRGB 137 before compensation.
        int[] colors={1,255,0, 0xff00,0xff0000,0, 0,0,0xffffff};
        for (boolean sync:new boolean[]{false,true}) {
            var photo=new Photo(3,3,4,sync);
            photo.addBox2x(6,6,i->(i%2==0 && i/6%2==0)?colors[i/12*3+i%6/2]:0);
            var crop=CenterCrop.from(photo);
            int[] expected={0,137,0, 137<<8,137<<16,0, 0,0,0x898989};
            for (int i=0;i<colors.length;i++) {
                check(crop.before()[i]==(0xff000000|expected[i]), "box average before EV");
                check(crop.abgr()[i]==(0xff000000|colors[i]), "box average after EV");
            }
        }
    }

    private static void retake() {
        var photo=new Photo(2,1,2,true);
        int[] first={0,0xff};
        photo.add(i->first[i]);
        photo.add(i->0xffffff);
        var initial=CenterCrop.from(photo);
        photo.restoreFirst(first);
        photo.add(i->0);
        var replacement=CenterCrop.from(photo);
        check(initial.before()[0]==0xffbcbcbc && initial.abgr()[0]==0xffffffff, "first double");
        check(replacement.before()[0]==0xff000000 && replacement.before()[1]==0xff0000bc &&
              replacement.abgr()[1]==0xff0000ff, "retake kept discarded frame or applied EV twice");
    }

    private static void rounding() {
        for (int stops:new int[]{-6,6}) {
            int first=stops<0?43:99;
            var photo=new Photo(2,1,stops,true);
            photo.add(i->(first+i)*0x010101);
            var crop=CenterCrop.from(photo);
            check(crop.abgr()[0]==crop.abgr()[1], "expected equal rounded preview values");
            check(crop.before()[0]==(0xff000000|first*0x010101) &&
                  crop.before()[1]==(0xff000000|(first+1)*0x010101), "reconstructed from rounded PNG");
        }
    }

    static void run() {
        try {
            CenterCrop.from(new Photo(2,2));
            throw new AssertionError("empty photo accepted");
        } catch (IllegalArgumentException expected) {}
        for (int[] d : new int[][]{{1,1},{5,7},{1,481},{854,1},{255,191},{256,192},{257,193},
                                   {853,479},{854,480},{855,481},{3840,2160},{4000,4000}})
            exercise(d[0],d[1]);
        exposure();
        oddPair();
        spatialPair();
        retake();
        rounding();
        check(new CenterCrop(0,0,1,1,new int[]{0},1,1).before()==null, "legacy crop");
    }

    public static void main(String[] args) {
        run();
        System.out.println("CenterCropCheck passed: physical rectangles, EV pairs, stacks, AA and retakes");
    }
}
