package pp.camera;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.charset.StandardCharsets.US_ASCII;

/** Append-only checksummed checkpoints. Only closed encoders may issue a digest. */
final class SaveJournal implements AutoCloseable {
    private static final System.Logger LOG=System.getLogger("pp.camera");
    private final FileChannel channel;
    final Properties data;
    final Path base;
    SaveJournal(Path base,Properties data) throws IOException {
        this.data=data;
        this.base=base;
        data.setProperty("stem",base.getFileName().toString());
        channel=FileChannel.open(base.resolveSibling(data.getProperty("id")+".ppjob"),CREATE_NEW,WRITE);
        try { channel.lock(); mark("encoding"); }
        catch(IOException | RuntimeException e){ channel.close(); throw e; }
    }
    private static MessageDigest sha(){
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException e){ throw new AssertionError(e); }
    }
    static String hash(Path path) throws IOException {
        try(var in=new DigestInputStream(Files.newInputStream(path,NOFOLLOW_LINKS),sha())){
            in.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        }
    }
    void mark(String phase) throws IOException {
        data.setProperty("stage",phase);
        var bytes=new ByteArrayOutputStream();
        data.store(bytes,null);
        byte[] raw=bytes.toByteArray();
        String line=HexFormat.of().formatHex(sha().digest(raw))+" "+Base64.getEncoder().encodeToString(raw)+"\n";
        ByteBuffer buf=US_ASCII.encode(line);
        while(buf.hasRemaining()) channel.write(buf);
        channel.force(false);
    }
    void ready(String type,Path file) throws IOException {
        data.setProperty(type+"Hash",hash(file));
        mark(type+"Ready");
    }
    public void close() throws IOException { channel.close(); }

    static void publish(Path base,Properties snapshot,boolean complete) throws IOException {
        Properties props=(Properties)snapshot.clone();
        props.remove("stage");
        if(complete) props.setProperty("png",base.getFileName()+".png");
        props.setProperty("status",complete?"complete":"dngOnly");
        try(var tmp=new Photo.Staged(base.getParent(),base)){
            try(var out=Files.newOutputStream(tmp.path)){ props.store(out,"PP Camera"); }
            tmp.commit(Path.of(base+".properties"));
        }
    }
    static void recover(Path dir){
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS)) return;
        try(var files=Files.newDirectoryStream(dir)){
            for(Path file:files){
                String name=file.getFileName().toString();
                try {
                    if(name.endsWith(".ppjob")) inspect(file);
                    else if(name.endsWith(".part")) warn(file,"uncommitted, retained");
                    else if(name.endsWith(".dng") && name.matches("[0-9_]+[a-f0-9-]{36}_\\w+\\.dng")
                            && Files.notExists(dir.resolve(name.substring(20,56)+".ppjob")))
                        warn(file,"no journal, retained");
                } catch(Exception e){ warn(file,e.toString()); }
            }
        } catch(Exception e){ warn(dir,e.toString()); }
    }
    static void warn(Path file,String reason){
        LOG.log(System.Logger.Level.WARNING,"PP recovery "+file.getFileName()+" "+reason);
    }
    private static void inspect(Path file) throws IOException {
        if(!Files.isRegularFile(file,NOFOLLOW_LINKS)) throw new IOException("unsafe journal");
        try(var ch=FileChannel.open(file,READ,WRITE,NOFOLLOW_LINKS); var lock=ch.tryLock()){
            if(lock==null) return;
            if(ch.size()>65536) throw new IOException("oversize journal");
            ByteBuffer buffer=ByteBuffer.allocate((int)ch.size());
            while(buffer.hasRemaining() && ch.read(buffer)>0){}
            Properties p=null;
            for(String line:US_ASCII.decode(buffer.flip()).toString().split("\n")){
                if(line.length()<66) break;
                byte[] raw;
                try { raw=Base64.getDecoder().decode(line.substring(65)); }
                catch(IllegalArgumentException e){ break; }
                if(!HexFormat.of().formatHex(sha().digest(raw)).equals(line.substring(0,64))) break;
                p=new Properties();
                p.load(new ByteArrayInputStream(raw));
            }
            if(p==null) throw new IOException("invalid journal");
            String id=UUID.fromString(p.getProperty("id")).toString(), stem=p.getProperty("stem");
            if(!file.getFileName().toString().equals(id+".ppjob") ||
               !stem.matches("[0-9]{8}_[0-9]{6}_[0-9]{3}(_S[a-f0-9-]{36}_[123])?_"+id+"_[a-z0-9]+") ||
               !stem.endsWith("_"+p.getProperty("mode")) || !(stem+".dng").equals(p.getProperty("dng")))
                throw new IOException("identity mismatch");
            Path base=file.resolveSibling(stem), meta=Path.of(base+".properties");
            if(!Files.notExists(meta,NOFOLLOW_LINKS)){
                if(!Files.isRegularFile(meta,NOFOLLOW_LINKS)||Files.size(meta)>16384) throw new IOException("unsafe metadata");
                Properties actual=new Properties();
                try(var in=Files.newInputStream(meta,NOFOLLOW_LINKS)){ actual.load(in); }
                p.remove("stage");
                if("complete".equals(actual.getProperty("status"))) p.setProperty("png",stem+".png");
                p.setProperty("status",p.containsKey("png")?"complete":"dngOnly");
                if(p.containsKey("zStatus")&&"failed".equals(actual.getProperty("zStatus")))p.setProperty("zStatus","failed");
                if("pending".equals(p.getProperty("zStatus"))&&"saved".equals(actual.getProperty("zStatus"))&&
                    p.containsKey("exrHash"))p.setProperty("zStatus","saved");
                if(!p.equals(actual)) throw new IOException("metadata mismatch, retained");
                return;
            }
            boolean complete=false;
            for(String type:List.of("dng","png")){
                Path image=Path.of(base+"."+type);
                if(type.equals("png") && Files.notExists(image,NOFOLLOW_LINKS)) break;
                if(!Files.isRegularFile(image,NOFOLLOW_LINKS) || !hash(image).equals(p.getProperty(type+"Hash")))
                    throw new IOException(type+" missing or unverified, retained");
                complete=type.equals("png");
            }
            if(p.containsKey("zStatus")){
                Path layer=Path.of(base+".exr");
                boolean valid=false;
                try{
                    valid=complete&&Files.isRegularFile(layer,NOFOLLOW_LINKS)&&Files.size(layer)<120_000_000L&&
                        hash(layer).equals(p.getProperty("exrHash"));
                }catch(IOException unavailable){warn(layer,"unreadable EXR");}
                p.setProperty("zStatus",valid?"saved":"failed");
            }
            publish(base,p,complete);
            warn(file,complete?"metadata restored":"DNG only, metadata restored");
        }
    }
}
