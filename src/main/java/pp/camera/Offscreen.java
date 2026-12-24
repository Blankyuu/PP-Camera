package pp.camera;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.Arrays;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import static org.lwjgl.opengl.GL33C.*;

public final class Offscreen {
    private static RenderTarget active;
    static int allocated, released;
    public static RenderTarget current(){ return RenderSystem.isOnRenderThread()?active:null; }
    private static String version(String id){
        return ModList.get().getModContainerById(id).map(x->x.getModInfo().getVersion().toString()).orElse("");
    }
    static String restriction(Minecraft mc){
        String iris=version("iris"), sodium=version("sodium");
        if(!iris.isEmpty()){
            try {
                var api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Object instance=api.getMethod("getInstance").invoke(null);
                if((boolean)api.getMethod("isShaderPackInUse").invoke(instance) ||
                   (boolean)api.getMethod("isRenderingShadowPass").invoke(instance)) return "shader";
            } catch(ReflectiveOperationException | LinkageError | RuntimeException e){ return "irisUnknown"; }
        }
        if(!iris.isEmpty() && (!iris.equals("1.8.14-beta.1+mc1.21.1") || sodium.isEmpty()) ||
           !sodium.isEmpty() && !sodium.equals("0.8.13+mc1.21.1")) return "renderer";
        if(Minecraft.useShaderTransparency()) return "transparency";
        if(mc.gameRenderer.currentEffect()!=null) return "effect";
        var target=mc.getMainRenderTarget();
        if(target.isStencilEnabled() || target.frameBufferId<=0 || !target.useDepth ||
           target.width!=mc.getWindow().getWidth() || target.height!=mc.getWindow().getHeight()) return "target";
        if(mc.level!=null) for(var entity:mc.level.entitiesForRendering())
            if(mc.shouldEntityAppearGlowing(entity)) return "outline";
        return "";
    }
    private static int[] viewport(){
        int[] v=new int[4];
        glGetIntegerv(GL_VIEWPORT,v);
        return v;
    }
    private static void checkGL(){
        int error=glGetError();
        if(error!=0) throw new IllegalStateException("GL error "+error);
    }
    static void capture(Minecraft mc,int w,int h,Consumer<NativeImage> sink){
        RenderSystem.assertOnRenderThread();
        var win=mc.getWindow();
        int width=win.getWidth(), height=win.getHeight();
        if(!(w==width && h==height || w==2*width && h==2*height))
            throw new IllegalStateException("Unsupported capture");
        render(mc,w,h,sink);
    }
    static void render(Minecraft mc,int w,int h,Consumer<NativeImage> sink){
        RenderSystem.assertOnRenderThread();
        var win=mc.getWindow();
        int width=win.getWidth(), height=win.getHeight();
        if(active!=null || !restriction(mc).isEmpty() || w<=0 || h<=0 || (long)w*h>16_000_000 ||
           Math.max(w,h)>glGetInteger(GL_MAX_TEXTURE_SIZE) || glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING)!=0 ||
           glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING)!=0) throw new IllegalStateException("Unsupported target");
        var main=mc.getMainRenderTarget();
        int texture=main.getColorTextureId();
        int read=glGetInteger(GL_READ_FRAMEBUFFER_BINDING), draw=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int[] view=viewport();
        boolean hud=mc.options.hideGui, depth=glIsEnabled(GL_DEPTH_TEST), blend=glIsEnabled(GL_BLEND);
        int unit=glGetInteger(GL_ACTIVE_TEXTURE), bound=glGetInteger(GL_TEXTURE_BINDING_2D);
        int[] keys={GL_PACK_ROW_LENGTH,GL_PACK_SKIP_ROWS,GL_PACK_SKIP_PIXELS,GL_PACK_ALIGNMENT,
                    GL_UNPACK_ROW_LENGTH,GL_UNPACK_SKIP_ROWS,GL_UNPACK_SKIP_PIXELS,GL_UNPACK_ALIGNMENT};
        int[] values=Arrays.stream(keys).map(k->glGetInteger(k)).toArray();
        var target=new RenderTarget(true){
            // Vanilla clears window-sized auxiliary targets and then binds main with false.
            @Override public void bindWrite(boolean viewport){ super.bindWrite(true); }
        };
        var stack=RenderSystem.getModelViewStack();
        checkGL();
        stack.pushMatrix();
        RenderSystem.backupProjectionMatrix();
        allocated++;
        try {
            for(int k:keys) glPixelStorei(k,k==GL_PACK_ALIGNMENT || k==GL_UNPACK_ALIGNMENT?4:0);
            mc.options.hideGui=true;
            stack.identity();
            RenderSystem.applyModelViewMatrix();
            target.resize(w,h,Minecraft.ON_OSX);
            target.bindWrite(true);
            active=target;
            if(mc.getMainRenderTarget()!=target) throw new IllegalStateException("Missing target hook");
            mc.gameRenderer.renderLevel(mc.getTimer());
            checkGL();
            if(glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)!=target.frameBufferId ||
               !Arrays.equals(viewport(),new int[]{0,0,w,h})) throw new IllegalStateException("Target changed "+Arrays.toString(viewport())+" draw="+glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)+" expected="+target.frameBufferId);
            try(var image=CaptureReadback.read(target,w,h)){
                sink.accept(image);
            }
        } finally {
            active=null;
            mc.options.hideGui=hud;
            try {
                int color=target.getColorTextureId(), z=target.getDepthTextureId(), fbo=target.frameBufferId;
                target.destroyBuffers();
                if(glIsTexture(color) || glIsTexture(z) || glIsFramebuffer(fbo))
                    throw new IllegalStateException("Offscreen resource still live");
                released++;
            } finally {
                stack.popMatrix();
                RenderSystem.applyModelViewMatrix();
                RenderSystem.restoreProjectionMatrix();
                glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);
                RenderSystem.viewport(view[0],view[1],view[2],view[3]);
                RenderSystem.activeTexture(unit);
                RenderSystem.bindTexture(bound);
                for(int i=0;i<keys.length;i++) glPixelStorei(keys[i],values[i]);
                if(depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
                if(blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            }
            if(main!=mc.getMainRenderTarget() || texture!=main.getColorTextureId() ||
               width!=win.getWidth() || height!=win.getHeight() || !Arrays.equals(view,viewport()) ||
               glGetInteger(GL_READ_FRAMEBUFFER_BINDING)!=read || glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)!=draw)
                throw new IllegalStateException("Capture restoration failed");
            checkGL();
        }
    }
}
