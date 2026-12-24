package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;

final class BoxCheck {
    private static final int W=129, H=129;

    static void run() throws Exception {
        invalid();
        retry();
        var dir=Files.createTempDirectory(Path.of("build"),"box-");
        byte[] neutral=null;
        for(int ev:new int[]{0,-6,1,6}){
            byte[] raw=check(dir,ev,false);
            if(neutral==null) neutral=raw;
            if(!Arrays.equals(neutral,raw)) throw new AssertionError("EV altered protected box DNG");
            check(dir,ev,true);
        }
        System.out.println("Box samples "+dir);
    }

    private static void reject(Photo photo,int w,int h){
        try {
            photo.addBox2x(w,h,i->{throw new AssertionError("invalid input read");});
            throw new AssertionError("accepted "+w+"x"+h);
        } catch(IllegalArgumentException expected){}
        if(photo.frames!=0) throw new AssertionError("invalid input advanced frames");
    }

    private static void invalid(){
        var photo=new Photo(3,5);
        reject(photo,0,10);
        reject(photo,6,-10);
        reject(photo,5,10);
        reject(photo,6,11);
        reject(photo,10,6);
        reject(photo,Integer.MAX_VALUE,Integer.MAX_VALUE);
        reject(new Photo(2001,2000),4002,4000);
        photo.addBox2x(6,10,i->0xff0000ff);
        try {
            photo.addBox2x(6,10,i->{throw new AssertionError("nonempty photo read");});
            throw new AssertionError("accepted second exposure");
        } catch(IllegalStateException expected){}
        if(photo.frames!=1 || photo.abgr(14)!=0xff0000ff) throw new AssertionError("changed exposure");
    }

    private static void retry(){
        for(boolean box:new boolean[]{true,false}){
            var photo=new Photo(3,5);
            var failure=new IllegalStateException("readback");
            try {
                photo.addBox2x(6,10,i->{if(i==59) throw failure; return 0xffffffff;});
                throw new AssertionError("missing readback failure");
            } catch(IllegalStateException actual){
                if(actual!=failure || photo.frames!=0) throw new AssertionError(actual);
            }
            if(box) photo.addBox2x(6,10,i->0);
            else photo.add(i->0);
            for(int i=0;i<15;i++)
                if(photo.frames!=1 || photo.abgr(i)!=0xff000000) throw new AssertionError("retry leak");
        }
        var contrast=new Photo(1,1);
        contrast.addBox2x(2,2,i->(i&1)==0?0x00ffffff:0xff000000);
        if(contrast.abgr(0)!=0xffbcbcbc) throw new AssertionError("expected linear half white");
    }

    private static int sourceIndex(int output,int corner){
        int column=2*(output%W)+(corner%2);
        int row=2*(output/W)+(corner/2);
        return row*(2*W)+column;
    }

    private static int source(int index){
        int x=index%(2*W), y=index/(2*W);
        // A single code of red in one subpixel. The preview rounds to black,
        // while protected LinearRaw must retain the fractional radiance.
        if(x<2 && y<2) return index==0?1:0;
        return ((index*13)&255) | (((index*37+y)&255)<<8) | (((index*71+x)&255)<<16) | (x<<24);
    }

    private static byte[] check(Path dir,int stops,boolean sync) throws Exception {
        var box=new Photo(W,H,stops,sync);
        int[] count={0};
        box.addBox2x(2*W,2*H,i->{
            int k=count[0]++;
            if(i!=sourceIndex(k/4,k%4)) throw new AssertionError("box read order at "+k);
            return source(i);
        });
        if(count[0]!=4*W*H || box.frames!=1) throw new AssertionError("box sample count");
        // Four independently extracted subimages exercise the existing stack
        // path, including the float summation order, gain and output rounding.
        var reference=new Photo(W,H,stops,sync);
        for(int k=0;k<4;k++){
            int corner=k;
            reference.add(i->source(sourceIndex(i,corner)));
        }
        Path actual=dir.resolve("box_"+stops+"_"+sync), ref=dir.resolve("ref_"+stops+"_"+sync);
        box.save(actual);
        reference.save(ref);
        var png=ImageIO.read(Path.of(actual+".png").toFile());
        if(png.getWidth()!=W || png.getHeight()!=H) throw new AssertionError("wrong box size");
        for(int i=0;i<W*H;i++){
            int rgb=png.getRGB(i%W,i/W)&0xffffff;
            if(box.abgr(i)!=reference.abgr(i) || rgb!=Integer.reverseBytes(reference.abgr(i))>>>8)
                throw new AssertionError("box preview or PNG "+i);
        }
        var raw=Path.of(actual+".dng");
        if(Files.mismatch(raw,Path.of(ref+".dng"))!=-1) throw new AssertionError("box LinearRaw mismatch");
        byte[] bytes=Files.readAllBytes(raw);
        if(!sync && ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(512)!=5)
            throw new AssertionError("lost dark subpixel");
        return bytes;
    }
}
