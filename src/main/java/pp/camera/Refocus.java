package pp.camera;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Non-destructive edits of a verified, already display-referred image. */
record Refocus(int pixel,int stop,int blades,int band,int strength,int warmth) {
    private static final double[] STOPS={1,1.4,2,2.8,4,5.6,8};
    static final Refocus CLEAR=new Refocus(-1,1,0,0,2,0);
    Refocus {
        if(pixel< -1||stop<0||stop>=STOPS.length||(blades!=0&&blades!=6)||band<0||band>3||
           strength<1||strength>4||Math.abs(warmth)>4)throw new IllegalArgumentException();
    }
    Refocus at(int index){return new Refocus(index,stop,blades,band,strength,warmth);}
    Refocus adjust(int n,int d){
        return switch(n){
            case 0->new Refocus(pixel,Math.clamp(stop+d,0,6),blades,band,strength,warmth);
            case 1->new Refocus(pixel,stop,6-blades,band,strength,warmth);
            case 2->new Refocus(pixel,stop,blades,(band+1)%4,strength,warmth);
            case 3->new Refocus(pixel,stop,blades,band,strength%4+1,warmth);
            default->new Refocus(pixel,stop,blades,band,strength,Math.clamp(warmth+d,-4,4));
        };
    }
    String label(Negative.Layer layer){
        return (pixel<0?"–":String.format(Locale.ROOT,"%.2fm",layer.z()[pixel]))+
            (Double.isFinite(layer.horizontalEquivalent())&&layer.horizontalEquivalent()>0?
             String.format(Locale.ROOT," H36 %.1fmm",layer.horizontalEquivalent()):"")+" Bokeh "+Math.max(24,layer.mm())+"mm f/"+STOPS[stop]+
            (blades==6?" ⬡":" ○")+" ±"+(band*5)+"% ×"+(strength*.5)+" WB "+warmth;
    }
    void validate(Negative.Layer layer){
        if(pixel>=layer.z().length||pixel>=0&&(!Float.isFinite(layer.z()[pixel])||layer.z()[pixel]*1000<=Math.max(24,layer.mm())))
            throw new IllegalArgumentException("Z unavailable at point");
    }
    BufferedImage render(BufferedImage source,Negative.Layer layer){
        validate(layer);
        if(pixel<0&&warmth==0)return source;
        int w=source.getWidth(),h=source.getHeight();
        float[] rgb=new float[w*h*3];
        float r=(float)Math.pow(2,warmth/12.);
        for(int i=0;i<w*h;i++){
            int c=source.getRGB(i%w,i/w);
            rgb[3*i]=Photo.channel(c>>>16,r);
            rgb[3*i+1]=Photo.channel(c>>>8,1);
            rgb[3*i+2]=Photo.channel(c,1/r);
        }
        if(pixel>=0){
            int mm=Math.max(24,layer.mm());
            float[] bottom=new float[w*h];
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)
                bottom[(h-1-y)*w+x]=Math.min(10000,layer.z()[y*w+x]);
            rgb=new Defocus(mm,STOPS[stop],layer.z()[pixel],bottom).apply(rgb,w,h,blades,band*.05,strength*.5);
        }
        var out=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        for(int i=0;i<w*h;i++)out.setRGB(i%w,i/w,Photo.encode(rgb[3*i])<<16|Photo.encode(rgb[3*i+1])<<8|Photo.encode(rgb[3*i+2]));
        return out;
    }
    private Path recipe(Path base,Negative.Layer layer,int slot){
        if(slot<1||slot>3)throw new IllegalArgumentException();
        return base.resolveSibling(layer.hash()+"-studio-"+slot+".ppfocus");
    }
    void store(Path base,Negative.Layer layer,int slot,Develop.Edit tone)throws IOException{
        validate(layer);
        Path target=recipe(base,layer,slot);
        try(var tmp=new Photo.Staged(base.getParent())){
            Files.writeString(tmp.path,"1 "+layer.hash()+" "+pixel+" "+stop+" "+blades+" "+band+" "+strength+" "+warmth+
                " "+tone.ev()+" "+tone.shadows()+" "+tone.highlights());
            tmp.commit(target);
        }
    }
    record Preset(Refocus focus,Develop.Edit tone){}
    Preset load(Path base,Negative.Layer layer,int slot)throws IOException{
        Path path=recipe(base,layer,slot);
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>256)throw new IOException();
        byte[] data;
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){data=in.readNBytes(257);}
        if(data.length>256)throw new IOException();
        String[] a=new String(data,java.nio.charset.StandardCharsets.UTF_8).split(" ");
        if(a.length!=11||!a[0].equals("1")||!a[1].equals(layer.hash()))throw new IOException();
        int[] v=Arrays.stream(a,2,11).mapToInt(Integer::parseInt).toArray();
        var f=new Refocus(v[0],v[1],v[2],v[3],v[4],v[5]);
        f.validate(layer);
        return new Preset(f,new Develop.Edit(v[6],v[7],v[8]));
    }
}
