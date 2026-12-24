package pp.camera;

import java.util.UUID;

/** Monotonic client clock. Read time includes driver synchronization. */
final class CaptureTrace {
    private final long requested,accepted;
    private long read,projection,cpu,first;
    CaptureTrace(long requested){
        this.requested=requested;
        accepted=System.nanoTime();
    }
    void sample(long begin,long copied,long validated){
        if(first==0)first=copied;
        read+=copied-begin;
        projection+=validated-copied;
        cpu+=System.nanoTime()-validated;
    }
    void queued(UUID id,boolean released){
        if(first==0)return;
        System.getLogger("pp.camera").log(System.Logger.Level.INFO,
            "PP trace id="+id+" inputNs="+requested+" acceptedNs="+accepted+
            " firstNs="+first+" readNs="+read+" projectionNs="+projection+
            " cpuNs="+cpu+" submittedNs="+System.nanoTime()+" released="+released);
    }
}
