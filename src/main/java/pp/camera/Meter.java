package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntBinaryOperator;

final class Meter {
    final int[] bins=new int[64];
    int total,dark,bright,peak,sourceWhite,clipped;
    String unavailable="refreshing";
    private int[] samples;
    private int sampleWidth,sampleHeight;
    private long sampledAt,generation;

    int sampleWidth(){ return sampleWidth; }
    int sampleHeight(){ return sampleHeight; }
    long generation(){ return generation; }
    int sample(int x,int y){
        if(x<0 || y<0 || x>=sampleWidth || y>=sampleHeight) throw new IndexOutOfBoundsException();
        return samples[y*sampleWidth+x];
    }
    void invalidate(){
        sampleWidth=sampleHeight=0;
        java.util.Arrays.fill(bins,0);
        total=dark=bright=peak=sourceWhite=clipped=0;
    }
    boolean fresh(long now){
        long age=now-sampledAt;
        return sampleWidth>0 && age>=0 && age<750_000_000L;
    }
    // Own the unadjusted sample grid. The caller frees its native RGBA buffer on return.
    void cache(int w,int h,ByteBuffer rgba,int halfStops,long now){
        invalidate();
        if(w<1 || h<1 || w>320 || h>320 || rgba.remaining()!=w*h*4)
            throw new IllegalArgumentException("Invalid meter sample grid");
        if(samples==null || samples.length<w*h) samples=new int[w*h];
        rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(samples,0,w*h);
        measureGrid(w,h,halfStops);
        sampledAt=now;
        generation++;
    }
    boolean replay(int halfStops,long now){
        if(!fresh(now)){
            invalidate();
            return false;
        }
        measureGrid(sampleWidth,sampleHeight,halfStops);
        return true;
    }
    private void measureGrid(int w,int h,int halfStops){
        measureSampled(w,h,(x,y)->samples[y*w+x],halfStops);
        sampleWidth=w;
        sampleHeight=h;
    }
    private static final double[] LIMITS=new double[63];
    static {
        for(int i=1;i<64;i++){
            double v=i/64.;
            LIMITS[i-1]=v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
        }
    }
    private static int bin(double light){
        int i=java.util.Arrays.binarySearch(LIMITS,light);
        return i<0?-i-1:i+1;
    }
    void measure(int w,int h,IntBinaryOperator pixel,int halfStops){
        measure(w,h,pixel,halfStops,Math.max(1,Math.max(w,h)/320));
    }
    void measureSampled(int w,int h,IntBinaryOperator pixel,int halfStops){
        measure(w,h,pixel,halfStops,1);
    }
    private void measure(int w,int h,IntBinaryOperator pixel,int halfStops,int step){
        invalidate();
        float gain=(float)Math.pow(2,halfStops*.5);

        for(int y=step/2;y<h;y+=step) for(int x=step/2;x<w;x+=step){
            int c=pixel.applyAsInt(x,y);
            float r=Photo.channel(c,gain),g=Photo.channel(c>>>8,gain),b=Photo.channel(c>>>16,gain);
            double l=.2126*r+.7152*g+.0722*b;
            peak=Math.max(peak,++bins[bin(l)]);
            if(l<=.04/12.92) dark++;
            if(Math.max(r,Math.max(g,b))>=.98) bright++;
            if((c&255)==255 || (c>>>8&255)==255 || (c>>>16&255)==255) sourceWhite++;
            if(halfStops>0 && (r==1 && (c&255)<255 || g==1 && (c>>>8&255)<255 || b==1 && (c>>>16&255)<255)) clipped++;
            total++;
        }
    }
}
