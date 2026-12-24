package pp.camera;

/** Client-thread state. A token belongs to exactly one exposure and its encoder. */
final class Exposure {
    enum Phase { READY, SAMPLING, WAITING, REVIEW, WRITING, CANCELLED, FAILED }
    record Plan(Mode mode, int width, int height, Object level, long started) {
        int w() { return Math.multiplyExact(width, mode.scale); }
        int h() { return Math.multiplyExact(height, mode.scale); }
        long heapBytes(){ return (long)w()*h()*(mode==Mode.DOUBLE?28:24)+(128L<<20); }
        long diskBytes(){ return (long)w()*h()*12+(1L<<20); }
        boolean fits(int texture, long available) {
            long pixels = (long)w()*h();
            return width>0 && height>0 && pixels<=16_000_000 && w()<=texture && h()<=texture
                && available>=heapBytes();
        }
        boolean valid(Object current, int w, int h, long now) {
            return level==current && width==w && height==h && now-started<120_000_000_000L;
        }
    }
    private Phase phase=Phase.READY;
    private Plan plan;
    private int frames;
    private long since;
    int seconds(long now){
        return (int)Math.max(0,120-(now-since)/1_000_000_000L);
    }
    boolean valid(Object level,int w,int h,long now){
        return plan.level==level && plan.width==w && plan.height==h && seconds(now)>0;
    }

    Phase phase(){ return phase; }
    Plan plan(){ return plan; }
    int frames(){ return frames; }
    boolean active(){ return phase==Phase.SAMPLING || phase==Phase.WAITING || phase==Phase.REVIEW; }
    boolean busy(){ return active() || phase==Phase.WRITING; }

    void start(Plan next){
        if(busy()) throw new IllegalStateException("Exposure active");
        plan=next; since=next.started();
        frames=0;
        phase=Phase.SAMPLING;
    }
    void resume(){ resume(false,System.nanoTime()); }
    void resume(boolean replace,long now){
        if(phase!=Phase.WAITING) return;
        since=now;
        if(replace) frames=0;
        phase=Phase.SAMPLING;
    }
    void timed(boolean done){
        if(phase!=Phase.SAMPLING||plan.mode!=Mode.SINGLE)throw new IllegalStateException();
        frames++;
        if(done)phase=Phase.WRITING;
    }
    void sampled(){ sampled(System.nanoTime()); }
    void sampled(long now){
        if(plan.mode==Mode.DOUBLE) since=now;
        if(phase!=Phase.SAMPLING) throw new IllegalStateException("Unexpected sample");
        if(++frames==plan.mode.frames) phase=plan.mode==Mode.DOUBLE?Phase.REVIEW:Phase.WRITING;
        else if(plan.mode==Mode.DOUBLE) phase=Phase.WAITING;
    }
    void confirm(){
        if(phase!=Phase.REVIEW) throw new IllegalStateException();
        phase=Phase.WRITING;
    }
    void discardSecond(){ discardSecond(System.nanoTime()); }
    void discardSecond(long now){
        since=now;
        if(phase!=Phase.REVIEW) throw new IllegalStateException();
        frames=1;
        phase=Phase.WAITING;
    }
    void cancel(){
        if(active()) end(Phase.CANCELLED);
    }
    void fail(){ end(Phase.FAILED); }
    boolean finish(Plan token, boolean success){
        if(phase!=Phase.WRITING || plan!=token) return false;
        end(success?Phase.READY:Phase.FAILED);
        return true;
    }
    private void end(Phase terminal){
        plan=null;
        frames=0;
        phase=terminal;
    }
}
