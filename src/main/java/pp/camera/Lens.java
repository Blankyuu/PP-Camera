package pp.camera;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.*;

final class Lens {
    final Focus focus=new Focus();
    long duration;
    String shutter(){return duration==0?"–":duration==66666667?"1/15 s":duration==250000000?"1/4 s":duration/1000000000+" s";}
    void cycleTime(){
        duration=duration==0?66666667:duration==66666667?250000000:duration==250000000?1000000000:duration==1000000000?2000000000:0;
        aperture=0;
    }
    double aperture;
    int mm;
    final Zoom zoom=new Zoom();
    void select(int request,boolean instant){
        mm=zoom.begin(mm,request,instant,System.nanoTime());
    }
    void advance(boolean stop){
        if(zoom.moving())mm=zoom.advance(mm,System.nanoTime(),stop);
    }
    void step(int delta,boolean instant){
        int base=zoom.target(mm);
        select(Math.clamp((base==0?35:base)+delta,24,200),instant);
    }
    double vertical,horizontal;
    boolean applied, measured;
    void reset(){duration=0;aperture=0;focus.clear();if(mm!=0||zoom.moving())select(0,true);applied=measured=false;}
    void cycle(){select(mm==0?35:mm<50?50:mm<85?85:0,true);}
    void fov(ViewportEvent.ComputeFov event){
        if(!event.usedConfiguredFov())return;
        var mc=Minecraft.getInstance();
        if(mm==0||!(mc.screen instanceof Finder)||!mc.isWindowActive()||mc.getOverlay()!=null||mc.player==null
                ||!mc.player.isAlive()||mc.player.isScoping()||!mc.options.getCameraType().isFirstPerson())return;
        var win=mc.getWindow();
        if(win.getWidth()<=0||win.getHeight()<=0)return;
        double target=Zoom.angle(Zoom.sensor(win.getWidth(),win.getHeight()),mm);
        if(!Double.isFinite(event.getFOV())||target>event.getFOV()+1e-6)return;
        event.setFOV(target);
        applied=true;
    }
    private int stableFrames;
    private long lastMotion;
    // A warning window only. Neither projection nor elapsed time proves shader history is clean.
    String status(Minecraft mc,long now){
        if(!valid())return "zoomLimit";
        if(zoom.moving())return "zoomMoving";
        if(!measured)return "zoomUnknown";
        if(lastMotion==0||stableFrames>=4&&now-lastMotion>=1_200_000_000L)return "";
        String restriction=Offscreen.restriction(mc);
        if("irisUnknown".equals(restriction))return "zoomUnknown";
        if("shader".equals(restriction)&&(stableFrames<4||now-lastMotion<250_000_000L))return "zoomHistory";
        return now-lastMotion<1_200_000_000L?"zoomStopped":"";
    }
    void projection(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        var p=event.getProjectionMatrix();
        double oldH=horizontal;
        horizontal=Math.toDegrees(2*Math.atan(1/p.m00()));
        double prior=vertical;
        vertical=Math.toDegrees(2*Math.atan(1/p.m11()));
        if(prior>0&&(Math.abs(vertical-prior)>.01||Math.abs(horizontal-oldH)>.01)){
            stableFrames=0;
            lastMotion=System.nanoTime();
        }else if(stableFrames<4)stableFrames++;
        measured=horizontal>0&&vertical>0;
        var mc=Minecraft.getInstance();
        if(mc.screen instanceof Finder&&(focus.pending||focus.tracking))focus.sample(mc,this,new org.joml.Matrix4f(p));
    }
    boolean valid(){
        if(mm==0)return true;
        var w=Minecraft.getInstance().getWindow();
        double h=Zoom.sensor(w.getWidth(),w.getHeight());
        return measured&&applied&&Math.abs(vertical-Zoom.angle(h,mm))<0.03
            &&Math.abs(horizontal-Zoom.angle(h*w.getWidth()/w.getHeight(),mm))<0.03;
    }
    private int shown=-1;
    private double shownH,shownV;
    private String description;
    String description(){
        int value=valid()?mm:-1;
        if(description==null||shown!=value||shownH!=horizontal||shownV!=vertical){
            shown=value;shownH=horizontal;shownV=vertical;
            description=String.format(Locale.ROOT,"%s H%.2f° V%.2f°",value==0?"MC":value>0?value+"mm":"!",horizontal,vertical);
        }
        return description;
    }
}
