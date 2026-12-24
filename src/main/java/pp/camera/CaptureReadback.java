package pp.camera;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import static org.lwjgl.opengl.GL33C.*;

/** One 8-bit display frame. Only the returned image is owned by the caller. */
final class CaptureReadback {
    private static void check(String stage){
        int code=glGetError();
        if(code!=GL_NO_ERROR) throw new IllegalStateException("Capture "+stage+" GL error "+code);
    }

    static NativeImage read(RenderTarget target,int w,int h){
        RenderSystem.assertOnRenderThread();
        if(w<=0 || h<=0 || (long)w*h>16_000_000 || w!=target.width || h!=target.height ||
           w!=target.viewWidth || h!=target.viewHeight || glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING)!=0)
            throw new IllegalStateException("Invalid capture dimensions or pixel buffer");
        int texture=target.getColorTextureId();
        if(!glIsTexture(texture)) throw new IllegalStateException("Missing capture texture");
        if(target.frameBufferId<=0 || !glIsFramebuffer(target.frameBufferId))
            throw new IllegalStateException("Missing capture framebuffer");
        int read=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int active=glGetInteger(GL_ACTIVE_TEXTURE),bound=glGetInteger(GL_TEXTURE_BINDING_2D);
        int row=glGetInteger(GL_PACK_ROW_LENGTH),align=glGetInteger(GL_PACK_ALIGNMENT);
        int x=glGetInteger(GL_PACK_SKIP_PIXELS),y=glGetInteger(GL_PACK_SKIP_ROWS);
        check("entry");
        NativeImage image=null;
        try {
            try {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,target.frameBufferId);
                if(glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE ||
                   attachment(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)!=GL_TEXTURE ||
                   attachment(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)!=texture ||
                   attachment(GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL)!=0)
                    throw new IllegalStateException("Capture attachment mismatch");
                RenderSystem.bindTexture(texture);
                // glGetTexImage writes the actual mip, independent of target metadata.
                if(glGetInteger(GL_TEXTURE_BINDING_2D)!=texture ||
                   glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_WIDTH)!=w ||
                   glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_HEIGHT)!=h)
                    throw new IllegalStateException("Capture texture mismatch");
                glPixelStorei(GL_PACK_ROW_LENGTH,0);
                glPixelStorei(GL_PACK_SKIP_PIXELS,0);
                glPixelStorei(GL_PACK_SKIP_ROWS,0);
                glPixelStorei(GL_PACK_ALIGNMENT,4);
                check("prepare");
                image=new NativeImage(w,h,false);
                image.downloadTexture(0,true);
                check("download");
            } finally {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
                glPixelStorei(GL_PACK_ALIGNMENT,align);
                glPixelStorei(GL_PACK_ROW_LENGTH,row);
                glPixelStorei(GL_PACK_SKIP_PIXELS,x);
                glPixelStorei(GL_PACK_SKIP_ROWS,y);
                RenderSystem.activeTexture(active);
                RenderSystem.bindTexture(bound);
            }
            check("restore");
            image.flipY();
            return image;
        } catch(RuntimeException | Error failure){
            if(image!=null) image.close();
            throw failure;
        }
    }
    private static int attachment(int key){
        return glGetFramebufferAttachmentParameteri(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,key);
    }
}
