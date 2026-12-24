package pp.camera;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Restricted OpenEXR v2 scanline profile. No generic EXR parser or native dependency. */
final class Negative {
    static final String FORMAT="PP1 display-sRGB-linearized; Z axial blocks; top-left; inf invalid; no HDR/MV";
    private static ByteBuffer buffer(int size){return ByteBuffer.allocate(size).order(LITTLE_ENDIAN);}
    private static void string(ByteBuffer b,String s){b.put(s.getBytes(US_ASCII)).put((byte)0);}
    private static void attr(ByteBuffer b,String key,String type,ByteBuffer value){
        string(b,key);string(b,type);b.putInt(value.position()).put(value.flip());
    }
    private static void text(ByteBuffer b,String key,String s){
        attr(b,key,"string",buffer(512).put(s.getBytes(US_ASCII)));
    }
    private static byte[] header(int w,int h,Properties p){
        var b=buffer(4096);
        b.putInt(20000630).putInt(2);
        var channels=buffer(128);
        for(String name:List.of("B","G","R","Z","ZValid")){
            string(channels,name);
            channels.putInt(name.equals("Z")?2:1).putInt(0).putInt(1).putInt(1);
        }
        attr(b,"channels","chlist",channels.put((byte)0));
        attr(b,"compression","compression",buffer(1).put((byte)0));
        for(String key:List.of("dataWindow","displayWindow"))
            attr(b,key,"box2i",buffer(16).putLong(0).putInt(w-1).putInt(h-1));
        attr(b,"lineOrder","lineOrder",buffer(1).put((byte)0));
        attr(b,"pixelAspectRatio","float",buffer(4).putFloat(1));
        attr(b,"screenWindowCenter","v2f",buffer(8).putLong(0));
        attr(b,"screenWindowWidth","float",buffer(4).putFloat(1));
        var primaries=buffer(32);
        for(float f:new float[]{.64f,.33f,.30f,.60f,.15f,.06f,.3127f,.329f})primaries.putFloat(f);
        attr(b,"chromaticities","chromaticities",primaries);
        text(b,"ppSource",FORMAT);
        for(String k:List.of("id","pngHash","dngHash","zFrame","zTime","zProjection","zLens"))
            text(b,"pp_"+k,Objects.requireNonNull(p.getProperty(k)));
        if(p.containsKey("layerSchema")){
            for(String k:List.of("layerSchema","displayReadNs","layerRGB","layerZ","layerZValid"))
                text(b,"pp_"+k,Objects.requireNonNull(p.getProperty(k)));
        }
        b.put((byte)0);
        return Arrays.copyOf(b.array(),b.position());
    }
    static long extra(int w,int h){return 4096L+h*(16L+12L*w);}
    static void save(SaveJournal journal,int w,int h,DepthFrame depth,float[] rgb,int lens)throws IOException{
        var p=journal.data;
        p.setProperty("zFrame",""+depth.frame());
        p.setProperty("zTime",""+depth.nano());
        p.setProperty("zProjection",depth.projection());
        p.setProperty("zLens",""+lens);
        p.setProperty("zSource",FORMAT);
        // Common fields are shared by the channels of this single scanline image.
        p.setProperty("layerSchema","2;main;frame=zFrame;projection=zProjection;crop=full;jitter=unknown;owner=EXR;digest=exrHash");
        p.setProperty("layerRGB","GUI.Pre;displayReadNs;display-sRGB-assumed;preExposure=unknown;full;relative;decode8-linear-half");
        p.setProperty("layerZ","AFTER_LEVEL;zTime;noncolor;preExposure=na;ZValid;blocks;perspective-axial-float");
        p.setProperty("layerZValid","AFTER_LEVEL;zTime;noncolor;preExposure=na;full;boolean;finite-Z-half");
        byte[] head=header(w,h,p);
        int stride=12*w+8;
        Path base=journal.base;
        long start=System.nanoTime();
        try(var tmp=new Photo.Staged(base.getParent(),base)){
            try(var out=new BufferedOutputStream(Files.newOutputStream(tmp.path))){
                out.write(head);
                var table=buffer(h*8);
                for(int y=0;y<h;y++)table.putLong(head.length+h*8L+(long)y*stride);
                out.write(table.array());
                var row=buffer(stride);
                for(int y=0;y<h;y++){
                    row.clear().putInt(y).putInt(12*w);
                    for(int c=2;c>=0;c--)for(int x=0;x<w;x++)
                        row.putShort(Float.floatToFloat16(rgb[(y*w+x)*3+c]));
                    int j=(h-y-1)*w;
                    for(int i=j;i<j+w;i++)row.putFloat(depth.z()[i]);
                    for(int i=j;i<j+w;i++)row.putShort((short)(Float.isFinite(depth.z()[i])?0x3c00:0));
                    out.write(row.array());
                }
            }
            if(Files.size(tmp.path)!=head.length+h*(8L+stride))throw new IOException("EXR size");
            journal.ready("exr",tmp.path);
            tmp.commit(Path.of(base+".exr"));
            p.setProperty("zStatus","saved");
            p.setProperty("exrNs",""+(System.nanoTime()-start));
        }
    }

    record Layer(float[] z,int mm,String hash,double horizontalEquivalent){}
    static Layer open(Path base,int w,int h,String pngHash)throws IOException{
        Path file=Path.of(base+".exr");
        if(w<1||h<1||(long)w*h>DepthFrame.LIMIT||!Files.isRegularFile(file,NOFOLLOW_LINKS)||
            Files.size(file)>extra(w,h))throw new IOException("Z unavailable");
        Properties p=Develop.read(Path.of(base+".properties"));
        if(!"saved".equals(p.getProperty("zStatus"))||!FORMAT.equals(p.getProperty("zSource"))||
           !pngHash.equals(p.getProperty("pngHash"))||!base.getFileName().toString().equals(p.getProperty("stem"))||
           !base.toString().endsWith("_"+UUID.fromString(p.getProperty("id"))+"_single")||
           !"complete".equals(p.getProperty("status"))||!(w+"x"+h).equals(p.getProperty("output"))||
           !"1".equals(p.getProperty("frames"))||!"0".equals(p.getProperty("halfStops")))throw new IOException("Z identity");
        byte[] head=header(w,h,p);
        int stride=w*12+8;
        long length=head.length+(8L+stride)*h;
        if(Files.size(file)!=length||!SaveJournal.hash(file).equals(p.getProperty("exrHash")))throw new IOException("Z damaged");
        float[] z=new float[w*h];
        try(var in=new BufferedInputStream(Files.newInputStream(file,NOFOLLOW_LINKS))){
            if(!Arrays.equals(head,in.readNBytes(head.length)))throw new IOException("Z frame");
            var offsets=ByteBuffer.wrap(in.readNBytes(h*8)).order(LITTLE_ENDIAN);
            var row=buffer(stride);
            for(int y=0;y<h;y++){
                if(offsets.getLong()!=head.length+h*8L+(long)y*stride||in.readNBytes(row.array(),0,stride)!=stride)
                    throw new IOException("Z offsets");
                row.rewind();
                if(row.getInt()!=y||row.getInt()!=12*w)throw new IOException("Z row");
                row.position(8+6*w);
                for(int i=y*w;i<(y+1)*w;i++)z[i]=row.getFloat();
                for(int i=y*w;i<(y+1)*w;i++)if(!(z[i]>0)||row.getShort()!=(Float.isFinite(z[i])?0x3c00:0))
                    throw new IOException("Z invalid");
            }
        }
        if(!SaveJournal.hash(file).equals(p.getProperty("exrHash")))throw new IOException("Z changed");
        int mm=Integer.parseInt(p.getProperty("zLens"));
        if(mm<0||mm>200)throw new IOException("lens");
        // 36 mm wide gate. Keep the artistic blur lens independent for old recipes.
        String projection=p.getProperty("zProjection");
        double horizontal=Double.NaN;
        if(projection.startsWith("[")&&projection.contains(",")){
            try{horizontal=18.0*Double.parseDouble(projection.substring(1,projection.indexOf(',')));}
            catch(NumberFormatException ignored){}
        }
        return new Layer(z,mm,p.getProperty("exrHash"),horizontal);
    }
}
