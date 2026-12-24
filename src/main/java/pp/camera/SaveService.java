package pp.camera;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One writer. No Minecraft or GL operations. Accepted work drains even during normal exit. */
final class SaveService implements AutoCloseable {
    private final ThreadPoolExecutor writer;
    SaveService(){ this(1); }
    SaveService(int capacity){
        writer=new ThreadPoolExecutor(1,1,5,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(capacity), task -> Thread.ofPlatform().daemon(true).name("PP Camera writer").unstarted(task));
        writer.allowCoreThreadTimeOut(true);
    }

    void recover(Path dir){ writer.execute(()->SaveJournal.recover(dir)); }
    record Task(UUID id, Settings.Choice parameters, int inputWidth, int inputHeight,String view) {
        Task(UUID id,Settings.Choice parameters,int w,int h){this(id,parameters,w,h,"unavailable");}
        Task projection(String result){return new Task(id,parameters,inputWidth,inputHeight,result);}
        boolean aa(){ return parameters.mode()==Mode.HIGH && parameters.highAA(); }
        boolean offscreen(){ return parameters.mode()==Mode.HIGH ||
                parameters.mode()==Mode.SINGLE && parameters.nativeOffscreen(); }
        int stops(){ return parameters.halfStops(); }
        boolean sync(){ return parameters.syncDng(); }
    }
    record Receipt(Path base, CenterCrop crop, Throwable failure, Throwable metadataFailure,
                   long queueNs, long workNs, long finished) {}

    // Caller relinquishes pixel access until completion. The client may then read the
    // immutable finished pixels for preview. No NativeImage or world enters the task.
    CompletableFuture<Receipt> submit(Task task, Photo pixels, Path directory, String timestamp,
                                      long required, Consumer<Path> afterDng) {
        Path base=directory.resolve(timestamp+pixels.series+"_"+task.id()+"_"+task.parameters().mode().id);
        long queued=System.nanoTime();
        var future=CompletableFuture.supplyAsync(()->{
            long start=System.nanoTime();
            Throwable failure=null, metadataFailure=null;
            CenterCrop crop=null;
            boolean imagesCommitted=false;
            long metadataNs=0;
            try {
                Files.createDirectories(directory);
                try(var journal=new SaveJournal(base,metadata(task,pixels,base,timestamp))){
                    try {
                        if(Files.getFileStore(directory).getUsableSpace()<required)
                            throw new IOException("Insufficient disk space");
                        pixels.save(base,afterDng,journal);
                        imagesCommitted=true;
                        pixels.saveLayer(journal);
                    } catch(Exception | OutOfMemoryError e){ failure=e; }
                    if(failure!=null) journal.data.setProperty("failure",cause(failure));
                    if(failure==null || failure instanceof Photo.Partial){
                        journal.mark(failure==null?"pngCommitted":"dngOnly");
                        long metaStart=System.nanoTime();
                        try { SaveJournal.publish(base,journal.data,failure==null); }
                        catch(IOException | RuntimeException e){
                            metadataFailure=e;
                            journal.data.setProperty("metadataFailure",cause(e));
                            journal.mark("metadataFailed");
                        }
                        metadataNs=System.nanoTime()-metaStart;
                        if(metadataFailure==null) journal.mark("metadataCommitted");
                    } else journal.mark("failed");
                }
            } catch(Exception | OutOfMemoryError e){
                if(!imagesCommitted && failure==null) failure=e;
                else metadataFailure=e;
            }
            if(failure==null){
                try { crop=CenterCrop.from(pixels); }
                catch(RuntimeException | OutOfMemoryError ignored){ /* optional preview */ }
            }
            long end=System.nanoTime();
            String status=failure instanceof Photo.Partial?"dngOnly":failure!=null?"failed":
                    metadataFailure!=null?"metadataFailed":"complete";
            System.getLogger("pp.camera").log(System.Logger.Level.INFO,"PP result id="+task.id()+
                " status="+status+" queueNs="+(start-queued)+" workNs="+(end-start)+" dngNs="+pixels.dngNs+
                " pngNs="+pixels.pngNs+" commitNs="+pixels.commitNs+" metadataNs="+metadataNs+" expandNs="+pixels.expandNs+" reason="+cause(failure)+" meta="+cause(metadataFailure));
            return new Receipt(base,crop,failure,metadataFailure,start-queued,end-start,end);
        },writer);
        pending.add(task.id());
        future.whenComplete((r,e)->pending.remove(task.id()));
        System.getLogger("pp.camera").log(System.Logger.Level.INFO,"PP accepted id="+task.id());
        return future;
    }

    private static String cause(Throwable e){
        if(e==null) return "none";
        return (e.getCause()==null?e:e.getCause()).getClass().getSimpleName();
    }
    private static Properties metadata(Task task,Photo photo,Path base,String timestamp) {
        Properties data=new Properties();
        var p=task.parameters();
        if(photo.targetNs>0){
            data.setProperty("targetNs",Long.toString(photo.targetNs));
            data.setProperty("coveredNs",Long.toString(photo.coveredNs));
            data.setProperty("maxGapNs",Long.toString(photo.maxGapNs));
            data.setProperty("color","sRGB8-linearTimeIntegral");
        }
        if(!photo.series.isEmpty())data.setProperty("series",photo.series);
        data.setProperty("focus",photo.focus);
        data.setProperty("opticsState",photo.opticsState);
        data.setProperty("metering",photo.metering);
        data.setProperty("schema","2");
        data.setProperty("projection",task.view());
        data.setProperty("version","0.3.0-alpha.5-Q4f-oss1");
        data.setProperty("queuedLocal",timestamp);
        if(photo.targetNs==0)data.setProperty("color","sRGB8-linearAverage");
        data.setProperty("id",task.id().toString());
        if(photo.professional)data.setProperty("zStatus","pending");
        data.setProperty("mode",p.mode().id);
        data.setProperty("firstSampleEpochMs",Long.toString(photo.firstEpochMs));
        data.setProperty("sampleSpanNs",Long.toString(photo.spanNs()));
        data.setProperty("frames",Integer.toString(photo.frames));
        data.setProperty("input",task.inputWidth()+"x"+task.inputHeight());
        data.setProperty("output",photo.width+"x"+photo.height);
        data.setProperty("source",task.offscreen()?"offscreen8":"main8");
        data.setProperty("aa",Boolean.toString(task.aa()));
        data.setProperty("halfStops",Integer.toString(task.stops()));
        data.setProperty("syncDng",Boolean.toString(task.sync()));
        data.setProperty("delaySeconds",Integer.toString(p.delay()));
        data.setProperty("dng",base.getFileName()+".dng");
        return data;
    }

    private final java.util.Set<UUID> pending=ConcurrentHashMap.newKeySet();
    private long deadline;
    public void close(){ drain(10000); }
    synchronized boolean drain(long millis){
        if(!writer.isShutdown()){
            deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
            writer.shutdown();
        }
        boolean interrupted=false;
        while(!writer.isTerminated()){
            long left=deadline-System.nanoTime();
            if(left<=0) break;
            try { writer.awaitTermination(left,TimeUnit.NANOSECONDS); }
            catch(InterruptedException e){ interrupted=true; }
        }
        if(interrupted) Thread.currentThread().interrupt();
        if(!writer.isTerminated()) System.getLogger("pp.camera").log(System.Logger.Level.WARNING,
                "PP writer timeout, pending="+pending+"; uncommitted pixels may be lost");
        return writer.isTerminated();
    }
}
