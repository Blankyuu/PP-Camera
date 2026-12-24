package pp.camera;

import java.nio.file.*;
import java.util.function.Consumer;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;
import com.mojang.logging.LogUtils;
import net.minecraft.client.*;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import static pp.camera.Exposure.Phase.*;

@Mod(value="pp_camera", dist=Dist.CLIENT)
public final class Camera {
    final KeyMapping shutter=key("shoot",GLFW.GLFW_KEY_F8);
    final KeyMapping mode=key("mode",GLFW.GLFW_KEY_F7);
    final KeyMapping finder=key("finder",GLFW.GLFW_KEY_F6);
    final KeyMapping zoomIn=key("zoomIn",GLFW.GLFW_KEY_KP_ADD),
            zoomOut=key("zoomOut",GLFW.GLFW_KEY_KP_SUBTRACT),
            zoomReset=key("zoomReset",GLFW.GLFW_KEY_KP_0);
    final Tripod rig=new Tripod();
    final Lens lens=new Lens();
    final Settings settings=new Settings(FMLPaths.CONFIGDIR.get().resolve("pp_camera.properties"));
    final SelfTimer timer=settings.timer;
    private final Exposure job=new Exposure();
    private Photo photo;
    private static final SaveService SAVES=new SaveService(3);
    private final CaptureWindow window=new CaptureWindow();
    boolean pending(){ return window.pending(); }
    // Each queued config is a full snapshot for the singleton camera. Only the newest is needed.
    private static final ThreadPoolExecutor CONFIG=new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),Thread.ofPlatform().daemon(true).name("PP Camera settings").factory(),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    public static void closeWriter(){
        CONFIG.shutdown();
        SAVES.close();
        Darkroom.shutdown();
        try {
            if(!CONFIG.awaitTermination(500,TimeUnit.MILLISECONDS))
                LogUtils.getLogger().warn("PP Camera settings still pending on exit");
        } catch(InterruptedException e){ Thread.currentThread().interrupt(); }
    }
    private Settings.Choice armed;
    private String meterMode="manual";
    private boolean scanned;
    private Object sessionLevel;
    boolean aaOutput(Mode selected){
        return selected==Mode.HIGH && (job.busy()?shot!=null && shot.aa():settings.current().highAA());
    }
    private SaveService.Task shot;
    private long activeNs, sampleStart, nextMeter, waitStart, waitNs;
    private int meterWidth,meterHeight;
    private int meterTexture;
    private Object meterLevel;
    private Finder meterOwner;
    void forgetMeter(){
        meter.invalidate();
        meter.unavailable="refreshing";
        meterLevel=null;
        meterOwner=null;
    }
    boolean meterMatches(Finder finder){
        var mc=Minecraft.getInstance();
        var target=mc.getMainRenderTarget();
        return mc.screen==finder && finder==meterOwner && mc.level==meterLevel &&
            meterWidth==target.width && meterHeight==target.height && meterTexture==target.getColorTextureId();
    }
    private Component lastTiming;
    private void endWait(long now){
        if(waitStart!=0) waitNs+=now-waitStart;
        waitStart=0;
    }
    final Meter meter=new Meter();
    private ResourceLocation thumb;
    private int thumbW,thumbH;
    private long thumbUntil;
    private CenterCrop crop;
    private Photo.Report savedReport;
    Photo.Report report(){ return canInspect()?savedReport:null; }
    private ResourceLocation detail;
    private boolean detailPair;

    boolean canInspect(){ return crop!=null && !locked(); }
    boolean canCompare(){ return canInspect() && detail!=null && detailPair; }
    boolean inspect(){
        if(!canInspect()) return false;
        if(detail!=null) return true;
        if(crop.before()!=null && uploadDetail(true)) return true;
        if(uploadDetail(false)) return true;
        message("detailFailed");
        return false;
    }
    private boolean uploadDetail(boolean pair){
        var source=crop;
        try {
            int w=source.width(),h=source.height();
            detail=CameraTextures.upload("pp_camera_center",w,h*(pair?2:1),(x,y)->
                y<h?source.abgr()[y*w+x]:source.before()[(y-h)*w+x]);
            detailPair=pair;
            return true;
        } catch(RuntimeException | OutOfMemoryError e){
            LogUtils.getLogger().warn("PP Camera detail upload failed, pair={}",pair,e);
            return false;
        }
    }
    void drawDetail(GuiGraphics g,boolean before){
        before &= detailPair;
        var win=Minecraft.getInstance().getWindow();
        int w=win.getWidth(),h=win.getHeight();
        var r=crop.fit(w,h);
        float scale=(float)(1/win.getGuiScale());
        g.pose().pushPose();
        try {
            g.pose().scale(scale,scale,1);
            g.fill(0,0,w,h,0xeb081015);
            g.fill(r.x()-2,r.y()-2,r.x()+r.width()+2,r.y()+r.height()+2,0xff77e7ce);
            g.blit(detail,r.x(),r.y(),r.width(),r.height(),(float)r.u(),(float)r.v()+(before?crop.height():0),
                r.width(),r.height(),crop.width(),crop.height()*(detailPair?2:1));
        } finally { g.pose().popPose(); }
        if(r.y()<22*win.getGuiScale()) return;
        var font=Minecraft.getInstance().font;
        int mid=g.guiWidth()/2;
        var title=label(before?"beforeCenter":"center",crop.sourceWidth(),crop.sourceHeight()).copy();
        if(!before && savedReport!=null){
            var a=savedReport;
            title.append("  "+a.halfStops()*.5+" EV");
            var stats=label("report",Finder.percent(a.dark(),a.total()),Finder.percent(a.sourceWhite(),a.total()),
                Finder.percent(a.clipped(),a.total()));
            if(font.width(stats)<=g.guiWidth()-4)
                g.drawCenteredString(font,stats,mid,g.guiHeight()-21,a.clipped()>0?0xffffaa82:0xff77e7ce);
        }
        g.drawCenteredString(font,title,mid,8,before?0xffffcc77:0xff77e7ce);
        g.drawCenteredString(font,label(detailPair?(before?"releaseBefore":"holdBefore"):"back"),mid,g.guiHeight()-10,-1);
    }
    private void clearThumb(){
        crop=null;
        savedReport=null;
        if(detail!=null) Minecraft.getInstance().getTextureManager().release(detail);
        detail=null;
        detailPair=false;
        if(thumb!=null) Minecraft.getInstance().getTextureManager().release(thumb);
        thumb=null;
    }
    private void thumbnail(Photo shot){
        clearThumb();
        double scale=160.0/Math.max(shot.width,shot.height);
        thumbW=Math.max(1,(int)(shot.width*scale));
        thumbH=Math.max(1,(int)(shot.height*scale));
        thumb=CameraTextures.upload("pp_camera_last",thumbW,thumbH,(x,y)->
            shot.abgr(y*shot.height/thumbH*shot.width+x*shot.width/thumbW));
        thumbUntil=System.nanoTime()+5_000_000_000L;
    }
    void drawThumb(GuiGraphics g,int right,int bottom){
        if(thumb==null || locked() || !(Minecraft.getInstance().screen instanceof Finder) && System.nanoTime()>thumbUntil) return;
        int w=thumbW/2+1,h=thumbH/2+1;
        if(lastTiming!=null && g.guiWidth()>=400){
            var font=Minecraft.getInstance().font;
            int x=right-w-7-font.width(lastTiming);
            g.fill(x-3,bottom-13,right-w-4,bottom+1,0xe00c171f);
            g.drawString(font,lastTiming,x,bottom-10,-1);
        }
        g.fill(right-w-2,bottom-h-2,right+2,bottom+2,0xff77e7ce);
        g.blit(thumb,right-w,bottom-h,w,h,0f,0f,thumbW,thumbH,thumbW,thumbH);
    }
    // Package-private I/O seams for the isolated development driver.
    Path output;
    Consumer<Path> afterDng;
    Consumer<NativeImage> onSample;
    private int[] first;
    private ResourceLocation preview;
    private int pw,ph;
    boolean replacing;
    int opacity=38;
    void fade(){ opacity=switch(opacity){case 38 -> 60; case 60 -> 80; case 80 -> 0; case 0 -> 20; default -> 38;}; }
    private Component timed(String key){
        return label("timer",label(key),job.seconds(System.nanoTime()));
    }
    private volatile long usableDisk=Long.MAX_VALUE;
    private long diskChecked;
    private CompletableFuture<Void> diskProbe;
    private Frame frame;
    private boolean requested, timerCancelled;
    private long inputNs, inputNumber, sequence;
    private void event(long number,String state){
        LogUtils.getLogger().info("PP input={} frame={} ns={} state={}",number,renderFrame,System.nanoTime(),state);
    }
    private long arrival(String source){
        long n=++sequence;
        event(n,"arrival-"+source);
        return n;
    }
    void rejectPress(String why){
        event(arrival("finder"),"reject-"+why);
        message("pressRejected");
    }
    private CaptureTrace trace;
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private Component notice=label("ready");
    private Path result;
    private long renderFrame;
    private record Frame(boolean hidden, Exposure.Plan plan) {}

    public Camera(IEventBus bus, net.neoforged.fml.ModContainer mod){
        mod.registerExtensionPoint(net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
            (container,parent)->new AboutScreen(parent,container.getModInfo().getVersion().toString()));
        settings.endSession(); // Start safely even when an older config selected a complex mode.
        bus.addListener(this::keys);
        var events=NeoForge.EVENT_BUS;
        events.addListener(this::before);
        events.addListener(EventPriority.LOWEST,lens::fov);
        events.addListener(lens::projection);
        events.addListener((RenderLevelStageEvent e)->{
            if(e.getStage()==RenderLevelStageEvent.Stage.AFTER_LEVEL&&Minecraft.getInstance().screen instanceof Finder f)
                f.validateSubject();
        });
        events.addListener((RenderLevelStageEvent e)->{
            if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL||!capturing())return;
            if(photo.professional){
                try{
                    if(photo.depthFrame!=null)throw new IllegalStateException("multiple views");
                    photo.depthFrame=DepthFrame.capture(Minecraft.getInstance(),new org.joml.Matrix4f(e.getProjectionMatrix()),
                            photo.width,photo.height,renderFrame);
                }catch(RuntimeException|OutOfMemoryError error){
                    photo.depthFrame=null;
                    photo.lensMm=-1;
                }
                return;
            }
            if(photo.blur==null)return;
            try{
                var p=new org.joml.Matrix4f(e.getProjectionMatrix());
                if(!Focus.perspective(p))throw new IllegalStateException();
                if(lens.focus.tracking){
                    if(!lens.focus.marker())throw new IllegalStateException();
                    photo.blur=new Defocus(lens);
                }
                photo.blur.read(Minecraft.getInstance(),p,photo.width,photo.height,renderFrame);
            }
            catch(RuntimeException|OutOfMemoryError bad){cancel();message("noDepth");}
        });
        events.addListener(EventPriority.HIGHEST,this::read);
        events.addListener(this::after);
        events.addListener(this::logout);
        events.addListener(this::keyRepeat);
        events.addListener(this::hand);
        events.addListener(this::outline);
    }
    private void outline(RenderHighlightEvent.Block event){
        if(Minecraft.getInstance().screen instanceof Finder f && f.cleanView()) event.setCanceled(true);
    }
    private void hand(RenderHandEvent event){
        if(Minecraft.getInstance().screen instanceof Finder) event.setCanceled(true);
    }
    private void keyRepeat(InputEvent.Key event){
        if(event.getAction()!=GLFW.GLFW_REPEAT) return;
        for(var mapping:new KeyMapping[]{shutter,mode,finder})
            if(mapping.matches(event.getKey(),event.getScanCode())) mapping.consumeClick();
    }
    private static KeyMapping key(String id,int code){
        return new KeyMapping("key.pp_camera."+id,code,"category.pp_camera");
    }
    private void keys(RegisterKeyMappingsEvent event){
        event.register(shutter);
        event.register(mode);
        event.register(finder);
        event.register(zoomIn); event.register(zoomOut); event.register(zoomReset);
    }
    private void logout(ClientPlayerNetworkEvent.LoggingOut event){
        endSession();
    }
    private void endSession(){
        rig.session();lens.reset();window.leave();
        sessionLevel=null;
        armed=null;
        requested=false;
        clearThumb(); result=null; opacity=38; lastTiming=null; forgetMeter();
        cancel();
        settings.endSession();
        restore(Minecraft.getInstance());
        notice=label("ready");
    }
    boolean waiting(){ return job.phase()==WAITING; }
    boolean reviewing(){ return job.phase()==REVIEW; }
    Exposure.Plan plan(){
        if(job.busy()) return job.plan();
        var mc=Minecraft.getInstance();
        var win=mc.getWindow();
        return new Exposure.Plan(settings.mode(),win.getWidth(),win.getHeight(),mc.level,System.nanoTime());
    }
    boolean shortRisk(){
        var p=plan();
        return lens.duration==66_666_667L&&(long)p.w()*p.h()>4_000_000;
    }
    String limit(){
        if(job.busy()) return "";
        var mc=Minecraft.getInstance();
        long now=System.nanoTime();
        if((diskProbe==null || diskProbe.isDone()) && (diskChecked==0 || now-diskChecked>3_000_000_000L)){
            diskChecked=now;
            var dir=mc.gameDirectory.toPath();
            diskProbe=CompletableFuture.runAsync(()->{
                try { usableDisk=Files.getFileStore(dir).getUsableSpace(); }
                catch(java.io.IOException ignored){ usableDisk=Long.MAX_VALUE; }
            });
        }
        var p=plan();
        var rt=Runtime.getRuntime();
        int max=GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        if((long)p.w()*p.h()>16_000_000) return label("mp").getString();
        if(p.w()>max || p.h()>max) return label("texture").getString();
        if(!p.fits(max,rt.maxMemory()-rt.totalMemory()+rt.freeMemory())) return label("memory").getString();
        if(p.mode()==Mode.HIGH || p.mode()==Mode.SINGLE && settings.current().nativeOffscreen()){
            String reason=Offscreen.restriction(mc);
            if(!reason.isEmpty()) return label(reason).getString();
        }
        if(lens.duration>0&&(!canDelay()||pending()||!rig.fixed()))return label("timeNeed").getString();
        if(lens.aperture>0){
            if((long)p.w()*p.h()>4_000_000)return label("depthSize").getString();
            if(!Offscreen.restriction(mc).isEmpty())return label("depthShader").getString();
            if(pending())return label("depthBusy").getString();
            if(lens.focus.pending||lens.focus.lost)return label("noDepth").getString();
        }
        if(lens.aperture>0&&lens.focus.z>0&&lens.focus.z*1000<=lens.mm)return label("tooNear").getString();
        if(lens.aperture>0&&(!canDelay()||lens.mm==0||!(lens.focus.z>=.2&&lens.focus.z*1000>lens.mm)||settings.current().syncDng()))return label("noDepth").getString();
        if(p.diskBytes()>usableDisk) return label("disk").getString();
        String blocked=window.limit(p,settings.current(),rt.maxMemory(),rt.maxMemory()-rt.totalMemory()+rt.freeMemory(),usableDisk);
        if(!blocked.isEmpty()) return label(blocked).getString();
        return "";
    }
    void retake(){
        if(requested) return;
        if(waiting()) replacing=!replacing;
        else if(reviewing()){
            try {
                photo.restoreFirst(first);
                endWait(System.nanoTime());
                job.discardSecond();
                updatePreview();
                waitStart=System.nanoTime();
            } catch(RuntimeException | OutOfMemoryError e){ fail(e); }
        }
    }
    private void releasePreview(){
        if(preview!=null) Minecraft.getInstance().getTextureManager().release(preview);
        preview=null;
    }
    private void updatePreview(){
        releasePreview();
        double scale=Math.min(1,960.0/Math.max(photo.width,photo.height));
        pw=Math.max(1,(int)(photo.width*scale));
        ph=Math.max(1,(int)(photo.height*scale));
        boolean reference=waiting() && settings.current().halfStops()==0;
        preview=CameraTextures.upload("pp_camera_preview",pw,ph,(x,y)->{
            int pixel=(y*photo.height/ph)*photo.width+x*photo.width/pw;
            return reference?first[pixel]|0xff000000:photo.abgr(pixel);
        });
    }
    void drawPreview(GuiGraphics g,int w,int h){
        if(preview==null || !(waiting() || reviewing())) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            g.setColor(1,1,1,waiting()?opacity/100f:1);
            g.blit(preview,0,0,w,h,0f,0f,pw,ph,pw,ph);
        } finally {
            g.setColor(1,1,1,1);
            RenderSystem.disableBlend();
        }
    }
    boolean capturing(){ return frame!=null && photo!=null && !readBack; }
    private boolean readBack;
    private String series="";
    private int remaining;
    private long due;
    boolean seriesActive(){return remaining>0;}
    void interval(){
        if(locked())return;
        if(!rig.fixed()||!canDelay()||timer.delay()!=0||pending()||lens.duration!=0||lens.aperture!=0||
           usableDisk==Long.MAX_VALUE||usableDisk<plan().diskBytes()*3||!limit().isEmpty()){
            message("intervalNeed");return;
        }
        series="_S"+java.util.UUID.randomUUID();
        remaining=3;due=System.nanoTime();
    }
    boolean locked(){ return seriesActive()||job.busy() || requested || timer.running(); }
    boolean canDelay(){ return settings.mode()==Mode.SINGLE && !settings.current().nativeOffscreen() && !job.busy(); }
    private Component countdown(){ return label("countdown",timer.seconds(System.nanoTime()),mode.getTranslatedKeyMessage()); }
    boolean writing(){ return job.phase()==WRITING; }
    boolean hasThumbnail(){ return thumb!=null; }
    Path lastResult(){ return result; }
    boolean hasResult(){ return result!=null; }
    void openResult(){
        if(result!=null) net.minecraft.Util.getPlatform().openFile(result.getParent().toFile());
    }
    boolean conflicts(KeyMapping key){
        if(key.isUnbound()) return false;
        for(var other:Minecraft.getInstance().options.keyMappings)
            if(key!=other && key.same(other)) return true;
        return false;
    }
    boolean conflict(){
        for(var ours:new KeyMapping[]{finder,shutter,mode,zoomIn,zoomOut,zoomReset})
            for(var other:Minecraft.getInstance().options.keyMappings)
                if(ours!=other && !ours.isUnbound() && ours.same(other)) return true;
        return false;
    }
    Component status(){
        if(seriesActive())return label("sequence",remaining);
        if(timer.running()) return countdown();
        return switch(job.phase()){
            case SAMPLING -> photo!=null&&photo.targetNs>0?Component.literal(photo.coveredNs/1000000+" ms / "+lens.shutter()):label("progress",job.frames(),job.plan().mode().frames);
            case REVIEW -> timed("review");
            case WAITING -> timed(replacing?"replace":"align");
            case WRITING -> label("busy");
            default -> notice;
        };
    }
    void changed(){
        if(!canDelay()) timer.cancel();
        settings.save(CONFIG);
        if(!locked()) notice=label(aaOutput(settings.mode())?"aaNotice":settings.mode().id);
    }
    void reject(){
        String reason=limit();
        if(!reason.isEmpty())notice=Component.literal(reason);
    }
    private boolean proRequest;
    void negative(){
        if(requested){rejectPress("pending");return;}
        if(locked()||timer.delay()!=0||timerCancelled||!canDelay()||pending()||lens.aperture!=0||lens.duration!=0){
            message("zNeed");return;
        }
        shoot();
        proRequest=requested;
    }
    private String layerLimit(Exposure.Plan p){
        if(!canDelay()||timer.delay()!=0||pending()||lens.aperture!=0||lens.duration!=0||rig.fixed()||
            !(Minecraft.getInstance().screen instanceof Finder))return label("zNeed").getString();
        if((long)p.w()*p.h()>DepthFrame.LIMIT)return label("depthSize").getString();
        if(!Offscreen.restriction(Minecraft.getInstance()).isEmpty())return label("depthShader").getString();
        if(usableDisk==Long.MAX_VALUE||usableDisk<p.diskBytes()+Negative.extra(p.w(),p.h()))return label("disk").getString();
        var rt=Runtime.getRuntime();
        if(rt.maxMemory()-rt.totalMemory()+rt.freeMemory()<p.heapBytes()+16L*p.w()*p.h())return label("memory").getString();
        return "";
    }
    void shoot(){
        request(arrival("finder"));
    }
    private void request(long n){
        if(requested || seriesActive() || timer.running() || timerCancelled ||
                (job.busy() && !waiting() && !reviewing())){
            event(n,"reject-busy");
            message("pressRejected");
            return;
        }
        proRequest=false;
        inputNumber=n;
        inputNs=System.nanoTime();
        requested=true;
        event(n,"pending");
    }
    void cycle(){
        if(writing()){ message("busy"); return; }
        if(replacing){ replacing=false; return; }
        if(locked()){ cancel(); return; }
        Mode[] modes=Mode.values();
        settings.select(modes[(settings.mode().ordinal()+1)%modes.length]);
        changed();
        message(aaOutput(settings.mode())?"aaNotice":settings.mode().id);
    }
    private boolean sampleProjection(){
        String view=lens.measured?lens.description():"unavailable";
        if(rig.projectionChanged(Minecraft.getInstance(),lens)||!lens.valid()||shot.parameters().mode().frames>1&&(!lens.measured||
                !shot.view().equals("unavailable")&&!shot.view().equals(view)))return false;
        shot=shot.projection(view);
        return true;
    }
    void toggleRig(){
        if(rig.fixed()&&locked()){leaveLens();return;}
        lens.advance(true);
        rig.toggle(Minecraft.getInstance(),lens);
        notice=label(rig.fixed()?"rigLocked":"ready");
    }
    void leaveLens(){
        if((lens.mm!=0||rig.fixed())&&locked()&&!writing())cancel();
        remaining=0;rig.close();lens.reset();
    }
    void cancelTask(){if(!writing())cancel();}
    private void cancel(){
        proRequest=false;
        if(seriesActive()){remaining=0;message("cancel");}
        boolean counting=timer.running();
        if(counting || requested && timer.delay()>0) timerCancelled=true;
        timer.cancel();
        armed=null;
        if(job.active() || requested || counting){
            event(inputNumber,"cancel");
            job.cancel();
            requested=false;
            replacing=false; photo=null; first=null; releasePreview();
            message("cancel");
        }
    }
    private static boolean drain(KeyMapping mapping){
        if(!mapping.consumeClick()) return false;
        while(mapping.consumeClick()) {}
        return true;
    }
    private Settings.Choice captureSettings(Minecraft mc){
        meterMode=mc.screen instanceof Finder f?f.meteringState():"manual";
        return mc.screen instanceof Finder f?f.freeze():settings.snapshot();
    }
    private static boolean usable(Minecraft mc){
        return mc.level!=null && mc.player!=null && (mc.screen==null || mc.screen instanceof Finder)
            && mc.getOverlay()==null && mc.isWindowActive() && !mc.noRender;
    }
    private void before(RenderFrameEvent.Pre event){
        Minecraft mc=Minecraft.getInstance();
        renderFrame++;
        lens.focus.beginFrame();
        lens.applied=lens.measured=false;
        if(mc.screen instanceof Finder finderScreen&&(mc.getOverlay()!=null||sessionLevel!=mc.level||!mc.isWindowActive()))
            finderScreen.invalidateScene();
        if(rig.interrupted(mc,lens)){
            leaveLens();message("rigMoved");return;
        }
        if(!(mc.screen instanceof Finder)||!usable(mc)||!mc.player.isAlive())leaveLens();
        if(!scanned){
            SAVES.recover(mc.gameDirectory.toPath().resolve("screenshots/PP_Camera"));
            scanned=true;
        }
        if(sessionLevel!=null && sessionLevel!=mc.level) endSession();
        sessionLevel=mc.level;
        if(frame!=null){ restore(mc); cancel(); }
        boolean open=drain(finder), change=drain(mode), press=shutter.consumeClick();
        long firstPress=press?arrival("mapping"):0;
        int extra=0;
        while(shutter.consumeClick()){
            event(arrival("mapping"),"reject-same-frame");
            extra++;
        }
        if(extra>0 && mc.player!=null)
            mc.player.displayClientMessage(label("extraPress",extra),false);
        drain(zoomIn); drain(zoomOut); drain(zoomReset);
        lens.advance(locked()||rig.fixed()||press||requested);
        if(open && conflicts(finder)){open=false;message("conflict");}
        if(change && conflicts(mode)){change=false;message("conflict");}
        if(press && conflicts(shutter)){
            event(firstPress,"reject-conflict");
            press=false;
            message("conflict");
        }
        if(press && (timerCancelled || !usable(mc) || mc.screen!=null || open || change)){
            event(firstPress,"reject-context");
            press=false;
            if(mc.player!=null)message("pressRejected");
        }
        if(timerCancelled){
            timerCancelled=false;
            requested=false;
            press=false;
        }
        if(!usable(mc) || change && (timer.running() || requested && timer.delay()>0)){
            cancel();
            return;
        }
        var win=mc.getWindow();
        int width=win.getWidth(), height=win.getHeight();
        long now=System.nanoTime();
        if(job.active() && !job.valid(mc.level,width,height,now)){ cancel(); return; }
        if(mc.screen==null){
            if(open) mc.setScreen(new Finder(this,finder.isDown()));
            else if(change){ cycle(); return; }
            else if(press && reviewing()){event(firstPress,"review");mc.setScreen(new Finder(this));}
            else if(press) request(firstPress);
        }
        if(seriesActive()&&now>=due){
            if(usableDisk==Long.MAX_VALUE||!rig.fixed()||now-due>300000000L||pending()||!canDelay()||!limit().isEmpty()){
                remaining=0;message("intervalStop");return;
            }
            requested=true;inputNumber=arrival("series");inputNs=now;
        }
        if(writing()) return;
        if(!timer.running() && !canDelay()) timer.cancel();
        boolean professional=requested&&proRequest;
        proRequest=false;
        if(professional){
            String reason=layerLimit(plan());
            if(!reason.isEmpty()){
                requested=false;
                notice=Component.literal(reason);
                event(inputNumber,"limit-feedback");
                mc.player.displayClientMessage(notice,true);
                return;
            }
        }
        Settings.Choice firing=null;
        if(timer.running() || requested && timer.delay()>0){
            if(!timer.running()){
                String reason=limit();
                if(!reason.isEmpty()){
                    requested=false;
                    notice=Component.literal(reason);
                    event(inputNumber,"limit-feedback");
                mc.player.displayClientMessage(notice,true);
                    return;
                }
                clearThumb();
            }
            if(!timer.running()) armed=captureSettings(mc);
            var action=timer.frame(requested,now,mc.level,width,height,true,canDelay());
            requested=false;
            if(action==SelfTimer.Action.CANCEL){ message("cancel"); return; }
            if(action!=SelfTimer.Action.FIRE) return;
            firing=armed;
            armed=null;
            requested=true;
        }
        try {
            if(requested){
                requested=false;
                if(reviewing()){ endWait(now); job.confirm(); save(mc,job.plan()); return; }
                if(waiting()){ endWait(now); job.resume(replacing,now); }
                else if(!job.active()){
                    var plan=new Exposure.Plan(settings.mode(),width,height,mc.level,now);
                    String reason=limit();
                    if(!reason.isEmpty()){
                        remaining=0;job.fail();
                        notice=Component.literal(reason);
                        event(inputNumber,"limit-feedback");
                mc.player.displayClientMessage(notice,true);
                        return;
                    }
                    if(professional){
                        firing=captureSettings(mc);
                        if(firing.halfStops()!=0||firing.syncDng()){message("zNeed");return;}
                    }
                    clearThumb();
                    lastTiming=null;
                    job.start(plan);
                    trace=new CaptureTrace(inputNs);
                    activeNs=waitNs=waitStart=0;
                    shot=new SaveService.Task(java.util.UUID.randomUUID(),
                            firing==null?captureSettings(mc):firing,plan.w(),plan.h());
                    event(inputNumber,"accepted-"+shot.id());
                    // Keep limits and memory estimates on the full 2x render, even for native-size output.
                    long allocationStart=System.nanoTime();
                    photo=new Photo(shot.aa()?plan.width():plan.w(),shot.aa()?plan.height():plan.h(),shot.stops(),shot.sync(),
                            !shot.offscreen()&&plan.mode()==Mode.SINGLE&&lens.duration==0);
                    photo.professional=professional;
                    photo.lensMm=lens.mm;
                    photo.metering=meterMode;
                    String restriction=Offscreen.restriction(mc);
                    photo.opticsState=restriction.isEmpty()?"clear":restriction;
                    if(seriesActive()){
                        photo.series=series+"_"+(4-remaining);
                        remaining--;due=now+2000000000L;
                    }
                    photo.targetNs=lens.duration;
                    if(photo.targetNs>0)LogUtils.getLogger().debug("Exposure {} allocationNs={}",shot.id(),System.nanoTime()-allocationStart);
                    if(lens.aperture>0)photo.blur=new Defocus(lens);
                }
            }
            if(job.phase()!=SAMPLING) return;
            var p=job.plan();
            sampleStart=now;
            frame=new Frame(mc.options.hideGui,p);
            readBack=false;
            mc.options.hideGui=true;
            if(shot.offscreen()){
                Offscreen.capture(mc,p.w(),p.h(),image->{
                    if(!sampleProjection())throw new IllegalStateException("Lens projection unavailable");
                    if(onSample!=null) onSample.accept(image);
                    if(shot.aa()) photo.addBox2x(image.getWidth(),image.getHeight(),i->image.getPixelRGBA(i%p.w(),i/p.w()));
                    else photo.add(i->image.getPixelRGBA(i%p.w(),i/p.w()));
                });
                readBack=true;
                restore(mc);
                activeNs+=System.nanoTime()-sampleStart;
                job.sampled();
                save(mc,p);
            }
        } catch(RuntimeException | OutOfMemoryError e){ restore(mc); fail(e); }
    }
    private void restore(Minecraft mc){
        if(frame==null) return;
        mc.options.hideGui=frame.hidden();
        frame=null;
    }
    // GuiLayerManager fires this after world post-processing, before HUD and Screen.
    // Never fall back to the finished GUI if another renderer bypasses the hook.
    private void read(RenderGuiEvent.Pre event){
        Minecraft mc=Minecraft.getInstance();
        if(mc.screen instanceof Finder) event.setCanceled(true);
        if(rig.projectionChanged(mc,lens)){
            leaveLens();message("rigMoved");return;
        }
        if(!capturing()){
            if(!locked())rig.capture(mc,lens);
            if(!locked() && mc.isWindowActive() && mc.screen instanceof Finder finder && (finder.metering()||finder.adviceRequested())){
                var target=mc.getMainRenderTarget();
                if(!meterMatches(finder)){
                    forgetMeter();
                    meterOwner=finder;
                    meterLevel=mc.level;
                    meterTexture=target.getColorTextureId();
                    meterWidth=target.width;
                    meterHeight=target.height;
                }
                if(System.nanoTime()>=nextMeter){
                    nextMeter=System.nanoTime()+500_000_000L;
                    meter.invalidate();
                    if((long)target.width*target.height>MeterReadback.MAX_PIXELS) meter.unavailable="unavailable";
                    else if(!MeterReadback.read(target,meter,settings.current().halfStops())) meter.unavailable="meterFailed";
                    else meter.unavailable="refreshing";
                    if(finder.automatic())finder.meterUpdated();
                }
            } else if(meterOwner!=null) forgetMeter();
            if(mc.screen==null && !mc.options.hideGui){
                var gui=event.getGuiGraphics();
                drawThumb(gui,gui.guiWidth()-6,gui.guiHeight()-42);
            }
            if(timer.running() && mc.screen==null && !mc.options.hideGui){
                var g=event.getGuiGraphics();
                g.drawCenteredString(mc.font,countdown(),g.guiWidth()/2,10,0xffffcc77);
            }
            if(waiting() && mc.screen==null && !mc.options.hideGui){
                var g=event.getGuiGraphics();
                drawPreview(g,g.guiWidth(),g.guiHeight());
                g.drawCenteredString(mc.font,status(),g.guiWidth()/2,10,job.seconds(System.nanoTime())<=15?0xffff8050:-1);
            }
            return;
        }
        var p=frame.plan();
        if(!usable(mc) || mc.level!=p.level() || mc.getWindow().getWidth()!=p.w()
                || mc.getWindow().getHeight()!=p.h()){ cancel(); return; }
        long readStart=System.nanoTime();
        try(var image=CaptureReadback.read(mc.getMainRenderTarget(),p.w(),p.h())){
            long readEnd=System.nanoTime();
            if(image.getWidth()!=p.w() || image.getHeight()!=p.h()){ cancel(); return; }
            if(!sampleProjection()){cancel();message("lensMismatch");return;}
            if(photo.blur!=null&&(photo.blur.frame!=renderFrame||photo.blur.depth==null||photo.blur.mm!=lens.mm)){cancel();message("noDepth");return;}
            if(photo.professional&&(photo.depthFrame==null||photo.depthFrame.frame()!=renderFrame||
                    photo.lensMm!=lens.mm||!photo.depthFrame.matches(mc,p.w(),p.h())))photo.depthFrame=null;
            if(photo.professional)photo.displayReadNs=readEnd;
            long validated=System.nanoTime();
            photo.focus=lens.focus.info()+" z="+lens.focus.z+" ray="+lens.focus.ray+" x="+lens.focus.x+" y="+lens.focus.y+" ns="+lens.focus.stamp+(photo.blur==null?"":" f/"+photo.blur.aperture+" plane="+photo.blur.plane);
            if(onSample!=null) onSample.accept(image);
            if(p.mode()==Mode.DOUBLE && (photo.frames==0 || replacing)){
                if(first==null) first=new int[p.w()*p.h()];
                for(int i=0;i<first.length;i++) first[i]=image.getPixelRGBA(i%p.w(),i/p.w());
                photo.restoreFirst(first);
                replacing=false;
            } else if(photo.targetNs>0){
                long sampleNs=System.nanoTime();
                int[] pixels=image.getPixelsRGBA();
                long copied=System.nanoTime();
                try{
                    photo.integratePixels(sampleNs,pixels);
                    LogUtils.getLogger().debug("Exposure {} frame={} renderNs={} readNs={} copyNs={} integralNs={}",
                        shot.id(),photo.frames,readStart-sampleStart,readEnd-readStart,copied-sampleNs,System.nanoTime()-copied);
                }
                catch(IllegalStateException gap){
                    LogUtils.getLogger().warn("PP timed cancel id={} targetNs={} frames={} spanNs={} gapNs={}",
                        shot.id(),photo.targetNs,photo.frames,photo.spanNs(),photo.gapAt(sampleNs));
                    cancel();message("timeGap");return;
                }
            } else if(p.mode()==Mode.SINGLE)photo.takeSingle(image.getPixelsRGBA());
            else photo.add(i->image.getPixelRGBA(i%p.w(),i/p.w()));
            event(inputNumber,"sample-"+shot.id());
            trace.sample(readStart,readEnd,validated);
            readBack=true;
        } catch(RuntimeException | OutOfMemoryError e){ fail(e); }
    }
    private void after(RenderFrameEvent.Post event){
        if(frame==null) return;
        Minecraft mc=Minecraft.getInstance();
        var p=frame.plan();
        restore(mc);
        if(photo==null) return;
        if(!readBack || !usable(mc) || !job.valid(mc.level,mc.getWindow().getWidth(),
                mc.getWindow().getHeight(),System.nanoTime())){ cancel(); return; }
        activeNs+=System.nanoTime()-sampleStart;
        if(photo.targetNs>0)job.timed(photo.coveredNs==photo.targetNs);else job.sampled();
        if(waiting() || reviewing()){
            try {
                updatePreview();
                waitStart=System.nanoTime();
                message(waiting()?"again":"review");
                if(reviewing() && mc.screen==null) mc.setScreen(new Finder(this));
            } catch(RuntimeException | OutOfMemoryError e){ fail(e); }
        }
        if(writing()) save(mc,p);
    }
    private void save(Minecraft mc,Exposure.Plan p){
        first=null;
        releasePreview();
        Photo captured=photo;
        photo=null;
        long sampled=System.nanoTime();
        var saved=shot;
        var callback=afterDng;
        String timestamp=LocalDateTime.now().format(STAMP);
        Path directory=output!=null?output:mc.gameDirectory.toPath().resolve("screenshots/PP_Camera");
        long active=activeNs,waited=waitNs;
        boolean ordinary=!captured.professional&&CaptureWindow.ordinary(saved.parameters());
        CompletableFuture<SaveService.Receipt> future;
        try {
            LogUtils.getLogger().info("PP capture id={} captureNs={} activeNs={} waitNs={}",saved.id(),sampled-p.started(),activeNs,waitNs);
            future=SAVES.submit(saved,captured,directory,timestamp,p.diskBytes(),callback);
        } catch(RuntimeException e){ fail(e); return; }
        var ticket=window.accept(saved.id(),p);
        if(ordinary){job.finish(p,true);notice=label("savingQueue");}
        final long savedInput=inputNumber;
        event(savedInput,"queued-"+saved.id());
        trace.queued(saved.id(),ordinary);
        future.whenComplete((receipt,error)->{
            Throwable e=error!=null?error:receipt.failure();
            if(e!=null) LogUtils.getLogger().error("PP Camera save failed "+saved.id(),e);
            if(receipt!=null && receipt.metadataFailure()!=null)
                LogUtils.getLogger().warn("PP Camera metadata failed "+saved.id(),receipt.metadataFailure());
            mc.execute(()->{
                event(savedInput,(e!=null?"failed-":receipt.metadataFailure()!=null?"metadata-error-":"written-")+saved.id());
                if(captured.professional)event(savedInput,"depth-"+captured.layerSaved);
                if(!window.finish(ticket)) return;
                if(!ordinary && !job.finish(p,e==null)) return;
                if(!window.current(ticket) || mc.level!=p.level()) return;
                if(seriesActive()&&captured.series.startsWith(series+"_")&&
                        (e!=null||receipt==null||receipt.metadataFailure()!=null))remaining=0;
                if(receipt==null){ message("writeError",e.getClass().getSimpleName()); return; }
                Path base=receipt.base();
                String name=base.getFileName().toString();
                LogUtils.getLogger().info("PP Camera timing id={} queueNs={} workNs={} dngNs={} pngNs={} commitNs={} callbackWaitNs={}",
                    saved.id(),receipt.queueNs(),receipt.workNs(),captured.dngNs,captured.pngNs,captured.commitNs,
                    System.nanoTime()-receipt.finished());
                LogUtils.getLogger().info("PP Camera {} {}x{} frames={} capture={}ms save={}ms success={} active={}ms wait={}ms other={}ms EV={} scope={} source={} name={}{}",
                    p.mode().id,captured.width,captured.height,captured.frames,(sampled-p.started())/1000000,
                    (System.nanoTime()-sampled)/1000000,e==null,active/1000000,waited/1000000,
                    (sampled-p.started()-active-waited)/1000000,saved.stops()*.5,
                    saved.sync()?"PNG+DNG":"PNG",saved.offscreen()?"offscreen8":"main8",name,
                    saved.aa()?" input="+p.w()+"x"+p.h()+" filter=linear2x2":"");
                // Single FIFO writer. Keep the last successful file reachable even if the next write fails.
                if(e==null) result=base;
                if(!window.latest(ticket)){
                    if(e instanceof Photo.Partial) message("partial",name);
                    else if(e!=null) message("writeError",e.getClass().getSimpleName());
                    else if(receipt.metadataFailure()!=null) message("metadataError");
                    return;
                }
                if(e==null){
                    result=base;
                    settings.used(p.mode());
                    changed();
                    if(!settings.guided() && mc.screen==null)
                        message("findLast",finder.getTranslatedKeyMessage());
                    else message("saved",captured.width,captured.height);
                    lastTiming=p.mode()==Mode.DOUBLE?label("durations",active/1000000,waited/1000000):null;
                    try { thumbnail(captured); }
                    catch(RuntimeException | OutOfMemoryError ex){ LogUtils.getLogger().warn("Thumbnail unavailable",ex); }
                    crop=receipt.crop();
                    if(receipt.metadataFailure()!=null) message("metadataError");
                    if(captured.professional&&receipt.metadataFailure()==null)message(captured.layerSaved?"zSaved":"zFailed");
                    savedReport=captured.report();
                } else if(e instanceof Photo.Partial){
                    message("partial",name);
                } else message("writeError",e.getClass().getSimpleName());
            });
        });
    }
    private void fail(Throwable error){
        remaining=0;
        replacing=false; photo=null; first=null; releasePreview(); requested=false;
        job.fail();
        LogUtils.getLogger().error("PP Camera capture failed",error);
        message("error");
    }
    private static Component label(String key,Object... args){
        return Component.translatable("pp_camera."+key,args);
    }
    private void message(String key,Object... args){
        notice=label(key,args);
        var player=Minecraft.getInstance().player;
        if(player!=null) player.displayClientMessage(notice,true);
    }
}
