package pp.camera;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.function.IntUnaryOperator;

final class Photo {
    // Candidate index only. Never quantize an average or an AA sample to a nearby code.
    private static final int[] CODE=new int[4096];
    private static final float[] LINEAR = new float[256];
    static {
        for(int i=0;i<256;i++){
            double x=i/255.0;
            LINEAR[i]=(float)(x<=0.04045 ? x/12.92 : Math.pow((x+0.055)/1.055,2.4));
            CODE[(int)(LINEAR[i]*4095)]=i;
        }
    }
    final int width,height;
    private float[] sum;
    private int[] nativePixels;
    long expandNs;

    // Ownership transfers once, before queuing. No NativeImage crosses threads.
    void takeSingle(int[] pixels){
        if(sum!=null||frames!=0||pixels.length!=width*height)throw new IllegalStateException();
        nativePixels=pixels;
        sampled();
    }
    private void expandSingle(){
        if(nativePixels==null)return;
        long begin=System.nanoTime();
        sum=new float[width*height*3];
        int j=0;
        for(int abgr:nativePixels){
            sum[j++]=LINEAR[abgr&255];
            sum[j++]=LINEAR[(abgr>>>8)&255];
            sum[j++]=LINEAR[(abgr>>>16)&255];
        }
        nativePixels=null;
        expandNs=System.nanoTime()-begin;
    }
    long targetNs,coveredNs,maxGapNs;
    private int[] previous;
    // The first bulk read is already an owned copy. Keep it as the previous
    // sample. All later tasks write disjoint ranges and finish before returning.
    private static final java.util.concurrent.ForkJoinPool INTEGRATION =
        new java.util.concurrent.ForkJoinPool(Math.clamp(Runtime.getRuntime().availableProcessors()-2,1,6));
    void integratePixels(long now,int[] pixels){
        if(pixels.length!=width*height)throw new IllegalArgumentException("sample size");
        if(frames==0){
            previous=pixels;
            firstSample=lastSample=now;firstEpochMs=System.currentTimeMillis();frames=1;
        }else integrate(now,i->pixels[i]);
    }
    // Linear interpolation, integrated analytically over each clipped interval.
    boolean integrate(long now,IntUnaryOperator source){
        long gap=now-lastSample;
        if(frames==0){
            previous=new int[width*height];
            for(int i=0;i<previous.length;i++)previous[i]=source.applyAsInt(i);
            firstSample=lastSample=now;firstEpochMs=System.currentTimeMillis();frames=1;
            return false;
        }
        if(gap<=0||gap>Math.min(targetNs,250000000L))throw new IllegalStateException("sampling gap");
        maxGapNs=Math.max(maxGapNs,gap);
        long dt=Math.min(gap,targetNs-coveredNs);
        float weight=(float)dt/targetNs;
        float right=weight*.5f*dt/gap,left=weight-right;
        if(previous.length<1_000_000)accumulate(0,previous.length,source,left,right);
        else INTEGRATION.submit(()->java.util.stream.IntStream.range(0,24).parallel().forEach(k->
            accumulate(k*previous.length/24,(k+1)*previous.length/24,source,left,right))).join();
        frames++;lastSample=now;coveredNs+=dt;
        if(coveredNs<targetNs)return false;
        previous=null;
        for(int i=0;i<sum.length;i++)sum[i]*=frames;
        return true;
    }
    private void accumulate(int from,int end,IntUnaryOperator source,float left,float right){
        for(int i=from,j=3*from;i<end;i++){
            int a=previous[i],b=source.applyAsInt(i);
            previous[i]=b;
            sum[j++]+=left*LINEAR[a&255]+right*LINEAR[b&255];
            sum[j++]+=left*LINEAR[(a>>>8)&255]+right*LINEAR[(b>>>8)&255];
            sum[j++]+=left*LINEAR[(a>>>16)&255]+right*LINEAR[(b>>>16)&255];
        }
    }
    Defocus blur;
    boolean professional,layerSaved;
    int lensMm;
    DepthFrame depthFrame;
    long displayReadNs;
    void saveLayer(SaveJournal journal){
        if(!professional)return;
        try{
            if(depthFrame==null||frames!=1||halfStops!=0)throw new IOException("Invalid layer");
            if(Files.getFileStore(journal.base.getParent()).getUsableSpace()<Negative.extra(width,height))
                throw new IOException("Insufficient disk for EXR");
            journal.data.setProperty("displayReadNs",Long.toString(displayReadNs));
            Negative.save(journal,width,height,depthFrame,sum,lensMm);
            layerSaved=true;
        }catch(Exception|OutOfMemoryError error){
            journal.data.setProperty("zStatus","failed");
            System.getLogger("pp.camera").log(System.Logger.Level.WARNING,"Original saved, EXR failed",error);
        }finally{depthFrame=null;}
    }
    private float[] rendered;
    String series="";
    String focus="",metering="manual",opticsState="unknown";
    int frames;
    private long firstSample,lastSample;
    long firstEpochMs;
    long gapAt(long now){return now-lastSample;}
    long spanNs(){ return lastSample-firstSample; }
    private void sampled(){
        lastSample=System.nanoTime();
        if(frames==0){ firstSample=lastSample; firstEpochMs=System.currentTimeMillis(); }
        frames++;
    }
    private final float gain;
    private final float dngGain;
    private final int halfStops;
    // Full output grid after averaging. Source and simulated clipping can overlap.
    record Report(int total,int dark,int sourceWhite,int clipped,int halfStops) {}
    long dngNs, pngNs, commitNs;
    private volatile Report report;
    Report report(){ return report; }
    static float channel(int value,float gain){
        return Math.min(1f,LINEAR[value&255]*gain);
    }
    Photo(int w,int h){
        this(w,h,0);
    }
    Photo(int w,int h,int halfStops){
        this(w,h,halfStops,false);
    }
    Photo(int w,int h,int halfStops,boolean syncDng){
        this(w,h,halfStops,syncDng,false);
    }
    Photo(int w,int h,int halfStops,boolean syncDng,boolean packed){
        this.halfStops=halfStops;
        gain=(float)Math.pow(2,halfStops*.5);
        // Freeze both outputs at capture. Simulated EV is display-only by default.
        dngGain=syncDng ? gain : 1f;
        width=w; height=h;
        if(!packed)sum=new float[w*h*3];
    }
    // NativeImage returns ABGR integers. Average light, not gamma-coded bytes.
    void add(IntUnaryOperator source){
        report=null;
        long start=System.nanoTime();
        dngNs=pngNs=commitNs=0;
        for(int i=0,j=0;i<width*height;i++){
            int pixel=source.applyAsInt(i);
            for(int c=0;c<3;c++,pixel>>>=8) sum[j++]+=LINEAR[pixel&255];
        }
        sampled();
    }
    // One double-resolution display frame, sampled in raster order within each box.
    // Keep its linear mean until preview/export so dark subpixels survive in DNG.
    void addBox2x(int sourceWidth,int sourceHeight,IntUnaryOperator source){
        if(frames!=0) throw new IllegalStateException("Box exposure must start empty");
        if(sourceWidth<=0 || sourceHeight<=0 || sourceWidth!=2L*width || sourceHeight!=2L*height ||
                (long)sourceWidth*sourceHeight>16_000_000L)
            throw new IllegalArgumentException("Invalid 2x source size");
        java.util.Objects.requireNonNull(source);
        report=null;
        long start=System.nanoTime();
        dngNs=pngNs=commitNs=0;
        int j=0;
        try {
            for(int y=0;y<sourceHeight;y+=2){
                for(int x=0;x<sourceWidth;x+=2){
                    int i=y*sourceWidth+x;
                    int tl=source.applyAsInt(i);
                    int tr=source.applyAsInt(i+1);
                    int bl=source.applyAsInt(i+sourceWidth);
                    int br=source.applyAsInt(i+sourceWidth+1);
                    for(int shift=0;shift<24;shift+=8){
                        float light=LINEAR[(tl>>>shift)&255]+LINEAR[(tr>>>shift)&255]
                                   +LINEAR[(bl>>>shift)&255]+LINEAR[(br>>>shift)&255];
                        sum[j++]=light*.25f;
                    }
                }
            }
            sampled();
        } finally {
            if(frames==0) java.util.Arrays.fill(sum,0,j,0f);
        }
    }
    static int encode(double x){
        return (int)Math.round(255*(x<=0.0031308 ? 12.92*x : 1.055*Math.pow(x,1/2.4)-0.055));
    }
    private static int display(float source,float adjusted,int[] lut){
        int code=CODE[(int)(source*4095)];
        return source==LINEAR[code]?lut[code]:encode(adjusted);
    }
    private int preview(int i,float exposure){
        return encode(Math.min(1f,(rendered==null?sum:rendered)[i]/frames*exposure));
    }
    boolean compensated(){ return halfStops!=0; }
    int abgr(int pixel){ return abgr(pixel,gain); }
    // Same completed spatial/temporal average as the PNG, before any EV gain.
    int beforeAbgr(int pixel){
        int i=pixel*3;
        return 0xff000000|encode(sum[i]/frames)|encode(sum[i+1]/frames)<<8|encode(sum[i+2]/frames)<<16;
    }
    private int abgr(int pixel,float exposure){
        int i=pixel*3;
        return 0xff000000 | preview(i,exposure) | preview(i+1,exposure)<<8 | preview(i+2,exposure)<<16;
    }
    void restoreFirst(int[] first){
        report=null;
        long start=System.nanoTime();
        dngNs=pngNs=commitNs=0;
        java.util.Arrays.fill(sum,0);
        long original=firstSample,epoch=firstEpochMs;
        int previous=frames;
        frames=0;
        add(i->first[i]);
        if(previous>1){ firstSample=lastSample=original; firstEpochMs=epoch; }
    }
    static final class Partial extends IOException {
        Partial(Throwable cause){ super("DNG saved, PNG failed",cause); }
    }
    // try-with-resources keeps a cleanup failure suppressed on the original failure.
    static final class Staged implements AutoCloseable {
        final Path path;
        private boolean moved;
        Staged(Path directory) throws IOException {
            this(directory,null);
        }
        Staged(Path directory,Path base) throws IOException {
            path=Files.createTempFile(directory,base==null?"pp_":base.getFileName()+"_",".part");
        }
        void commit(Path destination) throws IOException {
            Files.move(path,destination);
            moved=true;
        }
        public void close() throws IOException {
            if(!moved) Files.deleteIfExists(path);
        }
    }
    void save(Path base) throws IOException { save(base,null); }
    void save(Path base,java.util.function.Consumer<Path> afterDng) throws IOException {
        save(base,afterDng,null);
    }
    void save(Path base,java.util.function.Consumer<Path> afterDng,SaveJournal journal) throws IOException {
        report=null;
        long start=System.nanoTime();
        dngNs=pngNs=commitNs=0;
        if(frames==0) throw new IOException("Empty exposure");
        expandSingle();
        if(Files.exists(Path.of(base+".png"))) throw new FileAlreadyExistsException(base+".png");
        try(var tmp=new Staged(base.getParent(),base)){
            try(var out=Files.newOutputStream(tmp.path)){
                out.write(header(width,height));
                // One continuous little-endian strip. A block can split an RGB
                // triple but never a 16-bit sample. Do not pad the final block.
                byte[] block=new byte[64*1024];
                int used=0;
                for(float value:sum){
                    int x=Math.round(Math.min(1f,value/frames*dngGain)*65535);
                    block[used++]=(byte)x;
                    block[used++]=(byte)(x>>>8);
                    if(used==block.length){
                        out.write(block);
                        used=0;
                    }
                }
                if(used!=0) out.write(block,0,used);
            }
            long commit=System.nanoTime();
            dngNs=commit-start;
            if(journal!=null) journal.ready("dng",tmp.path);
            tmp.commit(Path.of(base+".dng"));
            commitNs=System.nanoTime()-commit;
        }
        Report completed;
        try {
            start=System.nanoTime();
            if(journal!=null) journal.mark("dngCommitted");
            if(afterDng!=null) afterDng.accept(base);
            try(var tmp=new Staged(base.getParent(),base)){
                if(blur!=null)rendered=blur.apply(sum,width,height);
                float[] colors=rendered==null?sum:rendered;
                BufferedImage png=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                int[] lut=new int[256];
                for(int c=0;c<256;c++) lut[c]=encode(Math.min(1f,LINEAR[c]*gain));
                int[] rgb=((java.awt.image.DataBufferInt)png.getRaster().getDataBuffer()).getData();
                int dark=0,sourceWhite=0,clipped=0;
                for(int y=0,i=0;y<height;y++) for(int x=0;x<width;x++,i+=3){
                    float r=colors[i]/frames,g=colors[i+1]/frames,b=colors[i+2]/frames;
                    float red=Math.min(1f,r*gain),green=Math.min(1f,g*gain),blue=Math.min(1f,b*gain);
                    if(.2126*red+.7152*green+.0722*blue<=.04/12.92) dark++;
                    if(r>=1 || g>=1 || b>=1) sourceWhite++;
                    if(halfStops>0 && (r<1 && red==1 || g<1 && green==1 || b<1 && blue==1)) clipped++;
                    rgb[y*width+x]=display(r,red,lut)<<16 | display(g,green,lut)<<8 | display(b,blue,lut);
                }
                var writer=ImageIO.getImageWritersByFormatName("png").next();
                try(var output=new javax.imageio.stream.FileImageOutputStream(tmp.path.toFile())){
                    writer.setOutput(output);
                    var options=writer.getDefaultWriteParam();
                    writer.write(null,new javax.imageio.IIOImage(png,null,null),options);
                } finally { writer.dispose(); }
                completed=new Report(width*height,dark,sourceWhite,clipped,halfStops);
                long commit=System.nanoTime();
                pngNs=commit-start;
                if(journal!=null) journal.ready("png",tmp.path);
                tmp.commit(Path.of(base+".png"));
                commitNs+=System.nanoTime()-commit;
            }
        } catch(IOException | RuntimeException | OutOfMemoryError e){
            throw new Partial(e);
        }
        report=completed;
    }

    // TIFF little endian, one uncompressed LinearRaw strip. XYZ D65 -> linear sRGB.
    static byte[] header(int width,int height){
        ByteBuffer b=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x002a4949).putInt(8).putShort((short)0);
        tag(b,254,4,1,0);
        tag(b,256,4,1,width);
        tag(b,257,4,1,height);
        tag(b,258,3,3,320);
        tag(b,259,3,1,1);
        tag(b,262,3,1,34892);
        tag(b,271,2,5,330);
        tag(b,272,2,10,340);
        tag(b,273,4,1,512);
        tag(b,274,3,1,1);
        tag(b,277,3,1,3);
        tag(b,278,4,1,height);
        tag(b,279,4,1,width*height*6);
        tag(b,284,3,1,1);
        tag(b,50706,1,4,0x0401);
        tag(b,50707,1,4,0x0101);
        tag(b,50708,2,10,340);
        tag(b,50717,4,1,65535);
        tag(b,50721,10,9,360);
        tag(b,50728,5,3,440);
        tag(b,50778,3,1,21);
        b.putShort(8,(short)((b.position()-10)/12));
        b.putInt(0);
        b.position(320);
        for(int i=0;i<3;i++) b.putShort((short)16);
        b.position(330).put("PPMC".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.position(340).put("PP Camera".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.position(360);
        for(int v:new int[]{32404542,-15371385,-4985314,-9692660,18760108,415560,556434,-2040259,10572252})
            b.putInt(v).putInt(10000000);
        b.position(440);
        for(int i=0;i<3;i++) b.putInt(1).putInt(1);
        return b.array();
    }
    private static void tag(ByteBuffer b,int id,int type,int count,int value){
        b.putShort((short)id).putShort((short)type).putInt(count).putInt(value);
    }
}
