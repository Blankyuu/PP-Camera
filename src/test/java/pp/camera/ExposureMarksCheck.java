package pp.camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** CPU-only preview colors. Hex expectations use opaque ABGR, like NativeImage. */
final class ExposureMarksCheck {
    private static Meter grid(int w,int... pixels){
        ByteBuffer data=ByteBuffer.allocate(pixels.length*4).order(ByteOrder.LITTLE_ENDIAN);
        for(int pixel:pixels) data.putInt(pixel);
        var meter=new Meter();
        meter.cache(w,pixels.length/w,data.flip(),0,0);
        return meter;
    }
    private static void expect(long pair,int top,int bottom){
        if((int)pair!=top || (int)(pair>>>32)!=bottom)
            throw new AssertionError(String.format("expected %08x/%08x got %08x/%08x",
                top,bottom,(int)pair,(int)(pair>>>32)));
    }

    static void run(){
        var view=new ExposurePreview();
        // The neutral center supplies the base. A clipped green and full red
        // share a corner, with a dark sample in the opposite corner.
        int[] pixels=new int[9];
        Arrays.fill(pixels,0x80604020);
        pixels[0]=0xe0ff;
        pixels[8]=0;
        var meter=grid(3,pixels);
        expect(view.colors(meter,1,0,0,0,1,1),0xff604020,0xff714c27);
        expect(view.colors(meter,1,1,0,0,1,1),0xff714cb5,0xff508cb7);
        expect(view.colors(meter,1,2,0,0,1,1),0xff60afb7,0xffd08242);
        expect(view.colors(meter,1,0,0,0,1,1),0xff604020,0xff714c27);

        // Each point in an odd grid must flag exactly its own floor-partitioned cell.
        int[] cellX={0,0,1,1,2,2,2},cellY={0,0,1,1,1};
        int[] odd=new int[35];
        for(int point=0;point<odd.length;point++){
            Arrays.fill(odd,0x808080);
            odd[point]=0xffffff;
            var one=grid(7,odd);
            for(int y=0;y<2;y++) for(int x=0;x<3;x++){
                int base=(int)view.colors(one,0,0,x,y,3,2);
                boolean hit=cellX[point%7]==x && cellY[point/7]==y;
                int marked=base==0xffffffff?0xffa68cff:0xff7c61d5;
                expect(view.colors(one,0,1,x,y,3,2),hit?marked:base,base);
            }
        }
        // An undersized grid must not produce empty cells or out-of-range reads.
        var single=grid(1,0xe0ff);
        for(int y=0;y<5;y++) for(int x=0;x<7;x++)
            expect(view.colors(single,1,1,x,y,7,5),0xff5181ff,0xff2bc8ff);

        // Use linear values for thresholds. Two identical display codes may differ.
        expect(view.colors(grid(1,99),6,1,0,0,1,1),0xff000063,0xff0000ff);
        expect(view.colors(grid(1,100),6,1,0,0,1,1),0xff000064,0xff2b73ff);
        expect(view.colors(grid(1,0x2b2b2b),-6,2,0,0,1,1),0xff0a0a0a,0xffad6c39);
        expect(view.colors(grid(1,0x2c2c2c),-6,2,0,0,1,1),0xff0a0a0a,0xff0a0a0a);
        expect(view.colors(grid(1,252),0,2,0,0,1,1),0xff0000fc,0xff0000fc);
        expect(view.colors(grid(1,253),0,2,0,0,1,1),0xff3b95fe,0xff0000fd);
        expect(view.colors(grid(1,0xffffff),-6,1,0,0,1,1),0xffa68cff,0xff636363);

        // Repeated EV changes must not accumulate or modify the meter.
        for(int stops=-6;stops<=6;stops++){
            var photo=new Photo(1,1,stops);
            photo.add(i->pixels[4]);
            expect(view.colors(meter,stops,0,0,0,1,1),0xff604020,photo.abgr(0));
        }
        if(meter.generation()!=1 || meter.sample(1,1)!=pixels[4] || meter.total!=9 ||
           view.uploads!=0 || view.created!=0 || view.released!=0)
            throw new AssertionError("CPU-only marking changed the sample or texture");
    }
}
