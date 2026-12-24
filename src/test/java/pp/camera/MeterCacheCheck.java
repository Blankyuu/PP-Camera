package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

final class MeterCacheCheck {
    private static void check(boolean ok,String hint){
        if(!ok) throw new AssertionError("meter cache: "+hint);
    }
    private static int pixel(int x,int y){
        return ((x+y)&255)<<24 | ((x*7+y*43)&255)<<16 | ((y*3+x*29)&255)<<8 | ((x*67+y)&255);
    }
    private static void same(Meter actual,int w,int h,int stops){
        Meter ref=new Meter();
        ref.measureSampled(w,h,MeterCacheCheck::pixel,stops);
        check(actual.total==w*h && actual.dark==ref.dark && actual.bright==ref.bright &&
            actual.sourceWhite==ref.sourceWhite && actual.clipped==ref.clipped &&
            actual.peak==ref.peak && Arrays.equals(actual.bins,ref.bins),"statistics EV "+stops);
    }
    private static void rejectPixel(Meter meter,int x,int y){
        try {
            meter.sample(x,y);
            throw new AssertionError("out-of-range coordinate accepted");
        } catch(IndexOutOfBoundsException expected){}
    }
    private static void empty(Meter meter,long generation){
        check(meter.total==0 && meter.sampleWidth()==0 && meter.sampleHeight()==0 &&
            meter.generation()==generation && Arrays.stream(meter.bins).sum()==0,"invalidation");
        rejectPixel(meter,0,0);
    }
    static void run(){
        var meter=new Meter();
        int w=319,h=181;
        long start=Long.MAX_VALUE-123_456_789L; // Exercise nanoTime wrap using elapsed subtraction.
        check(!meter.fresh(start) && !meter.replay(0,start),"empty");
        empty(meter,0);
        var source=ByteBuffer.allocateDirect(w*h*4+6).order(ByteOrder.LITTLE_ENDIAN);
        source.position(3);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) source.putInt(pixel(x,y));
        source.flip().position(3).order(ByteOrder.BIG_ENDIAN);
        meter.cache(w,h,source,0,start);
        check(source.position()==3 && source.limit()==w*h*4+3 && source.order()==ByteOrder.BIG_ENDIAN,
            "caller buffer changed");
        // Simulate the native slot immediately being recycled for a different frame.
        while(source.hasRemaining()) source.put((byte)0);
        check(meter.fresh(start) && meter.generation()==1 && meter.sampleWidth()==w && meter.sampleHeight()==h,
            "first capture");
        for(int y=0;y<h;y++) for(int x=0;x<w;x++)
            check(meter.sample(x,y)==pixel(x,y),"RGBA orientation");
        rejectPixel(meter,-1,0);
        rejectPixel(meter,w,0);
        rejectPixel(meter,0,h);
        same(meter,w,h,0);
        for(int stops=-6;stops<=6;stops++){
            check(meter.replay(stops,start+(stops+6)*50_000_000L),"valid replay");
            same(meter,w,h,stops);
        }
        check(meter.replay(0,start+749_999_999L) && meter.generation()==1,"last valid instant");
        check(!meter.fresh(start+750_000_000L) && !meter.replay(0,start+750_000_000L),"expired replay");
        empty(meter,1);
        var one=ByteBuffer.wrap(new byte[]{1,2,3,(byte)255}).asReadOnlyBuffer();
        meter.cache(1,1,one,0,100L);
        check(meter.sample(0,0)==0xff030201 && meter.total==1 && meter.generation()==2,"resize");
        rejectPixel(meter,1,0);
        check(!meter.replay(1,99L),"negative age");
        empty(meter,2);
        meter.cache(1,1,one,0,100L);
        meter.invalidate();
        check(!meter.replay(0,100L),"explicit invalidation");
        empty(meter,3);
        meter.cache(1,1,one,0,100L);
        try {
            meter.cache(2,1,one,0,101L);
            throw new AssertionError("accepted incomplete pixels");
        } catch(IllegalArgumentException expected){}
        empty(meter,4);
    }
}
