package pp.camera;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.GlStateManager;
import java.util.function.IntBinaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import static org.lwjgl.opengl.GL33C.*;

/** One-shot uploads for the double exposure reference, thumbnail and detail pair. */
final class CameraTextures {
    private CameraTextures(){}

    static boolean unitMatches(){
        return glGetInteger(GL_ACTIVE_TEXTURE)==GlStateManager._getActiveTexture();
    }

    static ResourceLocation upload(String name,int w,int h,IntBinaryOperator pixels){
        RenderSystem.assertOnRenderThread();
        if(w<=0 || h<=0 || (long)w*h>16_000_000L)
            throw new IllegalArgumentException("Invalid preview size");
        // DynamicTexture allocates GL storage in its constructor. Check before allocating.
        if(glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING)!=0)
            throw new IllegalStateException("Preview unpack buffer in use");
        if(!unitMatches()) throw new IllegalStateException("Preview active texture mismatch");
        check("before preview");
        int unit=glGetInteger(GL_ACTIVE_TEXTURE);
        int align=glGetInteger(GL_UNPACK_ALIGNMENT),row=glGetInteger(GL_UNPACK_ROW_LENGTH);
        int sx=glGetInteger(GL_UNPACK_SKIP_PIXELS),sy=glGetInteger(GL_UNPACK_SKIP_ROWS);
        RenderSystem.activeTexture(GL_TEXTURE0);
        int bound=glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS,0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS,0);
            return create(name,w,h,pixels);
        } finally {
            glPixelStorei(GL_UNPACK_ALIGNMENT,align);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,row);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS,sx);
            glPixelStorei(GL_UNPACK_SKIP_ROWS,sy);
            RenderSystem.activeTexture(GL_TEXTURE0);
            RenderSystem.bindTexture(bound==0 || glIsTexture(bound)?bound:0);
            RenderSystem.activeTexture(unit);
        }
    }

    private static ResourceLocation create(String name,int w,int h,IntBinaryOperator source){
        var texture=new DynamicTexture(w,h,false);
        boolean registered=false;
        try {
            check("preview allocation");
            var pixels=texture.getPixels();
            if(pixels==null) throw new IllegalStateException("Disposed camera texture");
            for(int y=0;y<h;y++) for(int x=0;x<w;x++)
                pixels.setPixelRGBA(x,y,source.applyAsInt(x,y));
            texture.upload();
            check("preview upload");
            var id=Minecraft.getInstance().getTextureManager().register(name,texture);
            registered=true;
            return id;
        } finally {
            if(!registered) texture.close();
        }
    }

    private static void check(String operation){
        int error=glGetError();
        if(error!=GL_NO_ERROR) throw new IllegalStateException(operation+" GL error "+error);
    }
}
