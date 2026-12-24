package pp.camera;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL33C.*;

/** Render-thread only. Samples the post-processed color before the HUD. */
final class MeterReadback {
    static final long MAX_PIXELS=3840L*2160;
    private static final MeterGrid GRID=new MeterGrid();
    static int bytes;
    static long elapsedNs;
    private static boolean warned;

    static boolean read(RenderTarget target,Meter meter,int halfStops){
        RenderSystem.assertOnRenderThread();
        long start=System.nanoTime();
        meter.invalidate();
        bytes=0;
        int w=target.width, h=target.height;
        ByteBuffer pixels=null;
        try {
            if(w<1 || h<1 || (long)w*h>MAX_PIXELS || target.viewWidth!=w || target.viewHeight!=h || target.frameBufferId<=0 ||
               !glIsFramebuffer(target.frameBufferId) || glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING)!=0 ||
               glIsEnabled(GL_SCISSOR_TEST) || glIsEnabled(GL_FRAMEBUFFER_SRGB)) return false;
            var size=GRID.forFrame(w,h);
            int sw=size.width(), sh=size.height();
            pixels=MemoryUtil.memAlloc(sw*sh*4).order(ByteOrder.LITTLE_ENDIAN);
            check("before");
            boolean ok=sample(target,sw,sh,pixels);
            check("after restore");
            if(!ok) return false;
            meter.cache(sw,sh,pixels,halfStops,System.nanoTime());
            bytes=pixels.capacity();
            return meter.total>0;
        } catch(RuntimeException | OutOfMemoryError error){
            meter.invalidate();
            if(!warned){
                warned=true;
                LogUtils.getLogger().warn("PP Camera meter unavailable",error);
            }
            return false;
        } finally {
            if(pixels!=null) MemoryUtil.memFree(pixels);
            elapsedNs=System.nanoTime()-start;
        }
    }

    private static boolean sample(RenderTarget target,int w,int h,ByteBuffer pixels){
        int read=glGetInteger(GL_READ_FRAMEBUFFER_BINDING), draw=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int rb=glGetInteger(GL_RENDERBUFFER_BINDING), align=glGetInteger(GL_PACK_ALIGNMENT);
        int row=glGetInteger(GL_PACK_ROW_LENGTH), skipX=glGetInteger(GL_PACK_SKIP_PIXELS);
        int skipY=glGetInteger(GL_PACK_SKIP_ROWS);
        int fbo=0, color=0;
        try {
            glBindFramebuffer(GL_READ_FRAMEBUFFER,target.frameBufferId);
            if(glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE ||
               glGetInteger(GL_READ_BUFFER)!=GL_COLOR_ATTACHMENT0 ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)!=GL_TEXTURE ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)!=target.getColorTextureId() ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE)!=GL_UNSIGNED_NORMALIZED ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE)!=8 ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE)!=8 ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE)!=8 ||
               attachment(GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING)!=GL_LINEAR) return false;
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,target.frameBufferId);
            if(glGetInteger(GL_SAMPLE_BUFFERS)!=0) return false;

            fbo=glGenFramebuffers();
            color=glGenRenderbuffers();
            if(fbo==0 || color==0) return false;
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,fbo);
            glBindRenderbuffer(GL_RENDERBUFFER,color);
            check("bind");
            glRenderbufferStorage(GL_RENDERBUFFER,GL_RGBA8,w,h);
            glFramebufferRenderbuffer(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,color);
            if(glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE) return false;
            // Reverse Y in the blit. Nearest avoids averaging clipped highlights into their neighbours.
            glBlitFramebuffer(0,target.height,target.width,0,0,0,w,h,GL_COLOR_BUFFER_BIT,GL_NEAREST);
            glBindFramebuffer(GL_READ_FRAMEBUFFER,fbo);
            glPixelStorei(GL_PACK_ALIGNMENT,1);
            glPixelStorei(GL_PACK_ROW_LENGTH,0);
            glPixelStorei(GL_PACK_SKIP_PIXELS,0);
            glPixelStorei(GL_PACK_SKIP_ROWS,0);
            check("blit");
            glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
            return true;
        } finally {
            glPixelStorei(GL_PACK_ALIGNMENT,align);
            glPixelStorei(GL_PACK_ROW_LENGTH,row);
            glPixelStorei(GL_PACK_SKIP_PIXELS,skipX);
            glPixelStorei(GL_PACK_SKIP_ROWS,skipY);
            glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);
            glBindRenderbuffer(GL_RENDERBUFFER,rb);
            if(fbo!=0) glDeleteFramebuffers(fbo);
            if(color!=0) glDeleteRenderbuffers(color);
        }
    }

    private static int attachment(int key){
        return glGetFramebufferAttachmentParameteri(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,key);
    }

    private static void check(String stage){
        int error=glGetError();
        if(error!=GL_NO_ERROR) throw new IllegalStateException("Meter "+stage+" GL error "+error);
    }
}
