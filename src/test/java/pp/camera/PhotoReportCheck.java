package pp.camera;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

final class PhotoReportCheck {
    private static void expect(Photo photo,Photo.Report expected){
        if(!java.util.Objects.equals(photo.report(),expected))
            throw new AssertionError("expected "+expected+" got "+photo.report());
    }

    static void run() throws Exception {
        Path dir=Files.createTempDirectory(Path.of("build"),"report-");
        // The same pixel can contain an already full channel and a newly clipped one.
        int[] colors={0,0xffffff,0xe0ff,0xe00000,0x808080};
        for(boolean sync:new boolean[]{false,true}){
            var mixed=new Photo(colors.length,1,1,sync);
            mixed.add(i->colors[i]);
            expect(mixed,null);
            mixed.save(dir.resolve("mixed-"+sync),p->expect(mixed,null));
            expect(mixed,new Photo.Report(5,1,2,2,1));
        }
        var tiny=new Photo(513,257);
        tiny.add(i->i==513*257-1?0xff0000:0);
        tiny.save(dir.resolve("last"));
        expect(tiny,new Photo.Report(513*257,513*257-1,1,0,0));

        // Rounded sRGB codes cannot stand in for the unquantized thresholds.
        var white=new Photo(2,1,6);
        white.add(i->99+i);
        white.save(dir.resolve("round-white"));
        expect(white,new Photo.Report(2,0,0,1,6));
        var png=ImageIO.read(dir.resolve("round-white.png").toFile());
        if(png.getRGB(0,0)!=0xffff0000 || png.getRGB(1,0)!=0xffff0000)
            throw new AssertionError("expected two identical display reds");
        var dark=new Photo(3,1,-6);
        dark.add(i->i==2?0xffffff:(43+i)*0x010101);
        dark.save(dir.resolve("round-dark"));
        expect(dark,new Photo.Report(3,1,1,0,-6));
        png=ImageIO.read(dir.resolve("round-dark.png").toFile());
        if(png.getRGB(0,0)!=0xff0a0a0a || png.getRGB(1,0)!=0xff0a0a0a)
            throw new AssertionError("expected two identical display greys");

        // Saturation is evaluated after spatial or temporal averaging.
        var box=new Photo(1,1,4);
        box.addBox2x(2,2,i->i==0?0xffffff:0);
        box.save(dir.resolve("box"));
        expect(box,new Photo.Report(1,0,0,1,4));
        var stack=new Photo(1,1,2);
        stack.add(i->0xffffff);
        stack.save(dir.resolve("first"));
        expect(stack,new Photo.Report(1,0,1,0,2));
        stack.add(i->0);
        expect(stack,null);
        stack.save(dir.resolve("stack"));
        expect(stack,new Photo.Report(1,0,0,1,2));
        stack.restoreFirst(new int[]{0x808080});
        expect(stack,null);
        stack.save(dir.resolve("restore"));
        expect(stack,new Photo.Report(1,0,0,0,2));
        failures(dir);
    }

    private static void failures(Path dir) throws Exception {
        var photo=new Photo(1,1);
        try {
            photo.save(dir.resolve("empty"));
            throw new AssertionError("empty exposure");
        } catch(IOException expected){ expect(photo,null); }
        photo.add(i->0xff);
        Photo.Report complete=new Photo.Report(1,0,1,0,0);
        for(String ext:new String[]{"png","dng"}){
            photo.save(dir.resolve("ok-"+ext));
            expect(photo,complete);
            Path conflict=dir.resolve("conflict-"+ext);
            Files.createFile(Path.of(conflict+"."+ext));
            try {
                photo.save(conflict);
                throw new AssertionError("overwrote "+ext);
            } catch(FileAlreadyExistsException expected){ expect(photo,null); }
        }
        for(boolean oom:new boolean[]{false,true}){
            Path base=dir.resolve("partial-"+oom);
            try {
                photo.save(base,p->{
                    expect(photo,null);
                    if(oom) throw new OutOfMemoryError("simulated PNG allocation");
                    try { Files.createFile(Path.of(p+".png")); }
                    catch(IOException e){ throw new UncheckedIOException(e); }
                });
                throw new AssertionError("expected PNG failure");
            } catch(Photo.Partial failure){
                if(!(oom?failure.getCause() instanceof OutOfMemoryError:
                        failure.getCause() instanceof FileAlreadyExistsException)) throw failure;
                expect(photo,null);
                if(!Files.isRegularFile(Path.of(base+".dng"))) throw new AssertionError("missing DNG");
            }
        }
        photo.save(dir.resolve("retry"));
        expect(photo,complete);
        try(var files=Files.list(dir)){
            if(files.anyMatch(p->p.toString().endsWith(".part"))) throw new AssertionError("staged file leak");
        }
    }
}
