package pp.camera;

import java.nio.file.Files;
import java.util.Properties;

final class AlbumDetailCheck {
    private static void mixedGallery()throws Exception{
        var game=Files.createTempDirectory("album-mixed");
        var folder=Files.createDirectories(game.resolve("screenshots/PP_Camera"));
        try{
            var files=new AlbumFiles(game);
            var original=folder.resolve("source.png");
            var copy=folder.resolve("Edit_1.png");
            var link=folder.resolve("Edit_1.png.pplink");
            var image=new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB);
            javax.imageio.ImageIO.write(image,"png",original.toFile());
            image.setRGB(0,0,0xffffff);
            javax.imageio.ImageIO.write(image,"png",copy.toFile());
            String hash=SaveJournal.hash(original);
            String values="copy="+SaveJournal.hash(copy)+"\nhash="+hash+"\npngHash="+hash+"\nsource=";
            Files.writeString(link,values+"source.png");
            String group="30d6f812-b2c5-4a8e-9239-db70deb90678";
            for(int i=1;i<=3;i++)Files.copy(original,folder.resolve("20261223_204821_872_S"+group+"_"+i+"_mixed.png"));
            Files.writeString(folder.resolve("missing.properties"),"stem=missing\nframes=1\nhalfStops=0");
            Files.setLastModifiedTime(copy,java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()+60_000));
            var rows=files.scan();
            assert rows.size()==6&&rows.getFirst().name().equals("Edit_1");
            assert rows.stream().filter(e->e.group().equals(group)).map(AlbumFiles.Entry::frame).sorted().toList()
                .equals(java.util.List.of("1","2","3"));
            assert files.load(rows.stream().filter(e->!e.png()).findFirst().orElseThrow()).problem().equals("missing");
            int i=Develop.original(copy,rows);
            assert i>0&&rows.get(i).name().equals("source");
            Files.writeString(link,values+"../source.png");
            assert Develop.original(copy,rows)==-1;
            Files.writeString(link,values+"source.png");
            Files.writeString(copy,"damaged");
            assert Develop.original(copy,rows)==-1;
            assert SaveJournal.hash(original).equals(hash);
        }finally{
            try(var paths=Files.list(folder)){for(var file:paths.toList())Files.delete(file);}
            Files.delete(folder);Files.delete(folder.getParent());Files.delete(game);
        }
    }
    static void run()throws Exception{
        mixedGallery();
        var dir=Files.createTempDirectory("album-detail");
        var sidecar=dir.resolve("shot.properties");
        try{
            var album=new AlbumFiles(dir);
            var entry=new AlbumFiles.Entry(dir.resolve("shot"),false,true,true,false);
            var p=new Properties();
            p.setProperty("stem","shot");p.setProperty("frames","78");p.setProperty("halfStops","2");
            p.setProperty("projection","85mm H23.9° V13.59°");p.setProperty("other","hidden");
            p.setProperty("focus","AF-C Z 4 / R 4 m → 4 m");
            try(var out=Files.newOutputStream(sidecar)){p.store(out,null);}
            assert album.load(entry).details().isEmpty();
            p.setProperty("targetNs","1000000000");
            try(var out=Files.newOutputStream(sidecar)){p.store(out,null);}
            var result=album.load(entry);
            assert result.info().contains("78f")&&result.problem().equals("onlyRaw");
            assert result.details().get("focus").equals(p.getProperty("focus"));
            assert result.details().get("projection").equals(p.getProperty("projection"));
            assert !result.details().containsKey("other");
            p.setProperty("stem","wrong");
            try(var out=Files.newOutputStream(sidecar)){p.store(out,null);}
            assert album.load(entry).details().isEmpty();
        }finally{Files.deleteIfExists(sidecar);Files.delete(dir);}
    }
}
