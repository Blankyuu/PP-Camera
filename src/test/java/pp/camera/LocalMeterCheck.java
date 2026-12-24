package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.IntBinaryOperator;

final class LocalMeterCheck {
    private static final long START=Long.MAX_VALUE-10;
    private static void check(boolean ok,String hint){
        if(!ok) throw new AssertionError("local meter: "+hint);
    }
    private static Meter grid(int w,int h,IntBinaryOperator pixel){
        ByteBuffer data=ByteBuffer.allocate(4*w*h).order(ByteOrder.LITTLE_ENDIAN);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) data.putInt(pixel.applyAsInt(x,y));
        Meter m=new Meter();
        m.cache(w,h,data.flip(),0,START);
        return m;
    }
    private static LocalMeter one(int c,int ev){
        return LocalMeter.at(grid(1,1,(x,y)->c),ev,START,854,480,74,77);
    }
    private static void layout(int fw,int fh,int left,int top,int w,int h,int bw,int bh){
        Meter m=grid(319,179,(x,y)->x+y);
        for(int y=0;y<=198;y++) for(int x=0;x<=144;x++){
            boolean expected=x>=left && x<left+w &&
                (y>=top && y<top+h || y>=top+85 && y<top+85+h);
            check(LocalMeter.hit(fw,fh,x,y)==expected,"letterbox or label hit");
        }
        for(int x:new int[]{0,w/2,w-1}) for(int y:new int[]{0,h/2,h-1}){
            LocalMeter r=LocalMeter.at(m,0,START,fw,fh,left+x,top+y);
            check(r!=null && r.equals(LocalMeter.at(m,0,START,fw,fh,left+x,top+85+y)),"paired previews");
            int dx=x==0?0:x==w-1?w-bw:(w-bw+1)/2;
            int dy=y==0?0:y==h-1?h-bh:(h-bh+1)/2;
            check(r.x()==left+dx && r.topY()==top+dy && r.bottomY()==top+dy+85 &&
                r.width()==bw && r.height()==bh,"outline position");
            check(r.sampleX()==dx*319/w && r.sampleY()==dy*179/h &&
                r.sampleWidth()+r.sampleX()==(dx+bw)*319/w &&
                r.sampleHeight()+r.sampleY()==(dy+bh)*179/h,"cell union");
        }
    }
    private static double linear(int c){
        double v=(c&255)/255.;
        return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
    }
    private static double y(int c,double gain){
        return .2126*Math.min(1,linear(c)*gain)+.7152*Math.min(1,linear(c>>>8)*gain)
            +.0722*Math.min(1,linear(c>>>16)*gain);
    }
    static void run(){
        layout(640,480,29,43,92,69,21,15);
        layout(854,480,13,43,123,69,27,15);
        layout(855,481,13,43,123,69,27,15);
        layout(3840,2160,13,43,123,69,27,15);
        layout(3440,1440,6,48,138,58,31,13);
        layout(1080,1920,55,43,39,69,9,15);
        check(!LocalMeter.hit(0,1,74,77) && !LocalMeter.hit(1,-1,74,77) &&
            !LocalMeter.hit(3841,2160,74,77) && !LocalMeter.hit(8192,240,74,77) &&
            !LocalMeter.hit(854,480,Integer.MIN_VALUE,77) &&
            !LocalMeter.hit(854,480,74,Integer.MAX_VALUE),"invalid geometry");
        check(one(0x0000ff,0).before()==.2126 && one(0xff0000,0).after()==.0722,"ABGR");
        check(one(0x2b2b2b,-6).dark()==1 && one(0x2c2c2c,-6).dark()==0,"dark before quantization");
        check(one(99,6).clipped()==0 && one(100,6).clipped()==1,"clipping before quantization");
        check(one(252,0).bright()==0 && one(253,0).bright()==1,"linear highlights");
        LocalMeter both=one(0xe0ff,1);
        check(both.sourceWhite()==1 && both.clipped()==1 && both.total()==1,"overlapping warnings");
        LocalMeter pair=LocalMeter.at(grid(2,1,(x,y)->-x),6,START,854,480,74,77);
        check(pair.total()==2 && pair.dark()==1 && pair.bright()==1 && pair.clipped()==0 &&
            Math.abs(pair.before()-.5)<1e-12 && pair.before()==pair.after(),"clip each sample before averaging");

        Meter m=grid(319,179,(x,y)->(x*30137+y*721301) ^ (x<<24));
        int[] bins=m.bins.clone();
        long generation=m.generation();
        for(int ev=-6;ev<=6;ev++){
            LocalMeter r=LocalMeter.at(m,ev,START+749_999_999L,854,480,82,70);
            Meter ref=new Meter();
            ref.measureSampled(r.sampleWidth(),r.sampleHeight(),
                (x,y)->m.sample(x+r.sampleX(),y+r.sampleY()),ev);
            check(r.total()==ref.total && r.dark()==ref.dark && r.bright()==ref.bright &&
                r.clipped()==ref.clipped && r.sourceWhite()==ref.sourceWhite,"histogram agreement "+ev);
            double before=0,after=0,gain=Math.pow(2,.5*ev);
            for(int j=0;j<r.sampleHeight();j++) for(int i=0;i<r.sampleWidth();i++){
                int c=m.sample(i+r.sampleX(),j+r.sampleY());
                before+=y(c,1);
                after+=y(c,gain);
            }
            check(Math.abs(before/r.total()-r.before())<1e-7 &&
                Math.abs(after/r.total()-r.after())<1e-7,"mean luminance "+ev);
        }
        check(LocalMeter.at(null,0,START,854,480,74,77)==null &&
            LocalMeter.at(m,7,START,854,480,74,77)==null &&
            LocalMeter.at(m,-7,START,854,480,74,77)==null &&
            LocalMeter.at(m,0,START,854,480,12,77)==null &&
            LocalMeter.at(m,0,START-1,854,480,74,77)==null &&
            LocalMeter.at(m,0,START+750_000_000L,854,480,74,77)==null,"expired or invalid");
        check(generation==m.generation() && Arrays.equals(bins,m.bins) && m.total==319*179 &&
            m.fresh(START),"global cache changed");
        m.invalidate();
        check(LocalMeter.at(m,0,START,854,480,74,77)==null,"invalidated");
    }
}
