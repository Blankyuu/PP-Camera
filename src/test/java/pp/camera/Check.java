package pp.camera;

import java.nio.file.*;
import javax.imageio.ImageIO;

public class Check {
    private static void negativeChecks()throws Exception{
        Path game=Files.createTempDirectory(Path.of("build"),"negative");
        Path folder=game.resolve("screenshots/PP_Camera");
        var choice=new Settings.Choice(Mode.SINGLE,Settings.Tab.PRO,false);
        var p=new Exposure.Plan(Mode.SINGLE,3840,2160,null,0);
        var window=new CaptureWindow();
        window.accept(java.util.UUID.randomUUID(),p);
        assert window.limit(p,choice,4L<<30,3L<<30,1L<<30).isEmpty();
        assert window.limit(p,choice,1L<<30,180L<<20,1L<<30).equals("queueFull");
        assert window.limit(p,choice,4L<<30,3L<<30,32).equals("disk");
        window.accept(java.util.UUID.randomUUID(),p);
        assert window.limit(p,choice,4L<<30,3L<<30,1L<<30).equals("queueFull");
        try(var writer=new SaveService()){
            for(int n=0;n<3;n++){
                var task=new SaveService.Task(java.util.UUID.randomUUID(),choice,32,16);
                var photo=new Photo(32,16,0,false);
                photo.add(i->0xff000000|(i*3125));
                photo.professional=true;
                float[] z=new float[512];
                for(int i=0;i<z.length;i++)z[i]=i<256?2:8;
                z[0]=Float.POSITIVE_INFINITY;
                if(n!=1)photo.depthFrame=new DepthFrame(12,99,"projection",z,0,0,0);
                int current=n;
                var receipt=writer.submit(task,photo,folder,"20261223_010101_001",0,b->{
                    if(current==2)try{Files.writeString(Path.of(b+".exr"),"keep");}catch(Exception e){throw new AssertionError(e);}
                }).get();
                assert receipt.failure()==null&&receipt.metadataFailure()==null;
                Path base=receipt.base();
                Path exr=Path.of(base+".exr"),png=Path.of(base+".png"),dng=Path.of(base+".dng"),meta=Path.of(base+".properties");
                var props=Develop.read(meta);
                String ph=SaveJournal.hash(png),dh=SaveJournal.hash(dng);
                if(n!=0){
                    assert !photo.layerSaved&&"failed".equals(props.getProperty("zStatus"));
                    if(n==2)assert Files.readString(exr).equals("keep");
                    continue;
                }
                assert photo.layerSaved;
                var layer=Negative.open(base,32,16,ph);
                assert layer.z()[0]==8&&layer.z()[480]==Float.POSITIVE_INFINITY&&layer.z()[511]==2;
                var develop=new Develop(new AlbumFiles(game),new AlbumFiles.Entry(base,true,true,true,false));
                var f=Refocus.CLEAR.at(8);
                f.store(base,layer,1,Develop.ZERO);
                assert f.load(base,layer,1).focus().equals(f);
                var a=develop.export(Develop.ZERO,layer,f);
                var b=develop.export(Develop.ZERO,layer,f);
                assert Files.mismatch(a,b)==-1;
                try{Negative.open(base,32,16,"x");throw new AssertionError();}catch(java.io.IOException expected){}
                try{Negative.open(base,16,32,ph);throw new AssertionError();}catch(java.io.IOException expected){}
                var bytes=Files.readAllBytes(exr);
                for(String k:new String[]{"id","zFrame","zStatus","zProjection"}){
                    var bad=(java.util.Properties)props.clone();
                    bad.setProperty(k,java.util.UUID.randomUUID().toString());
                    try(var out=Files.newOutputStream(meta)){bad.store(out,null);}
                    try{Negative.open(base,32,16,ph);throw new AssertionError();}catch(java.io.IOException expected){}
                }
                Files.delete(meta);
                SaveJournal.recover(folder);
                assert Negative.open(base,32,16,ph).hash().equals(layer.hash());
                Files.write(exr,java.util.Arrays.copyOf(bytes,500));
                try{Negative.open(base,32,16,ph);throw new AssertionError();}catch(java.io.IOException expected){}
                Files.delete(exr);
                try{Negative.open(base,32,16,ph);throw new AssertionError();}catch(java.io.IOException expected){}
                assert ph.equals(SaveJournal.hash(png))&&dh.equals(SaveJournal.hash(dng));
            }
        }
        System.out.println("Q3 negative, identity, recovery, lock collision, missing/truncated Z and UHD budget passed");
    }

    public static void main(String[] args) throws Exception {
        var history=new EditHistory<Integer>();
        for(int i=0;i<=40;i++)history.commit(i,0);
        for(int i=39;i>=8;i--)history.commit(i,-1);
        assert history.adjacent(-1)==null;
        history.commit(9,1);
        history.commit(9,0);
        assert history.adjacent(1)==10;
        history.commit(44,0);
        assert history.adjacent(1)==null&&history.adjacent(-1)==9;
        history.clear();
        assert history.adjacent(-1)==null&&history.adjacent(1)==null;
        var folder=Files.createTempDirectory("single-equivalence");
        int[] pixels=new java.util.Random(8).ints(991).toArray();
        for(int ev:new int[]{-4,0,3})for(boolean sync:new boolean[]{false,true}){
            Photo a=new Photo(991,1,ev,sync),b=new Photo(991,1,ev,sync,true);
            a.add(i->pixels[i]);
            b.takeSingle(pixels);
            String stem=ev+"-"+sync;
            a.save(folder.resolve(stem+"a"));
            b.save(folder.resolve(stem+"b"));
            for(String ext:new String[]{".dng",".png"}){
                Path x=folder.resolve(stem+"a"+ext),y=folder.resolve(stem+"b"+ext);
                assert Files.mismatch(x,y)==-1;
                Files.delete(x); Files.delete(y);
            }
            assert a.report().equals(b.report());
        }
        Files.delete(folder);
        Photo timed=new Photo(1,1);
        timed.targetNs=100;
        timed.integrate(0,i->0);
        timed.integrate(30,i->255);
        if(!timed.integrate(110,i->0)||timed.coveredNs!=100||timed.maxGapNs!=80||
            Math.abs((timed.abgr(0)&255)-195)>1)throw new AssertionError("integral "+(timed.abgr(0)&255));
        System.out.println("Time integral 0/30/110 clipped at 100 passed");
        var shortShot=new Photo(1,1);
        shortShot.targetNs=66_666_667;
        shortShot.integrate(0,i->0);
        try{shortShot.integrate(66_666_668,i->0);throw new AssertionError();}
        catch(IllegalStateException expected){assert shortShot.frames==1&&shortShot.coveredNs==0;}
        assert !new Exposure.Plan(Mode.SINGLE,4001,4000,null,0).fits(16384,Long.MAX_VALUE);
        assert new Exposure.Plan(Mode.SINGLE,4000,4000,null,0).fits(16384,Long.MAX_VALUE);
        negativeChecks();
        AlbumDetailCheck.run();
        ZoomCheck.run();
        FocusWindowCheck.run();
        var ae=new AutoExposure();
        var grid=new Meter();
        var raw=java.nio.ByteBuffer.allocate(40*40*4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<1600;i++)raw.putInt(0xff333333);
        grid.cache(40,40,raw.flip(),0,100);
        ae.cycle();
        ae.update(grid,100,.5,.5,false);
        assert ae.stops(0,100)==0;
        ae.update(grid,200,.5,.5,false);
        assert ae.stops(0,200)==1;
        ae.lock(200);
        assert ae.stops(1,999999999L)==2;
        ae.lock(999999999L);
        assert ae.stops(0,999999999L)==0;
        ae.cycle();ae.cycle();ae.cycle();
        ae.update(grid,300,.5,.5,false);
        assert !ae.usable(300);
        ae.update(grid,300,.5,.5,true);
        assert ae.usable(300);
        ae.subjectChanged();
        ae.lock(300);
        assert !ae.locked&&!ae.usable(300);
        ae.update(grid,301,.5,.5,true);
        ae.lock(301);
        ae.subjectChanged();
        assert ae.usable(302)&&ae.locked;
        CenterCropCheck.run();
        LocalMeterCheck.run();
        System.out.println("LocalMeterCheck passed");
        BoxCheck.run();
        MeterGridCheck.run();
        MeterCacheCheck.run();
        ExposureMarksCheck.run();
        SelfTimerCheck.run();
        PhotoExposureCheck.run();
        PhotoReportCheck.run();
        SettingsCheck.run(); TileCheck.run();
        var meter=new Meter();
        meter.measure(3,1,(x,y)->new int[]{0,0xffffff,0xff}[x],0);
        assert meter.total==3 && meter.dark==1 && meter.bright==2 && meter.bins[63]==1;
        assert meter.sourceWhite==2 && meter.clipped==0;
        meter.measureSampled(4,1,(x,y)->new int[]{0,0xffffff,0xe0,0xe0ff}[x],1);
        assert meter.total==4 && meter.sourceWhite==2 && meter.clipped==2 && meter.bright==3 && meter.dark==1;
        meter.measureSampled(1,1,(x,y)->0xffffff,-6);
        assert meter.sourceWhite==1 && meter.clipped==0 && meter.bright==0;
        var boosted=new Photo(1,1,2);
        boosted.add(i->0x8080ff);
        assert boosted.abgr(0)==0xffb0b0ff;
        var state=new Exposure();
        Object level=new Object();
        var plan=new Exposure.Plan(Mode.DOUBLE,1280,720,level,0);
        assert plan.valid(level,1280,720,119_999_999_999L);
        assert !plan.valid(level,1280,720,120_000_000_000L);
        assert !plan.valid(new Object(),1280,720,1);
        assert !plan.valid(level,1279,720,1);
        assert !plan.fits(1024,Long.MAX_VALUE);
        assert !plan.fits(4096,1024);
        assert !new Exposure.Plan(Mode.HIGH,3840,2160,level,0).fits(16384,Long.MAX_VALUE);
        state.start(plan);
        state.sampled();
        assert state.phase()==Exposure.Phase.WAITING;
        state.cancel();
        assert !state.busy() && state.plan()==null;
        state.start(plan);
        state.sampled(0);
        long sec=1_000_000_000L;
        assert state.seconds(119*sec)==1;
        state.resume(false,119*sec);
        state.sampled(119*sec);
        assert state.valid(level,1280,720,238*sec);
        assert !state.valid(level,1280,720,239*sec);
        state.discardSecond(238*sec);
        state.resume(true,239*sec);
        state.sampled(240*sec);
        assert state.frames()==1 && state.seconds(240*sec)==120;
        assert !state.valid(level,1280,720,360*sec);
        state.cancel();
        for(Mode mode:Mode.values()){
            var token=new Exposure.Plan(mode,1280,720,level,1);
            state.start(token);
            try { state.start(plan); throw new AssertionError(); } catch(IllegalStateException expected){}
            for(int i=0;i<mode.frames;i++){
                state.resume();
                state.sampled();
                assert state.frames()==i+1;
            }
            if(mode==Mode.DOUBLE){
                assert state.phase()==Exposure.Phase.REVIEW && state.active();
                state.discardSecond();
                assert state.frames()==1;
                state.resume();
                state.sampled();
                state.confirm();
            }
            assert state.phase()==Exposure.Phase.WRITING;
            assert !state.finish(plan,true);
            state.cancel();
            assert state.busy();
            assert state.finish(token,mode!=Mode.HIGH);
            assert !state.busy() && !state.finish(token,true);
        }
        var p=new Photo(256,128);
        p.add(i-> i%256==0 ? 255 : 0);
        p.add(i-> i%256==0 ? 255 : 0xffffff);
        Path path=Files.createTempDirectory(Path.of("build"),"check").resolve("photo");
        p.save(path);
        var data=Files.readAllBytes(Path.of(path+".dng"));
        assert data.length==512+256*128*6;
        assert data[512]==-1 && data[513]==-1 && data[514]==0 && data[519]==-128;
        var preview=ImageIO.read(Path.of(path+".png").toFile());
        assert (preview.getRGB(1,0)&0xffffff)==0xbcbcbc;
        assert (preview.getRGB(0,0)&0xffffff)==0xff0000;
        try { p.save(path); throw new AssertionError(); } catch(FileAlreadyExistsException expected){}
        assert p.abgr(1)==0xffbcbcbc;
        p.restoreFirst(new int[256*128]);
        assert p.frames==1 && p.abgr(1)==0xff000000;
        Path conflict=path.resolveSibling("existing");
        Files.writeString(Path.of(conflict+".dng"),"original");
        try { p.save(conflict); throw new AssertionError(); } catch(FileAlreadyExistsException expected){}
        assert Files.readString(Path.of(conflict+".dng")).equals("original");
        try(var files=Files.list(path.getParent())){
            assert files.noneMatch(f->f.toString().endsWith(".part"));
        }
        System.out.println(path);
    }
}

