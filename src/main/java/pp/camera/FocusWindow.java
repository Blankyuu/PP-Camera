package pp.camera;

/** A screen-only search. Never project a hidden entity back into the finder. */
final class FocusWindow {
    static final long HOLD=250_000_000L;
    private Object subject;
    private long last;
    private double du,dv;

    boolean active(){return subject!=null;}
    boolean expired(long now){return now-last>HOLD;}
    void clear(){subject=null;last=0;du=dv=0;}
    boolean accept(Object visible){return visible!=null&&(subject==null||visible==subject);}
    void update(Object visible,double u,double v,double sx,double sy,long now){
        if(!accept(visible))throw new IllegalArgumentException();
        subject=visible;
        du=(2*u-1)/sx;dv=(2*v-1)/sy;last=now;
    }
    double u(double sx){return (1+du*sx)*.5;}
    double v(double sy){return (1+dv*sy)*.5;}
    static double smooth(double before,double depth,long dt){
        // Limit lag to two centimetres. Do not blend across depth discontinuities.
        if(before<=0||Math.abs(before-depth)>.08)return depth;
        double lag=(before-depth)*Math.exp(-Math.max(0L,dt)/45_000_000.);
        return depth+Math.clamp(lag,-.02,.02);
    }
    static boolean flat(double center,double neighbour){
        return Double.isFinite(neighbour)&&Math.abs(center-neighbour)<.025+center*.005;
    }
}
