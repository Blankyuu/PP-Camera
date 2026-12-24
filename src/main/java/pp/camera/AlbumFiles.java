package pp.camera;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Never trust file references from a sidecar. Only exact sibling names are associated. */
final class AlbumFiles {

    record Entry(Path base,boolean png,boolean dng,boolean meta,boolean star) {
        String group(){
            String s=name();
            if(s.length()<61||!s.startsWith("_S",19)||!s.substring(21,57).matches("[a-f0-9-]{36}")||
                !s.substring(57,60).matches("_[123]_"))return "";
            return s.substring(21,57);
        }
        String frame(){return name().substring(58,59);}
        String name(){return base.getFileName().toString();}
        Entry favorite(boolean value){return new Entry(base,png,dng,meta,value);}
    }
    record Loaded(BufferedImage pixels,String info,String problem,String hash,Map<String,String> details){
        Loaded(BufferedImage pixels,String info,String problem,Map<String,String> details){this(pixels,info,problem,"",details);}
    }
    private final Path folder,stars;
    final Map<String,String> covers=new java.util.concurrent.ConcurrentHashMap<>();
    void cover(Entry e)throws IOException{
        if(e.group().isEmpty()||!e.png())throw new IOException();
        Files.createDirectories(stars);
        if(!Files.isDirectory(stars,NOFOLLOW_LINKS))throw new IOException();
        Path tmp=Files.createTempFile(stars,"cover",".tmp");
        try{
            Files.writeString(tmp,e.frame(),NOFOLLOW_LINKS,StandardOpenOption.WRITE);
            Files.move(tmp,stars.resolve(e.group()+".cover"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            covers.put(e.group(),e.frame());
        }finally{Files.deleteIfExists(tmp);}
    }
    AlbumFiles(Path game){
        folder=game.resolve("screenshots/PP_Camera");
        stars=game.resolve("config/pp_camera_stars");
    }
    private Path marker(Path base){
        return stars.resolve(UUID.nameUUIDFromBytes(base.getFileName().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))+".flag");
    }
    void favorite(Entry e,boolean state)throws IOException{
        Files.createDirectories(stars);
        if(!Files.isDirectory(stars,NOFOLLOW_LINKS))throw new IOException();
        Path p=marker(e.base());
        Path tmp=Files.createTempFile(stars,"star-",".tmp");
        try{
            Files.writeString(tmp,state?"1":"0",NOFOLLOW_LINKS,StandardOpenOption.WRITE);
            Files.move(tmp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    private static boolean exists(Path base,String suffix){return Files.isRegularFile(Path.of(base+suffix),NOFOLLOW_LINKS);}
    List<Entry> scan()throws IOException{
        if(Files.notExists(folder,NOFOLLOW_LINKS))return List.of();
        if(!Files.isDirectory(folder,NOFOLLOW_LINKS))throw new IOException();
        var recent=new TreeSet<Path>();
        try(var paths=Files.newDirectoryStream(folder)){
            for(Path p:paths){
                String n=p.getFileName().toString();
                int dot=n.lastIndexOf('.');
                if(dot<=0||!Set.of(".png",".dng",".properties").contains(n.substring(dot))||!Files.isRegularFile(p,NOFOLLOW_LINKS))continue;
                String stem=n.substring(0,dot);
                if(stem.equals(".")||stem.equals(".."))continue;
                recent.add(folder.resolve(stem));

            }
        }
        var rows=new ArrayList<Entry>();
        for(Path base:recent.descendingSet()){
            boolean star=false;
            Path m=marker(base);
            if(Files.isDirectory(stars,NOFOLLOW_LINKS)&&Files.isRegularFile(m,NOFOLLOW_LINKS)){
                try(var in=Files.newInputStream(m,NOFOLLOW_LINKS)){star=in.read()=='1';}
                catch(IOException ignored){}
            }
            rows.add(new Entry(base,exists(base,".png"),exists(base,".dng"),exists(base,".properties"),star));
        }
        for(var e:rows)if(!e.group().isEmpty()&&Files.isDirectory(stars,NOFOLLOW_LINKS)){
            Path p=stars.resolve(e.group()+".cover");
            if(Files.isRegularFile(p,NOFOLLOW_LINKS))try(var in=Files.newInputStream(p,NOFOLLOW_LINKS)){
                if(in.read()==e.frame().charAt(0)&&in.read()==-1)covers.put(e.group(),e.frame());
            }catch(IOException ignored){}
        }
        var dates=new HashMap<Entry,java.nio.file.attribute.FileTime>();
        for(var e:rows)try{
            dates.put(e,Files.getLastModifiedTime(Path.of(e.base()+(e.png()?".png":e.dng()?".dng":".properties")),NOFOLLOW_LINKS));
        }catch(IOException gone){dates.put(e,java.nio.file.attribute.FileTime.fromMillis(0));}
        rows.sort(Comparator.comparing(dates::get).reversed()); // stable reverse stem on ties
        return rows;
    }
    // No file links or arbitrary keys from sidecars. Keep formatting and control codes out of the GUI.
    private static Map<String,String> details(Properties p){
        var out=new HashMap<String,String>();
        for(String key:List.of("projection","focus","metering","opticsState","version","input","output","source",
            "mode","targetNs","coveredNs","maxGapNs","sampleSpanNs","delaySeconds","syncDng","frames","halfStops")){
            String value=p.getProperty(key,"");
            if(value.matches("[a-zA-Z0-9 =.,_/+!°∞–→?%-]{1,320}"))out.put(key,value);
        }
        return Map.copyOf(out);
    }
    Loaded load(Entry e){return load(e,false);}
    Loaded load(Entry e,boolean small){
        String info="";
        Map<String,String> data=Map.of();
        if(e.meta()){
            try(var in=Files.newInputStream(Path.of(e.base()+".properties"),NOFOLLOW_LINKS)){
                byte[] bytes=in.readNBytes(65537);
                if(bytes.length>65536)throw new IOException();
                Properties p=new Properties();p.load(new ByteArrayInputStream(bytes));
                int ev=Integer.parseInt(p.getProperty("halfStops"));
                int frames=Integer.parseInt(p.getProperty("frames"));
                if(!e.name().equals(p.getProperty("stem"))||ev< -6||ev>6||frames<1||frames>16&&Long.parseLong(p.getProperty("targetNs","0"))<=0)throw new IOException();
                if(!small)data=details(p);
                info="  "+ev*.5+" EV  "+frames+"f";
                String detail=String.join(" ",p.getProperty("mode",""),p.getProperty("source",""),p.getProperty("input",""),p.getProperty("delaySeconds","0")+"s");
                if(detail.matches("[a-zA-Z0-9 ]{1,64}"))info+="  "+detail;
            } catch(Exception bad){info="  ?";}
        }
        if(!e.png())return new Loaded(null,info,e.dng()?"onlyRaw":"missing",data);
        Path path=Path.of(e.base()+".png");
        try{
            if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>96L<<20)throw new IOException();
            String hash=small?"":SaveJournal.hash(path);
            try(var input=new FileImageInputStream(path.toFile())){
                var reader=ImageIO.getImageReadersByFormatName("png").next();
                try{
                    reader.setInput(input,true,true);
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w<1||h<1||w>16384||h>16384||(long)w*h>16000000)return new Loaded(null,info,"largePhoto",data);
                    var param=reader.getDefaultReadParam();
                    if(small){
                        int step=Math.max(1,(Math.max(w,h)+63)/64);
                        param.setSourceSubsampling(step,step,0,0);
                    }
                    var image=reader.read(0,param);
                    if(!small&&!hash.equals(SaveJournal.hash(path)))throw new IOException();
                    return new Loaded(image,info,"",hash,data);
                }finally{reader.dispose();}
            }
        }catch(IOException|RuntimeException|OutOfMemoryError ex){return new Loaded(null,info,"badPhoto",data);}
    }
}
