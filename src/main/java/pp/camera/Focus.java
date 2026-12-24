package pp.camera;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static org.lwjgl.opengl.GL33C.*;
import java.util.Locale;

final class Focus {
    double x=.5,y=.5,z,ray;
    boolean pending,locked,tracking,lost;
    long stamp;
    String reason="";
    private final FocusWindow window=new FocusWindow();
    private boolean current;
    long selection;
    private double measured;

    Focus copy(){
        Focus f=new Focus();
        // A scene preset must not revive an identity or its stale focal plane.
        if(!tracking)f.restore(this);
        return f;
    }
    void restore(Focus f){
        clear();
        if(f.tracking)return;
        x=f.x;y=f.y;z=f.z;ray=f.ray;locked=f.locked;stamp=f.stamp;
        reason=f.reason;lost=f.lost;pending=f.pending;measured=f.measured;
    }
    void beginFrame(){current=false;}
    void clear(){
        selection++;window.clear();x=y=.5;z=ray=measured=0;stamp=0;
        pending=locked=tracking=lost=current=false;reason="";
    }
    void toggleTracking(){
        if(locked)return;
        boolean start=!tracking;
        double u=x,v=y;clear();
        if(start){tracking=true;aim(u,v);}
    }
    void toggleLock(){
        if(locked){locked=false;return;}
        if(!(z>0)||lost||pending)return;
        if(tracking){
            // Lock a manual plane only, never keep the entity or a tracking marker.
            double plane=z;clear();z=plane;
        }
        locked=true;
    }
    void aim(double u,double v){
        if(locked||!(u>=0&&u<1&&v>=0&&v<1))return;
        boolean follow=tracking;
        clear();tracking=follow;x=u;y=v;pending=true;
    }
    void manual(int step){
        if(locked)return;
        double d=z;
        clear();
        z=Math.clamp(Math.round((d==0||d>96?5:d)*10+step)/10.,.2,96);
    }
    boolean marker(){
        return tracking?current&&!lost&&ray>0:pending||ray>0||lost;
    }
    String display(){
        if(tracking&&!current)return "AF-C –";
        if(lost)return (tracking?"AF-C ! ":"AF-S ! ")+Component.translatable("pp_camera."+reason).getString();
        return info();
    }
    String info(){
        if(lost)return (tracking?"AF-C ! ":"AF-S ! ")+reason;
        if(pending)return tracking?"AF-C …":"AF-S …";
        if(ray==0)return (locked?"L ":"")+(z==Double.POSITIVE_INFINITY?"MF ∞":z>0?"MF Z "+String.format(Locale.ROOT,"%.2f m",z):"AF –");
        return String.format(Locale.ROOT,"%s%s Z %.2f / R %.2f m%s",locked?"L ":"",tracking?"AF-C":"AF-S",measured,ray,
            tracking?String.format(Locale.ROOT," → %.2f m",z):"");
    }
    private float[] patchBuffer;
    static float[] depth(Minecraft mc,int x,int y,int w,int h){
        return depth(mc,x,y,w,h,null);
    }
    private static float[] depth(Minecraft mc,int x,int y,int w,int h,float[] reusable){
        var t=mc.getMainRenderTarget();
        if(x<0||y<0||w<=0||h<=0||x>t.width-w||y>t.height-h||
            t.width!=mc.getWindow().getWidth()||t.height!=mc.getWindow().getHeight()||
            !mc.options.getCameraType().isFirstPerson()||mc.getCameraEntity()!=mc.player||
            !Offscreen.restriction(mc).isEmpty()||glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING)!=0||
            glGetInteger(GL_PACK_SWAP_BYTES)!=0||glGetInteger(GL_PACK_ROW_LENGTH)!=0||
            glGetInteger(GL_PACK_SKIP_ROWS)!=0||glGetInteger(GL_PACK_SKIP_PIXELS)!=0||
            glGetInteger(GL_PACK_ALIGNMENT)>4||glGetError()!=0)throw new IllegalStateException();
        int old=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        try{
            glBindFramebuffer(GL_READ_FRAMEBUFFER,t.frameBufferId);
            if(glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE||
               glGetFramebufferAttachmentParameteri(GL_READ_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)!=t.getDepthTextureId())
                throw new IllegalStateException();
            float[] data=reusable==null?new float[w*h]:reusable;
            glReadPixels(x,y,w,h,GL_DEPTH_COMPONENT,GL_FLOAT,data);
            if(glGetError()!=0)throw new IllegalStateException();
            return data;
        }finally{glBindFramebuffer(GL_READ_FRAMEBUFFER,old);}
    }
    static double axial(float d,org.joml.Matrix4f p){
        return d>=1?Double.POSITIVE_INFINITY:p.m32()/(2.*d-1+p.m22());
    }

    private void fail(String key){
        reason=key;lost=true;z=ray=measured=0;stamp=0;
        if(tracking)x=y=.5;
    }
    // Ordinary perspective only. Bob/hurt or a custom matrix can mix depth and image axes.
    static boolean perspective(Matrix4f p){
        return p.isFinite()&&p.m00()>0&&p.m11()>0&&p.m22()<=-1&&p.m23()==-1&&p.m32()<0&&
            p.m01()==0&&p.m02()==0&&p.m03()==0&&p.m10()==0&&p.m12()==0&&p.m13()==0&&
            p.m20()==0&&p.m21()==0&&p.m30()==0&&p.m31()==0&&p.m33()==0;
    }
    private static final int[] DX={0,-1,1,0,0,-2,2,0,0,-2,-2,2,2};
    private static final int[] DY={0,0,0,-1,1,0,0,-2,2,-2,2,-2,2};
    private record Hit(int px,int py,double z,double ray,Entity entity){}
    private final Hit[] hits=new Hit[DX.length];
    void sample(Minecraft mc,Lens lens,Matrix4f p){
        if(locked||!pending&&!tracking)return;
        long now=System.nanoTime();
        current=true;
        if(!pending&&(!window.active()||window.expired(now))){
            window.clear();fail(reason.isEmpty()?"afLost":reason);return;
        }
        pending=false;
        var t=mc.getMainRenderTarget();
        try{
            if(!lens.valid()||!lens.measured||!perspective(p)||Offscreen.current()!=null||mc.level==null||mc.player==null){
                window.clear();fail("afView");return;
            }
            boolean follow=tracking&&window.active();
            double u=follow?window.u(p.m00()):x,v=follow?window.v(p.m11()):y;
            if(!(u>=0&&u<1&&v>=0&&v<1)){fail("afLost");return;}
            int cx=(int)(u*t.width),cy=t.height-1-(int)(v*t.height);
            int step=follow?Math.clamp(t.height/45,4,32):0;
            int radius=2*step+1;
            int left=Math.max(0,cx-radius),bottom=Math.max(0,cy-radius);
            int w=Math.min(t.width,cx+radius+1)-left,h=Math.min(t.height,cy+radius+1)-bottom;
            // One read per active frame, 3x3 on selection, <=131x131 during follow.
            if(patchBuffer==null||patchBuffer.length<w*h)patchBuffer=new float[w*h];
            float[] patch=depth(mc,left,bottom,w,h,patchBuffer);
            int n=0,sx=0,sy=0;
            reason=tracking?"afLost":"afEdge";
            for(int i=0;i<(follow?DX.length:1);i++){
                int px=cx+step*DX[i],py=cy+step*DY[i];
                if(px<=left||py<=bottom||px>=left+w-1||py>=bottom+h-1)continue;
                int j=px-left+(py-bottom)*w;
                double a=axial(patch[j],p);
                double dx=(2*(px+.5)/t.width-1)/p.m00(),dy=(2*(py+.5)/t.height-1)/p.m11();
                double r=a*Math.sqrt(1+dx*dx+dy*dy);
                if(!(a>=.2&&r<=(tracking?32:96))){
                    if(!follow)reason="afRange";
                    continue;
                }
                if(!FocusWindow.flat(a,axial(patch[j-1],p))||!FocusWindow.flat(a,axial(patch[j+1],p))||
                   !FocusWindow.flat(a,axial(patch[j-w],p))||!FocusWindow.flat(a,axial(patch[j+w],p)))continue;
                var cam=mc.gameRenderer.getMainCamera();
                Vec3 eye=cam.getPosition();
                var vec=new Vector3f((float)(dx*a),(float)(dy*a),(float)-a).rotate(cam.rotation());
                Vec3 spot=eye.add(vec.x,vec.y,vec.z);
                Vec3 end=spot.add(spot.subtract(eye).scale(.02/r));
                var block=mc.level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,mc.player));
                if(block.getType()!=HitResult.Type.MISS){
                    if(tracking||block.getLocation().distanceTo(spot)>.025||
                       !mc.level.getFluidState(block.getBlockPos()).isEmpty()||
                       !mc.level.getBlockState(block.getBlockPos()).canOcclude()){
                        if(!follow)reason="afSurface";
                        continue;
                    }
                }
                // Only query the rendered surface, never the target transform. Reject ambiguous
                // overlapping hit boxes. No world-wide lookup by ID or ray through geometry.
                Entity entity=null;
                if(tracking){
                    var surface=mc.level.getEntities(mc.player,AABB.ofSize(spot,.01,.01,.01));
                    if(surface.size()!=1)continue;
                    entity=surface.getFirst();
                    if(!window.accept(entity)||!entity.isAlive()||entity.isInvisible()||
                        entity.isInvisibleTo(mc.player)||!entity.isPickable())continue;
                }
                hits[n++]=new Hit(px,py,a,r,entity);
                sx+=px;sy+=py;
            }
            if(n==0){fail(reason);return;}
            // Follow a confirmed sample nearest the visible support centroid, never an
            // interpolated point that might lie on a foreground object or on the background.
            Hit best=null;
            double cost=Double.POSITIVE_INFINITY;
            for(int i=0;i<n;i++){
                var candidate=hits[i];
                double ex=candidate.px-sx/(double)n,ey=candidate.py-sy/(double)n;
                if(ex*ex+ey*ey<cost){cost=ex*ex+ey*ey;best=candidate;}
            }
            x=(best.px+.5)/t.width;y=1-(best.py+.5)/t.height;
            if(tracking)window.update(best.entity,x,y,p.m00(),p.m11(),now);
            measured=best.z;ray=best.ray;z=follow?FocusWindow.smooth(z,measured,now-stamp):measured;
            reason="";lost=false;stamp=now;
        }catch(RuntimeException|OutOfMemoryError e){
            window.clear();fail("afDepth");
        }finally{
            java.util.Arrays.fill(hits,null);
        }
    }
}
