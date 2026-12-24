package pp.camera;

import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;

// One block = one metre. Thin lens circle of confusion diameter on a 36x24 mm gate.
final class Defocus {
    private static final double[] DISTANCE=new double[289];
    private static final float[] MAX_DISK=new float[289];
    static {
        for(int i=0;i<DISTANCE.length;i++){
            DISTANCE[i]=Math.sqrt(i);
            MAX_DISK[i]=(float)Math.clamp(12.5-DISTANCE[i],0,1);
        }
    }
    final double aperture,plane;
    final int mm;
    float[] depth;
    long frame=-1;
    Defocus(int mm,double aperture,double plane,float[] depth){
        this.mm=mm;this.aperture=aperture;this.plane=plane;this.depth=depth;
    }
    Defocus(Lens lens){
        aperture=lens.aperture;plane=lens.focus.z;mm=lens.mm;
        if(!(plane*1000>mm&&aperture>0))throw new IllegalArgumentException();
    }
    void read(Minecraft mc,Matrix4f p,int w,int h,long current){
        var target=mc.getMainRenderTarget();
        if(depth!=null||w!=target.width||h!=target.height||(long)w*h>4000000||
            !p.isFinite()||p.m23()!=-1||p.m32()>=0||p.m00()<=0||p.m11()<=0)throw new IllegalStateException();
        frame=current;
        depth=DepthFrame.capture(mc,p,w,h,current).z();
        for(int i=0;i<depth.length;i++) depth[i]=Math.min(depth[i],10000);
    }
    private static double scale(int mm,double aperture,double plane,int w,int h){
        return mm*mm*Math.max(w/36.,h/24.)/(2000*aperture*(1-mm/(plane*1000)));
    }
    // Exactly the half-pixel cutoff of apply(). This describes the simulation, not measured sharpness.
    static String range(Lens lens,int w,int h){
        double z=lens.focus.z;
        if(lens.mm<24||lens.mm>200||!(lens.aperture>0)||!(z*1000>lens.mm)||
            w<=0||h<=0||(long)w*h>4_000_000||lens.focus.lost||lens.focus.pending)return "";
        double margin=.5/scale(lens.mm,lens.aperture,z,w,h);
        double near=1/(1/z+margin);
        double far=1/z<=margin?Double.POSITIVE_INFINITY:1/(1/z-margin);
        return String.format(java.util.Locale.ROOT,"%.3f–%s m",near,
            Double.isInfinite(far)?"∞":String.format(java.util.Locale.ROOT,"%.3f",far));
    }
    float[] apply(float[] src,int w,int h){
        return apply(src,w,h,0,0,1);
    }
    float[] apply(float[] src,int w,int h,int blades,double band,double strength){
        float[] dst=src.clone();
        double scale=scale(mm,aperture,plane,w,h);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int j=(h-y-1)*w+x,i=(y*w+x)*3;
            float z=depth[j];
            if(band>0&&Math.abs(z-plane)<=plane*band)continue;
            double radius=Math.min(12,scale*strength*Math.abs(1./z-1./plane));
            if(radius<.5)continue;
            int r=(int)Math.ceil(radius);
            // Q1 rejects nearer occluders but lets every far colour into a defocused foreground.
            // Keep the near guard. Taper the far side across 5–15% to retain local surface slopes.
            float minZ=.95f*z,fullZ=1.05f*z,maxZ=1.15f*z,falloff=1/(maxZ-fullZ);
            float red=0,green=0,blue=0,n=0;
            for(int v=Math.max(-y,-r);v<=r&&y+v<h;v++)
                for(int u=Math.max(-x,-r);u<=r&&x+u<w;u++){
                    int squared=u*u+v*v;
                    float weight=radius==12?MAX_DISK[squared]:(float)Math.clamp(radius+.5-DISTANCE[squared],0,1);
                    if(weight<=0)continue;
                    if(blades==6&&Math.max(Math.abs(v),.8660254*Math.abs(u)+.5*Math.abs(v))>.8660254*radius)continue;
                    float sample=depth[j-v*w+u];
                    if(sample<minZ||sample>=maxZ)continue;
                    if(sample>fullZ)weight*=(maxZ-sample)*falloff;
                    int k=i+(v*w+u)*3;
                    red+=src[k]*weight;green+=src[k+1]*weight;blue+=src[k+2]*weight;n+=weight;
                }
            dst[i]=red/n;dst[i+1]=green/n;dst[i+2]=blue/n;
        }
        depth=null;
        return dst;
    }
}
