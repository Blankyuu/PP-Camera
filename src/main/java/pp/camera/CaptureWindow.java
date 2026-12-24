package pp.camera;

import java.util.*;

/** Client-thread reservations include completed photos waiting for UI delivery. */
final class CaptureWindow {
    record Ticket(UUID id,long serial,long session,long pixels,long disk) {}
    private final Map<UUID,Ticket> live=new HashMap<>();
    private long serial,session,latest;
    boolean pending(){ return !live.isEmpty(); }
    void leave(){ session++; }
    boolean current(Ticket t){ return t.session==session; }
    boolean latest(Ticket t){ return t.session==session && t.serial==latest; }
    boolean finish(Ticket t){ return live.remove(t.id,t); }
    static boolean ordinary(Settings.Choice c){
        return c.mode()==Mode.SINGLE && !c.nativeOffscreen() && c.delay()==0;
    }
    String limit(Exposure.Plan p,Settings.Choice c,long maxHeap,long available,long disk){
        if(!pending()) return "";
        if(!ordinary(c) || live.size()>=3) return "queueFull";
        long pixels=(long)p.w()*p.h(),bytes=p.diskBytes();
        for(var t:live.values()){
            pixels+=t.pixels;
            bytes+=t.disk;
        }
        // One native readback at a time, no additional GPU target. Reserve room for
        // linear arrays, PNG raster, encoder scratch and pending 256x192 crop pairs.
        if(pixels>16_588_800L || (pixels>8_000_000L && live.size()>1) || 32*pixels+(128L<<20)>Math.min(maxHeap/2,available)) return "queueFull";
        return bytes>disk?"disk":"";
    }
    Ticket accept(UUID id,Exposure.Plan p){
        var t=new Ticket(id,++serial,session,(long)p.w()*p.h(),p.diskBytes());
        if(live.size()>=3 || live.putIfAbsent(id,t)!=null) throw new IllegalStateException("capture capacity");
        latest=t.serial;
        return t;
    }
}
