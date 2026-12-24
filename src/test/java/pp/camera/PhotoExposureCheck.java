package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import javax.imageio.ImageIO;

final class PhotoExposureCheck {
    private static final int W=256, H=128;

    public static void main(String[] args) throws Exception { run(); }

    static void run() throws Exception {
        Path dir=Files.createTempDirectory(Path.of("build"),"ev-");
        System.out.println("EV samples "+dir);
        checkFailures(Files.createDirectory(dir.resolve("faults")));
        checkBlocks(Files.createDirectory(dir.resolve("blocks")));
        for(int frames:new int[]{1,2,16}){
            byte[] neutral=null;
            for(int stops:new int[]{0,1,-1,6,-6}){
                var photo=new Photo(W,H,stops);
                byte[] raw=check(dir,photo,frames,stops,false);
                if(neutral==null) neutral=raw;
                if(!Arrays.equals(neutral,raw)) throw new AssertionError("DNG changed with EV");
                check(dir,new Photo(W,H,stops,true),frames,stops,true);
            }
        }
    }

    private static int blockPixel(int i,int frame){
        int r=(i*73+frame*37+5)&255;
        int g=(i*19+frame*113+93)&255;
        int b=(i*167+frame*29+197)&255;
        return 0xff000000 | b<<16 | g<<8 | r;
    }

    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void checkBlocks(Path dir) throws Exception {
        // RGB triples straddle the first two 64 KiB boundaries. The third
        // boundary falls exactly between pixels. Include short and empty tails.
        int[][] cases={
            // width, height, frames, half stops, sync, payload bytes
            {127,86,1,0,0,65536-4}, {331,33,2,1,1,65536+2},
            {257,85,4,-1,1,131072-2}, {331,66,16,6,0,131072+4},
            {217,151,1,-6,1,196608-6}, {256,128,2,3,1,196608}, {331,99,4,-3,0,196608+6}
        };
        for(int k=0;k<cases.length;k++){
            int[] spec=cases[k];
            int w=spec[0],h=spec[1],frames=spec[2],stops=spec[3];
            boolean sync=spec[4]!=0;
            var photo=new Photo(w,h,stops,sync);
            for(int f=0;f<frames;f++){
                int frame=f;
                photo.add(i->blockPixel(i,frame));
            }
            String stem="b"+k;
            Path base=dir.resolve(stem);
            photo.save(base);
            byte[] dng=Files.readAllBytes(Path.of(base+".dng"));
            if(dng.length!=512+spec[5] || spec[5]!=6*w*h) throw new AssertionError("DNG length "+stem);
            var raw=ByteBuffer.wrap(dng).order(ByteOrder.LITTLE_ENDIAN).position(512);
            float gain=sync?(float)Math.pow(2,stops*.5):1f;
            for(int i=0;i<w*h;i++) for(int c=0;c<3;c++){
                float sum=0;
                for(int f=0;f<frames;f++){
                    double s=(blockPixel(i,f) >>> (8*c)&255)/255.;
                    sum+=(float)(s<=.04045?s/12.92:Math.pow((s+.055)/1.055,2.4));
                }
                int expected=Math.round(Math.min(1f,sum/frames*gain)*65535);
                if(Short.toUnsignedInt(raw.getShort())!=expected)
                    throw new AssertionError("DNG channel "+stem+" "+i+"/"+c);
            }
            byte[] png=Files.readAllBytes(Path.of(base+".png"));
            System.out.println("BLOCK "+stem+" "+w+" "+h+" "+frames+" "+stops+" "+sync+" "+sha(dng)+" "+sha(png));
        }
    }

    private static void checkFailures(Path dir) throws Exception {
        var photo=new Photo(1,1,6,false);
        photo.add(i->0xffffff);
        Path base=dir.resolve("oom");
        var oom=new OutOfMemoryError("simulated after DNG");
        try {
            photo.save(base,p->{ throw oom; });
            throw new AssertionError("Missing Partial");
        } catch(Photo.Partial e){
            if(e.getCause()!=oom || Files.size(Path.of(base+".dng"))!=518 || Files.exists(Path.of(base+".png")))
                throw new AssertionError(e);
        }
        Path old;
        try(var tmp=new Photo.Staged(dir)){
            old=tmp.path;
            tmp.commit(dir.resolve("committed"));
            Files.createFile(old);
        }
        if(!Files.exists(old)) throw new AssertionError("Deleted a reused temporary name");
        Files.delete(old);

        // Replace this test's own empty file with a nonempty directory to force cleanup failure.
        var primary=new java.io.IOException("simulated write failure");
        var stage=new Photo.Staged(dir);
        Path child=stage.path.resolve("child");
        try(stage){
            Files.delete(stage.path);
            Files.createDirectory(stage.path);
            Files.createFile(child);
            throw primary;
        } catch(java.io.IOException e){
            if(e!=primary || e.getSuppressed().length!=1 || !(e.getSuppressed()[0] instanceof java.io.IOException))
                throw new AssertionError(e);
        }
        Files.delete(child);
        Files.delete(stage.path);
    }

    // Repeat grey and isolated R, G, B rows. Each later frame shifts the ramp.
    private static int pixel(int index,int frame){
        index%=4*W;
        if(index==0) return 0;
        int v=(index+frame*71)&255;
        return index/W==0 ? v*0x010101 : v<<(8*(index/W-1));
    }

    private static byte[] check(Path dir,Photo photo,int frames,int stops,boolean sync) throws Exception {
        for(int f=0;f<frames;f++){
            int frame=f;
            photo.add(i->pixel(i,frame));
        }
        Path base=dir.resolve(frames+"_"+stops+"_"+sync);
        photo.save(base);
        byte[] bytes=Files.readAllBytes(Path.of(base+".dng"));
        if(bytes.length!=512+6*W*H) throw new AssertionError("DNG size");
        var raw=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).position(512);
        var png=ImageIO.read(Path.of(base+".png").toFile());
        double gain=Math.pow(2,stops/2.0);
        int previous=-1;
        for(int i=0;i<W*H;i++){
            int rgb=png.getRGB(i%W,i/W);
            for(int c=0;c<3;c++){
                double sum=0;
                for(int f=0;f<frames;f++){
                    double s=((pixel(i,f) >>> (8*c))&255)/255.0;
                    sum+=s<=.04045 ? s/12.92 : Math.pow((s+.055)/1.055,2.4);
                }
                double mean=sum/frames;
                double display=Math.min(1,mean*gain);
                double expected=65535*(sync ? display : mean);
                int value=Short.toUnsignedInt(raw.getShort());
                // Half a code of rounding plus float accumulation and gain error.
                if(Math.abs(value-expected)>.6)
                    throw new AssertionError(base+" raw "+i+"/"+c+": "+value+" vs "+expected);
                if(!sync && frames==1 && i<W && c==0){
                    if(value<=previous) throw new AssertionError("Collapsed grey "+i);
                    previous=value;
                }
                double srgb=display<=.0031308 ? 12.92*display : 1.055*Math.pow(display,1/2.4)-.055;
                int channel=(rgb >>> (16-8*c))&255;
                if(Math.abs(channel-255*srgb)>.501 || channel!=((photo.abgr(i) >>> (8*c))&255))
                    throw new AssertionError(base+" PNG/preview "+i+"/"+c);
            }
        }
        return Arrays.copyOfRange(bytes,512,bytes.length);
    }
}
