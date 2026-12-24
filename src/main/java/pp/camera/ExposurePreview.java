package pp.camera;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import static org.lwjgl.opengl.GL33C.*;

/** Two views of the same unadjusted meter grid, owned by one Finder. */
final class ExposurePreview implements AutoCloseable {
    private final int[] lut=new int[256];
    private final float[] light=new float[256];
    private int lutStops=Integer.MIN_VALUE;
    private DynamicTexture texture;
    private ResourceLocation id;
    private Meter source;
    private long generation;
    private int stops,width,height,shownMarks;
    private boolean warned;
    private Meter failedSource;
    private long failedGeneration;
    int uploads,created,released;
    int textureId(){ return texture==null?0:texture.getId(); }

    // x and the two Y positions are the top-left corners of equally sized slots.
    boolean draw(GuiGraphics g,Meter meter,int halfStops,int frameWidth,int frameHeight,
                 int x,int topY,int bottomY,int maxWidth,int maxHeight){
        return draw(g,meter,halfStops,frameWidth,frameHeight,x,topY,bottomY,maxWidth,maxHeight,0);
    }

    boolean draw(GuiGraphics g,Meter meter,int halfStops,int frameWidth,int frameHeight,
                 int x,int topY,int bottomY,int maxWidth,int maxHeight,int marks){
        if(marks<0 || marks>2 || !RenderSystem.isOnRenderThread() || !meter.fresh(System.nanoTime()) ||
           halfStops < -6 || halfStops > 6 || frameWidth<1 || frameHeight<1 ||
           maxWidth<1 || maxHeight<1 || x<0 || topY<0 || bottomY-topY<maxHeight ||
           x>g.guiWidth()-maxWidth || bottomY>g.guiHeight()-maxHeight) return false;
        if(failedSource==meter && meter.generation()==failedGeneration) return false;
        double scale=Math.min((double)maxWidth/frameWidth,(double)maxHeight/frameHeight);
        int w=Math.max(1,(int)Math.round(frameWidth*scale));
        int h=Math.max(1,(int)Math.round(frameHeight*scale));
        int left=x+(maxWidth-w)/2,dy=(maxHeight-h)/2;
        try {
            if(glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING)!=0 || glGetInteger(GL_CURRENT_PROGRAM)!=0 ||
                    !CameraTextures.unitMatches())
                return false;
            int unit=glGetInteger(GL_ACTIVE_TEXTURE);
            var shader=RenderSystem.getShader();
            int sampler=RenderSystem.getShaderTexture(0);
            float[] tint=RenderSystem.getShaderColor();
            float r=tint[0],green=tint[1],b=tint[2],a=tint[3];
            RenderSystem.activeTexture(GL_TEXTURE0);
            try {
                int bound=glGetInteger(GL_TEXTURE_BINDING_2D);
                try {
                    if(texture==null || texture.getPixels()==null || width!=w || height!=h ||
                       source!=meter || generation!=meter.generation() || stops!=halfStops || shownMarks!=marks)
                        update(meter,halfStops,w,h,marks);
                    RenderSystem.setShaderColor(1,1,1,1);
                    g.blit(id,left,topY+dy,0f,0f,w,h,w,2*h);
                    g.blit(id,left,bottomY+dy,0f,(float)h,w,h,w,2*h);
                } finally {
                    // Iris can immediately bind the sampler to unit 0. Restore the
                    // actual binding last, even if it differs from the sampler.
                    RenderSystem.setShaderTexture(0,sampler==0 || glIsTexture(sampler)?sampler:0);
                    RenderSystem.activeTexture(GL_TEXTURE0);
                    RenderSystem.bindTexture(bound==0 || glIsTexture(bound)?bound:0);
                    RenderSystem.setShaderColor(r,green,b,a);
                    RenderSystem.setShader(()->shader);
                }
            } finally {
                RenderSystem.activeTexture(unit);
            }
            return true;
        } catch(RuntimeException | OutOfMemoryError failure){
            close();
            failedSource=meter;
            failedGeneration=meter.generation();
            warn(failure);
            return false;
        }
    }

    // The tint constants are RGB. Texture pixels use ABGR and are always opaque.
    private static int mix(int base,int rgb){
        int result=0xff000000;
        for(int shift=0;shift<24;shift+=8){
            int value=base>>>shift&255,tint=rgb>>>(16-shift)&255;
            result|=((value+2*tint+1)/3)<<shift;
        }
        return result;
    }

    // The nearest sample provides both base colors. For warnings inspect the
    // whole cell, since a single clipped or dark point can miss its center.
    // Low 32 bits = upper preview, high 32 bits = lower preview.
    long colors(Meter meter,int halfStops,int marks,int x,int y,int w,int h){
        if(lutStops!=halfStops){
            float gain=(float)Math.pow(2,halfStops*.5);
            for(int i=0;i<lut.length;i++){
                light[i]=Photo.channel(i,gain);
                lut[i]=Photo.encode(light[i]);
            }
            lutStops=halfStops;
        }
        int sw=meter.sampleWidth(),sh=meter.sampleHeight();
        int c=meter.sample((2*x+1)*sw/(2*w),(2*y+1)*sh/(2*h));
        int bottom=0xff000000 | lut[c&255] | lut[c>>>8&255]<<8 | lut[c>>>16&255]<<16;
        int top=marks==2?bottom:0xff000000 | c;
        if(marks!=0){
            int x0=x*sw/w,x1=Math.max(x0+1,(x+1)*sw/w);
            int y0=y*sh/h,y1=Math.max(y0+1,(y+1)*sh/h);
            boolean upper=false,lower=false;
            for(int j=y0;j<y1;j++) for(int i=x0;i<x1;i++){
                int sample=meter.sample(i,j);
                int r=sample&255,g=sample>>>8&255,b=sample>>>16&255;
                if(marks==1){
                    upper|=r==255 || g==255 || b==255;
                    lower|=halfStops>0 && (r<255 && light[r]==1 || g<255 && light[g]==1 || b<255 && light[b]==1);
                } else {
                    upper|=Math.max(light[r],Math.max(light[g],light[b]))>=.98;
                    lower|=.2126*light[r]+.7152*light[g]+.0722*light[b]<=.04/12.92;
                }
            }
            if(upper) top=mix(top,marks==1?0xff527a:0xffe058);
            if(lower) bottom=mix(bottom,marks==1?0xffac40:0x509dff);
        }
        return (long)bottom<<32 | Integer.toUnsignedLong(top);
    }

    private void update(Meter meter,int halfStops,int w,int h,int marks){
        int pending=glGetError();
        if(pending!=GL_NO_ERROR) throw new IllegalStateException("GL error before exposure preview "+pending);
        int alignment=glGetInteger(GL_UNPACK_ALIGNMENT), row=glGetInteger(GL_UNPACK_ROW_LENGTH);
        int skipX=glGetInteger(GL_UNPACK_SKIP_PIXELS),skipY=glGetInteger(GL_UNPACK_SKIP_ROWS);
        try {
            if(texture==null || texture.getPixels()==null || width!=w || height!=h){
                close();
                texture=new DynamicTexture(w,2*h,false);
                created++;
                width=w;
                height=h;
            }
            var pixels=texture.getPixels();
            if(pixels==null) throw new IllegalStateException("Disposed exposure preview");
            for(int y=0;y<h;y++){
                for(int x=0;x<w;x++){
                    long pair=colors(meter,halfStops,marks,x,y,w,h);
                    pixels.setPixelRGBA(x,y,(int)pair);
                    pixels.setPixelRGBA(x,y+h,(int)(pair>>>32));
                }
            }
            texture.upload();
            int error=glGetError();
            if(error!=GL_NO_ERROR) throw new IllegalStateException("Exposure preview upload GL error "+error);
            if(id==null) id=Minecraft.getInstance().getTextureManager().register("pp_camera_exposure",texture);
            uploads++;
            failedSource=null;
            source=meter;
            generation=meter.generation();
            stops=halfStops;
            shownMarks=marks;
        } finally {
            glPixelStorei(GL_UNPACK_ALIGNMENT,alignment);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,row);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS,skipX);
            glPixelStorei(GL_UNPACK_SKIP_ROWS,skipY);
        }
    }

    private void warn(Throwable failure){
        if(!warned){
            warned=true;
            LogUtils.getLogger().warn("PP Camera exposure preview unavailable",failure);
        }
    }

    @Override public void close(){
        if(texture==null) return;
        try {
            if(id!=null) Minecraft.getInstance().getTextureManager().release(id);
            else texture.close();
            released++;
        } catch(RuntimeException | OutOfMemoryError failure){
            warn(failure);
        } finally {
            source=null;
            texture=null;
            id=null;
        }
    }
}
