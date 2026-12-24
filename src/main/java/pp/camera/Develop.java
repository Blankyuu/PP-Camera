package pp.camera;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Linear RGB edits relative to the selected source. The capture EV is descriptive only. */
final class Develop {
    record Edit(int ev,int shadows,int highlights) {
        Edit {
            if(ev< -6||ev>6||shadows< -6||shadows>6||highlights< -6||highlights>6)
                throw new IllegalArgumentException();
        }
        int map(double x){
            // Monotone channel curves, anchored at black and white.
            double lift=Math.pow(2,shadows/3.);
            double y=x*lift/(1+(lift-1)*x);
            y+=highlights/6.*y*y*(1-y);
            return Photo.encode(Math.min(1,y*Math.pow(2,ev*.5)));
        }
    }
    static final Edit ZERO=new Edit(0,0,0);
    final int w,h;
    final Path file; Path recordFile; boolean recovered; private String revision;
    final String hash,source;
    private final Path pngPath;
    final String pngHash;
    private final Path legacy;
    
    boolean negative(){return raw!=null;}
    private final BufferedImage png;
    private final byte[] raw;
    private static String digest(byte[] data){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    static Properties read(Path file)throws IOException{
        if(!Files.isRegularFile(file,NOFOLLOW_LINKS))throw new IOException();
        var p=new Properties();
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
            byte[] data=in.readNBytes(65537);
            if(data.length>65536)throw new IOException();
            p.load(new ByteArrayInputStream(data));
        }
        return p;
    }
    Develop(AlbumFiles files,AlbumFiles.Entry e)throws IOException{
        this(files,e,false,null);
    }
    Develop(AlbumFiles files,AlbumFiles.Entry e,boolean negative,String expected)throws IOException{
        Path image=Path.of(e.base()+".png"),dng=Path.of(e.base()+".dng");
        if(!Files.isRegularFile(image,NOFOLLOW_LINKS)||Files.size(image)>96L<<20)throw new IOException();
        var loaded=files.load(e);
        String digest=loaded.hash();
        if(expected!=null&&!expected.equals(digest))throw new IOException("album changed");
        pngPath=image;pngHash=digest;
        var rgb=loaded.pixels();
        if(rgb==null)throw new IOException();
        w=rgb.getWidth();h=rgb.getHeight();
        String ev="?";
        byte[] bytes=null;
        try{
            var p=read(Path.of(e.base()+".properties"));
            if(!e.name().equals(p.getProperty("stem"))||!digest.equals(p.getProperty("pngHash"))
                ||!"2".equals(p.getProperty("schema"))||!"complete".equals(p.getProperty("status")))throw new IOException();
            int half=Integer.parseInt(p.getProperty("halfStops"));
            if(half< -6||half>6)throw new IOException();
            ev=String.valueOf(half*.5);
            if(negative&&"false".equals(p.getProperty("syncDng"))&&Files.isRegularFile(dng,NOFOLLOW_LINKS)
                &&Files.size(dng)==512L+6L*w*h){
                byte[] candidate=Files.readAllBytes(dng);
                if(Arrays.equals(Photo.header(w,h),Arrays.copyOf(candidate,512))
                    &&candidate.length==512+6*w*h&&p.getProperty("dngHash","").equals(digest(candidate))){
                    bytes=candidate;digest=p.getProperty("dngHash");
                }
            }
        }catch(IOException|IllegalArgumentException ignored){}
        if(negative&&bytes==null)throw new IOException("unverified negative");
        raw=bytes;png=raw==null?rgb:null;
        file=raw==null?image:dng;hash=digest;
        source=raw==null?"PNG · "+ev+" EV":"LinearRaw DNG · 0 EV";
        String id=UUID.nameUUIDFromBytes((file.getFileName()+"|"+hash).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        legacy=file.resolveSibling(id+".ppedit");
        recordFile=file.resolveSibling(id+"-v2.ppedit");
    }
    Edit open(){
        for(int i=0;i<16;i++){
            try{return restore();}
            catch(IOException|IllegalArgumentException bad){
                recovered=true;revision=null;
                recordFile=file.resolveSibling(recordFile.getFileName().toString().split("[.]")[0]+"."+(i+1)+".ppedit");
            }
        }
        throw new IllegalStateException("too many damaged edits");
    }
    Edit restore()throws IOException{
        if(Files.notExists(recordFile,NOFOLLOW_LINKS)){
            if(recovered)return ZERO;
            for(int i=0;i<16;i++){
                Path old=i==0?legacy:legacy.resolveSibling(legacy.getFileName().toString().replace(".ppedit","."+i+".ppedit"));
                if(Files.notExists(old,NOFOLLOW_LINKS))break;
                try{
                    if(!Files.isRegularFile(old,NOFOLLOW_LINKS)||Files.size(old)>65536)throw new IOException();
                    String h=SaveJournal.hash(old);
                    Edit value=parse(old,"1");
                    if(!h.equals(SaveJournal.hash(old)))throw new IOException();

                    return value;
                }catch(IOException|IllegalArgumentException invalid){recovered=true;}
            }
            return ZERO;
        }
        if(!Files.isRegularFile(recordFile,NOFOLLOW_LINKS)||Files.size(recordFile)>65536)throw new IOException();
        String observed=SaveJournal.hash(recordFile);
        Edit result=parse(recordFile,"2");
        if(!observed.equals(SaveJournal.hash(recordFile)))throw new IOException();
        revision=observed;return result;
    }
    private Edit parse(Path path,String version)throws IOException{
        var p=read(path);
        if("2".equals(version)&&!pngHash.equals(p.getProperty("pngHash")))throw new IOException();
        if(!version.equals(p.getProperty("version"))||!hash.equals(p.getProperty("sha256"))
            ||!file.getFileName().toString().equals(p.getProperty("original")))throw new IOException();
        Edit result=new Edit(Integer.parseInt(p.getProperty("ev")),Integer.parseInt(p.getProperty("shadows")),
            Integer.parseInt(p.getProperty("highlights")));
        return result;
    }
    private void validate()throws IOException{
        if(!hash.equals(SaveJournal.hash(file))||raw!=null&&!pngHash.equals(SaveJournal.hash(pngPath)))
            throw new IOException("source changed");
        if(revision==null?!Files.notExists(recordFile,NOFOLLOW_LINKS):!revision.equals(SaveJournal.hash(recordFile)))
            throw new IOException("record changed");
    }
    void save(Edit edit)throws IOException{
        Path lock=recordFile.resolveSibling(recordFile.getFileName()+".lock");
        try(var channel=java.nio.channels.FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            var held=channel.tryLock()){
            if(held==null)throw new IOException("edit busy");
            commit(edit);
        }catch(java.nio.channels.OverlappingFileLockException busy){throw new IOException(busy);}
    }
    private void commit(Edit edit)throws IOException{
        validate();
        var p=new Properties();
        p.setProperty("version","2");p.setProperty("pngHash",pngHash);p.setProperty("sha256",hash);
        p.setProperty("original",file.getFileName().toString());
        p.setProperty("ev",""+edit.ev);p.setProperty("shadows",""+edit.shadows);p.setProperty("highlights",""+edit.highlights);
        Path tmp=Files.createTempFile(file.getParent(),"edit",".tmp");
        try{
            try(var out=Files.newOutputStream(tmp)){p.store(out,"PP Camera / half stops");}
            String next=SaveJournal.hash(tmp);
            validate();
            if(revision==null) Files.move(tmp,recordFile);
            else {
                if(!revision.equals(SaveJournal.hash(recordFile)))throw new IOException("record changed");
                Files.move(tmp,recordFile,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            }
            revision=next;
        }finally{Files.deleteIfExists(tmp);}
    }
    BufferedImage render(Edit edit){return render(edit,1);}
    BufferedImage preview(Edit edit){
        return render(edit,(Math.max(w,h)+1279)/1280);
    }
    private BufferedImage render(Edit edit,int step){
        return renderPixels(png,raw,w,h,edit,step);
    }
    private static BufferedImage renderPixels(BufferedImage png,byte[] raw,int w,int h,Edit edit,int step){
        int[] lut=new int[raw==null?256:65536];
        for(int i=0;i<lut.length;i++){
            double x=i/255.;
            lut[i]=edit.map(raw!=null?i/65535.:(x<=.04045?x/12.92:Math.pow((x+.055)/1.055,2.4)));
        }
        var out=new BufferedImage((w+step-1)/step,(h+step-1)/step,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<h;y+=step)for(int x=0;x<w;x+=step){
            int pos=512+6*(y*w+x);
            int c=png!=null?png.getRGB(x,y):-1;
            int value=c&0xff000000;
            for(int shift=16;shift>=0;shift-=8){
                int code=raw==null?(c>>>shift)&255:(raw[pos++]&255)|((raw[pos++]&255)<<8);
                value|=lut[code]<<shift;
            }
            out.setRGB(x/step,y/step,value);
        }
        return out;
    }
    static int original(Path copy,java.util.List<AlbumFiles.Entry> rows)throws IOException{
        var p=read(Path.of(copy+".pplink"));
        String name=p.getProperty("source","");
        if(!matches(copy,p.getProperty("copy")))return -1;
        for(int i=0;i<rows.size();i++){
            var row=rows.get(i);
            String ext=name.equals(row.name()+".dng")?".dng":".png";
            if(name.equals(row.name()+ext)&&matches(Path.of(row.base()+ext),p.getProperty("hash"))
                &&matches(Path.of(row.base()+".png"),p.getProperty("pngHash")))return i;
        }
        return -1;
    }
    private static boolean matches(Path file,String expected)throws IOException{
        return Files.isRegularFile(file,NOFOLLOW_LINKS)&&Files.size(file)<100_000_000&&SaveJournal.hash(file).equals(expected);
    }
    // Only the camera's exact, unsynchronised LinearRaw layout is recoverable.
    // Never use a sidecar path, edit record or an inferred depth map.
    static Path recoverCopy(AlbumFiles.Entry e)throws IOException{
        Path base=e.base(),file=Path.of(base+".dng"),image=Path.of(base+".png");
        Path meta=Path.of(base+".properties");
        var p=read(meta);
        if(!Files.notExists(image,NOFOLLOW_LINKS)||!Files.isRegularFile(file,NOFOLLOW_LINKS)
                ||!e.name().equals(p.getProperty("stem"))||!(e.name()+".dng").equals(p.getProperty("dng"))
                ||!"2".equals(p.getProperty("schema"))||!"false".equals(p.getProperty("syncDng"))
                ||!("complete".equals(p.getProperty("status"))||"dngOnly".equals(p.getProperty("status"))))
            throw new IOException("unverified negative");
        String[] size=p.getProperty("output","").split("x",-1);
        if(size.length!=2)throw new IOException("invalid dimensions");
        int w=Integer.parseInt(size[0]),h=Integer.parseInt(size[1]);
        if(w<=0||h<=0||(long)w*h>16_000_000||Files.size(file)!=512L+6L*w*h)
            throw new IOException("invalid size");
        byte[] bytes;
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){bytes=in.readNBytes(513+6*w*h);}
        if(bytes.length!=512+6*w*h||!Arrays.equals(Photo.header(w,h),Arrays.copyOf(bytes,512))
                ||!digest(bytes).equals(p.getProperty("dngHash")))throw new IOException("negative changed");
        var pixels=renderPixels(null,bytes,w,h,ZERO,1);
        Path tmp=Files.createTempFile(base.getParent(),"recover-",".tmp");
        try{
            try(var out=Files.newOutputStream(tmp)){if(!ImageIO.write(pixels,"png",out))throw new IOException();}
            if(!Files.notExists(image,NOFOLLOW_LINKS)||!p.equals(read(meta))
                    ||!SaveJournal.hash(file).equals(p.getProperty("dngHash")))throw new IOException("changed");
            return Files.move(tmp,file.resolveSibling("Recovered_"+UUID.randomUUID()+".png"));
        }finally{Files.deleteIfExists(tmp);}
    }
    Path export(Edit edit)throws IOException{
        return export(edit,null,Refocus.CLEAR);
    }
    Path export(Edit edit,Negative.Layer layer,Refocus focus)throws IOException{
        var pixels=render(edit);
        if(layer!=null){
            if(negative())throw new IOException("PNG required");
            Path base=Path.of(file.toString().substring(0,file.toString().length()-4));
            if(!Negative.open(base,w,h,pngHash).hash().equals(layer.hash()))throw new IOException("layer changed");
            pixels=focus.render(pixels,layer);
        }
        validate();
        Path tmp=Files.createTempFile(file.getParent(),"export",".tmp");
        try{
            try(var out=Files.newOutputStream(tmp)){if(!ImageIO.write(pixels,"png",out))throw new IOException();}
            Path dest=file.resolveSibling("Edit_"+UUID.randomUUID()+".png");
            validate();
            Path link=dest.resolveSibling(dest.getFileName()+".pplink");
            Properties p=new Properties();
            p.setProperty("source",file.getFileName().toString());
            p.setProperty("hash",hash);p.setProperty("pngHash",pngHash);p.setProperty("copy",SaveJournal.hash(tmp));
            p.setProperty("edit","v1 "+edit);
            if(layer!=null){p.setProperty("exrHash",layer.hash());p.setProperty("focus",focus.toString());}
            try(var stream=Files.newOutputStream(link,StandardOpenOption.CREATE_NEW)){p.store(stream,null);}
            try{return Files.move(tmp,dest);}catch(IOException fail){Files.deleteIfExists(link);throw fail;}
        }finally{Files.deleteIfExists(tmp);}
    }
}
