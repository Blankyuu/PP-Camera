package pp.camera;

/** Render-thread zoom. Elapsed time, not render count, determines the next 1 mm detent. */
final class Zoom {
    static final int[] STOPS={24,28,35,50,70,85,105,135,200};
    private int from,to;
    private long duration;
    long started,arrived;
    private boolean running;
    boolean moving(){return running;}
    int target(int mm){return running?to:mm;}
    int begin(int current,int request,boolean instant,long now){
        started=now;
        to=request==0?0:Math.clamp(request,24,200);
        from=current==0?24:current;
        running=!instant&&to!=0&&to!=from;
        arrived=running?0:now;
        if(!running)return to;
        // Log focal length gives similar apparent speeds at both ends.
        duration=60_000_000L+Math.round(120_000_000*Math.abs(Math.log((double)to/from)));
        return from;
    }
    int advance(int mm,long now,boolean stop){
        if(!running)return mm;
        if(stop||now-started>=duration){
            running=false;
            arrived=now;
            return stop?mm:to;
        }
        double t=Math.clamp((double)(now-started)/duration,0.,1.);
        double smooth=t*(2-t);
        int next=(int)Math.round(from*Math.pow((double)to/from,smooth));
        if(next==to){running=false;arrived=now;}
        return next;
    }
    static double sensor(int w,int h){return Math.min(24.,36.*h/w);}
    static double angle(double size,double mm){return Math.toDegrees(2*Math.atan(size/(2*mm)));}
    static int at(double ratio){return 24+(int)Math.round(176*Math.clamp(ratio,0.,1.));}
    static double position(int mm){return (Math.clamp(mm,24,200)-24)/176.;}
}
