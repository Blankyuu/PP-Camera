package pp.camera;

import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import java.util.Arrays;

/** Single AFTER_LEVEL attachment. Rows are GL bottom first until EXR serialization. */
record DepthFrame(long frame,long nano,String projection,float[] z,int fbo,int color,int depth) {
    private static boolean full(int w,int h){
        int[] viewport=new int[4];
        org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT,viewport);
        return viewport[0]==0&&viewport[1]==0&&viewport[2]==w&&viewport[3]==h;
    }
    boolean matches(Minecraft mc,int w,int h){
        var t=mc.getMainRenderTarget();
        return t.frameBufferId==fbo&&t.getColorTextureId()==color&&t.getDepthTextureId()==depth&&
            w==t.width&&h==t.height&&full(w,h);
    }
    static final int LIMIT=4_000_000;
    static DepthFrame capture(Minecraft mc, Matrix4f projection,int w,int h,long frame){
        if(!Focus.perspective(projection)||w<=0||h<=0||(long)w*h>LIMIT)throw new IllegalStateException();
        if(!full(w,h))throw new IllegalStateException("viewport");
        var t=mc.getMainRenderTarget();
        long time=System.nanoTime();
        float[] z=Focus.depth(mc,0,0,w,h);
        for(int i=0;i<z.length;i++){
            float d=z[i];
            if(!(d>=0&&d<=1))throw new IllegalStateException("depth outside NDC");
            z[i]=(float)Focus.axial(d,projection);
            if(!(z[i]>0))throw new IllegalStateException("invalid projection");
        }
        return new DepthFrame(frame,time,Arrays.toString(projection.get(new float[16])),z,t.frameBufferId,t.getColorTextureId(),t.getDepthTextureId());
    }
}
