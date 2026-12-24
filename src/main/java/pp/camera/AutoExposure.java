package pp.camera;

/** Optional display-referred metering. Always measures the unmodified preview grid. */
final class AutoExposure {
    enum Pattern { OFF, MATRIX, CENTER, SPOT, SUBJECT }
    Pattern pattern=Pattern.OFF;
    boolean locked;
    private int offset,lastDirection;
    private long sampled;
    private boolean valid;

    void reset(){
        pattern=Pattern.OFF;
        locked=valid=false;
        offset=lastDirection=0;
    }
    void cycle(){
        int next=(pattern.ordinal()+1)%Pattern.values().length;
        reset();
        pattern=Pattern.values()[next];
    }
    boolean enabled(){return pattern!=Pattern.OFF;}
    boolean usable(long now){return valid&&(locked||now-sampled<900_000_000L);}
    void subjectChanged(){
        if(pattern==Pattern.SUBJECT&&!locked){
            valid=false;lastDirection=offset=0;
        }
    }
    void lock(long now){if(usable(now))locked=!locked;}
    int stops(int compensation,long now){
        return Math.clamp(compensation+(usable(now)?offset:0),-6,6);
    }
    void update(Meter meter,long now,double u,double v,boolean subject){
        if(!enabled()||locked)return;
        if(!meter.fresh(now)||pattern==Pattern.SUBJECT&&!subject){
            valid=false;lastDirection=offset=0;return;
        }
        int w=meter.sampleWidth(),h=meter.sampleHeight();
        double sum=0,weight=0;
        int hot=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int rgb=meter.sample(x,y);
            double red=Photo.channel(rgb,1),green=Photo.channel(rgb>>>8,1),blue=Photo.channel(rgb>>>16,1);
            double l=.2126*red+.7152*green+.0722*blue;
            if(Math.max(red,Math.max(green,blue))>.70)hot++;
            double dx=(x+.5)/w-(pattern==Pattern.CENTER?.5:u);
            double dy=(y+.5)/h-(pattern==Pattern.CENTER?.5:v);
            double d=dx*dx+dy*dy;
            double k=switch(pattern){
                case CENTER -> 1/(.025+d);
                case SPOT -> d<.0025?1:0;
                case SUBJECT -> d<.012?1:0;
                default -> 1;
            };
            sum+=l*k;weight+=k;
        }
        if(weight==0){valid=false;return;}
        double mean=sum/weight;
        // Do not brighten a black frame or fight the game's tone mapper.
        double wanted=mean<.001?0:Math.clamp(2*Math.log(.18/mean)/Math.log(2),-3.,3.);
        if(hot>.02*w*h)wanted=Math.min(wanted,pattern==Pattern.SUBJECT?1:0);
        int direction=Math.abs(wanted-offset)>.7?(wanted>offset?1:-1):0;
        if(direction==lastDirection)offset+=direction;
        lastDirection=direction;
        valid=true;sampled=now;
    }
}
