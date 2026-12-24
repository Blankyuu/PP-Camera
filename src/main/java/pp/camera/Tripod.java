package pp.camera;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import net.minecraft.util.Mth;

final class Tripod {
    private record Pose(double x,double y,double z,float yaw,float pitch,int mm,int w,int h){
        static Pose now(Minecraft mc,Lens lens){
            var p=mc.player;
            return new Pose(p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot(),lens.mm,
                    mc.getWindow().getWidth(),mc.getWindow().getHeight());
        }
        String difference(Pose p){
            return String.format(Locale.ROOT,"XYZ %+.2f %+.2f %+.2f   ↔ %+.1f° ↕ %+.1f°  %s",
                x-p.x,y-p.y,z-p.z,Mth.wrapDegrees(yaw-p.yaw),pitch-p.pitch,mm==0?"MC":mm+"mm");
        }
    }
    private Pose locked,reference;
    private double vertical,horizontal;
    private net.minecraft.world.phys.Vec3 eye;
    boolean projectionChanged(Minecraft mc,Lens lens){
        return fixed()&&(!lens.valid()||!lens.measured||Math.abs(vertical-lens.vertical)>.01||
            Math.abs(horizontal-lens.horizontal)>.01||
            eye.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>1e-6);
    }
    private ResourceLocation texture;
    private boolean requested;
    private String note="";
    boolean fixed(){return locked!=null;}
    boolean showing(){return texture!=null;}
    void toggle(Minecraft mc,Lens lens){
        if(fixed()){locked=null;return;}
        if(usable(mc)&&lens.valid()&&lens.measured){
            locked=Pose.now(mc,lens);note="";
            vertical=lens.vertical;horizontal=lens.horizontal;
            eye=mc.gameRenderer.getMainCamera().getPosition();
        }
        else note="rigFail";
    }
    private boolean usable(Minecraft mc){
        return mc.player!=null&&mc.player.isAlive()&&mc.player.hurtTime==0&&mc.player.onGround()&&!mc.player.isPassenger()
            &&mc.options.getCameraType().isFirstPerson()&&mc.getCameraEntity()==mc.player&&mc.screen instanceof Finder
            &&mc.isWindowActive()&&mc.getOverlay()==null;
    }
    boolean interrupted(Minecraft mc,Lens lens){
        return fixed()&&(!usable(mc)||!locked.equals(Pose.now(mc,lens)));
    }
    void close(){
        generation++;requested=false;locked=null;reference=null;note="";
        if(texture!=null)Minecraft.getInstance().getTextureManager().release(texture);
        texture=null;
    }
    private final java.util.concurrent.ExecutorService io=new java.util.concurrent.ThreadPoolExecutor(
        0,1,10,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(1),
        Thread.ofPlatform().name("PP view").daemon().factory());
    private Object world;
    private Path file;
    private long generation;
    private boolean busy;
    private Path slot(Minecraft mc)throws IOException{
        if(mc.getSingleplayerServer()==null||mc.level==null||busy)throw new IOException();
        if(world!=mc.level){
            world=mc.level;
            file=mc.gameDirectory.toPath().resolve("config/pp_camera_views").resolve(UUID.randomUUID()+".view");
        }
        return file;
    }
    void session(){close();world=null;file=null;}
    private record Guide(Pose pose,int[] pixels){}
    private void submit(Minecraft mc,java.util.concurrent.Callable<Guide> work){
        long id=generation;
        busy=true;
        try{io.execute(()->{
            Guide result=null;boolean ok=false;
            try{result=work.call();ok=true;}catch(Exception|OutOfMemoryError ignored){}
            Guide g=result;boolean success=ok;
            mc.execute(()->{
                busy=false;
                if(generation!=id||mc.level!=world)return;
                note="rigFail";
                if(!success)return;
                hide();
                if(g==null){note="rigSaved";return;}
                try{
                    texture=CameraTextures.upload("pp_guide",SIDE,SIDE,(x,y)->g.pixels[y*SIDE+x]);
                    reference=g.pose;note="";
                }catch(RuntimeException|OutOfMemoryError ignored){}
            });
        });}catch(RuntimeException|Error ex){busy=false;throw ex;}
    }
    void request(){if(fixed())requested=true;}
    private static final int SIDE=384;
    void capture(Minecraft mc,Lens lens){
        if(!requested)return;
        requested=false;
        if(!fixed()||!lens.valid()||interrupted(mc,lens))return;
        var p=locked;
        try{
            if((long)p.w*p.h>16000000)throw new IOException();
            Path dest=slot(mc);
            var image=CaptureReadback.read(mc.getMainRenderTarget(),p.w,p.h);
            try{submit(mc,()->{
            try(image){
            Files.createDirectories(dest.getParent());
            if(!Files.isDirectory(dest.getParent(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
            Path tmp=Files.createTempFile(dest.getParent(),"rig",".tmp");
            try{
                try(
                    var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))){
                    out.writeInt(0x50505631);
                    out.writeDouble(p.x);out.writeDouble(p.y);out.writeDouble(p.z);
                    out.writeFloat(p.yaw);out.writeFloat(p.pitch);
                    out.writeInt(p.mm);out.writeInt(p.w);out.writeInt(p.h);
                    for(int y=0;y<SIDE;y++)for(int x=0;x<SIDE;x++)
                        out.writeInt(image.getPixelRGBA(x*p.w/SIDE,y*p.h/SIDE)|0xff000000);
                }
                Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                return null;
            }finally{Files.deleteIfExists(tmp);}}
            });}catch(RuntimeException|Error e){image.close();throw e;}
        }catch(IOException|RuntimeException|OutOfMemoryError e){note="rigFail";}
    }
    private void hide(){
        if(texture!=null)Minecraft.getInstance().getTextureManager().release(texture);
        texture=null;reference=null;
    }
    void guide(Minecraft mc){
        note="";
        if(showing()){hide();return;}
        try{Path dest=slot(mc);submit(mc,()->{
        if(!Files.isDirectory(dest.getParent(),LinkOption.NOFOLLOW_LINKS)||Files.size(dest)!=48+SIDE*SIDE*4)throw new IOException();
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(dest,LinkOption.NOFOLLOW_LINKS)))){
            if(in.readInt()!=0x50505631)throw new IOException();
            var p=new Pose(in.readDouble(),in.readDouble(),in.readDouble(),in.readFloat(),in.readFloat(),in.readInt(),in.readInt(),in.readInt());
            if(!Double.isFinite(p.x+p.y+p.z)||!Float.isFinite(p.yaw+p.pitch)||Math.abs(p.pitch)>90||p.mm!=0&&(p.mm<24||p.mm>200)||p.w<1||p.h<1||(long)p.w*p.h>16000000)throw new IOException();
            int[] data=new int[SIDE*SIDE];
            for(int i=0;i<data.length;i++)data[i]=in.readInt();
            return new Guide(p,data);
        }});
        }catch(IOException|RuntimeException|OutOfMemoryError e){note="rigFail";}
    }
    void draw(Minecraft mc,Lens lens,GuiGraphics g,int w,int h){
        if(showing()){
            if("rigRatio".equals(note))note="";
            var current=Pose.now(mc,lens);
            if((long)reference.w*current.h==(long)reference.h*current.w){
                RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
                try{
                    g.setColor(1,1,1,.35f);
                    g.blit(texture,0,0,w,h,0f,0f,SIDE,SIDE,SIDE,SIDE);
                }finally{g.setColor(1,1,1,1);RenderSystem.disableBlend();}
            }else note="rigRatio";
            g.drawCenteredString(mc.font,reference.difference(current),w/2,h-80,0xffffdd88);
        }
        if(!note.isEmpty())g.drawCenteredString(mc.font,Component.translatable("pp_camera."+note),w/2,h-93,-1);
    }
}
