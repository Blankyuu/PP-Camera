package pp.camera;

import java.nio.file.*;
import java.util.List;

final class SettingsCheck {
    static void run() throws Exception {
        Path dir = Files.createTempDirectory(Path.of("build"), "settings");
        Path file = dir.resolve("pp_camera.properties");
        Settings s = new Settings(file);
        assert s.tab() == Settings.Tab.AUTO && s.mode() == Mode.SINGLE;
        assert !s.grid() && !s.guided() && !s.canUndo();
        lifecycle(dir);
        int titles = 0;
        for (String lang : List.of("zh_cn", "en_us")) {
            var path = Path.of("src/main/resources/assets/pp_camera/lang", lang + ".json");
            var json = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            for (String tab : List.of("auto", "creative", "pro")) for (Mode mode : Mode.values()) {
                String title = json.get("pp_camera." + tab + "." + mode.id).getAsString();
                assert !title.isBlank() && s.results(title).equals(List.of(mode)) : title + " " + s.results(title);
                titles++;
            }
        }
        assert titles == 30;
        assert s.results("试验翻译", k -> k.equals("pp_camera.auto.high") ? "试验翻译" : k).equals(List.of(Mode.HIGH));
        for (Mode mode : Mode.values()) assert s.results(mode.id).equals(List.of(mode));
        for (String invalid : List.of("T04", "T06", "T0490", "T 4", "049", "65", "6", "1", "慢门 6 帧", "！！！"))
            assert s.results(invalid).isEmpty() : invalid + " " + s.results(invalid);
        assert s.results("4").equals(List.of(Mode.STACK4));
        assert s.results("16").equals(List.of(Mode.STACK16));
        assert s.results("T049").equals(List.of(Mode.STACK4, Mode.STACK16));
        System.out.println("Search OK: " + titles + " localized titles, runtime translation, IDs and numeric boundaries");
        assert s.results("水 丝").equals(List.of(Mode.STACK16));
        assert s.results("列车拉丝").getFirst() == Mode.STACK16;
        assert s.results("ＤＯＵＢＬＥ-exposure").equals(List.of(Mode.DOUBLE));
        assert s.results("慢门 ４帧").equals(List.of(Mode.STACK4));
        for(String query:List.of("T117","团体照","定时拍摄","self-timer"))
            assert s.results(query).equals(List.of(Mode.SINGLE)) : query;
        assert s.results("T065").equals(List.of(Mode.DOUBLE));
        assert s.results("HDR").isEmpty();
        s.tab(Settings.Tab.CREATIVE);
        assert s.results("").getFirst() == Mode.DOUBLE && s.mode() == Mode.SINGLE;
        s.select(Mode.STACK16);
        s.toggleGrid();
        s.undo();
        assert !s.grid() && s.canRedo();
        s.redo();
        s.reset();
        assert s.mode() == Mode.SINGLE && !s.grid();
        s.undo();
        s.select(Mode.DOUBLE);
        assert !s.canRedo();
        s.toggleFavorite(Mode.HIGH);
        s.used(Mode.SINGLE);
        s.used(Mode.DOUBLE);
        s.used(Mode.SINGLE);
        s.finishGuide();
        s.save();
        Settings loaded = new Settings(file);
        assert loaded.mode() == Mode.DOUBLE && loaded.grid() && loaded.guided();
        assert loaded.tab() == Settings.Tab.CREATIVE && !loaded.canUndo();
        assert loaded.results("最近").equals(List.of(Mode.SINGLE, Mode.DOUBLE));
        assert loaded.results("favorites").equals(List.of(Mode.HIGH));
        Files.writeString(file, "selected=3");
        Settings legacy = new Settings(file);
        assert legacy.mode() == Mode.STACK16;
        legacy.save();
        assert Files.readString(file).contains("mode=stack16");
        for (String invalid : List.of("version=1\nmode=broken", "version=2", "selected=99")) {
            Files.writeString(file, invalid);
            Settings fallback = new Settings(file);
            assert !fallback.warning().isEmpty() && fallback.mode() == Mode.SINGLE;
            fallback.toggleGrid();
            fallback.save();
            assert Files.readString(file).equals(invalid);
        }
        Settings blocked = new Settings(file.resolve("child"));
        blocked.toggleGrid();
        blocked.save();
        assert !blocked.warning().isEmpty();
    }

    private static Photo sample(){
        Photo p=new Photo(16,16,2,true);
        p.add(i->0xff303030);
        return p;
    }
    private static void lifecycle(Path dir) throws Exception {
        var prefs=new Settings(dir.resolve("session"));
        var safe=prefs.snapshot();
        prefs.tab(Settings.Tab.PRO);
        prefs.exposure(2);
        prefs.toggleScope();
        prefs.offscreen(true);
        prefs.toggleAA();
        var pro=prefs.snapshot();
        prefs.reset();
        assert prefs.snapshot().equals(safe);
        prefs.undo();
        assert prefs.snapshot().equals(pro);
        prefs.redo();
        assert prefs.snapshot().equals(safe);
        prefs.tab(Settings.Tab.PRO);
        assert prefs.snapshot().equals(pro);
        prefs.tab(Settings.Tab.AUTO);
        assert prefs.snapshot().equals(safe);
        prefs.cycleDelay();
        prefs.reset();
        prefs.undo();
        assert prefs.timer.delay()==3;
        prefs.endSession();
        assert !prefs.canUndo() && prefs.snapshot().equals(safe);
        var config=dir.resolve("async.properties");
        var async=new Settings(config);
        var commands=new java.util.ArrayList<Runnable>();
        async.toggleFavorite(Mode.SINGLE);
        async.save(commands::add);
        async.toggleFavorite(Mode.HIGH);
        async.save(commands::add);
        assert !Files.exists(config);
        commands.getFirst().run();
        assert !new Settings(config).favorite(Mode.HIGH);
        commands.getLast().run();
        assert new Settings(config).favorite(Mode.HIGH);
        var task=new SaveService.Task(java.util.UUID.randomUUID(),pro,16,16);
        var other=new SaveService.Task(java.util.UUID.randomUUID(),pro,16,16);
        var gate=new java.util.concurrent.CountDownLatch(1);
        var entered=new java.util.concurrent.CountDownLatch(1);
        var service=new SaveService();
        var first=service.submit(task,sample(),dir,"same",0,base->{
            entered.countDown();
            try { gate.await(5,java.util.concurrent.TimeUnit.SECONDS); }
            catch(InterruptedException e){ throw new RuntimeException(e); }
        });
        assert entered.await(5,java.util.concurrent.TimeUnit.SECONDS);
        var second=service.submit(other,sample(),dir,"same",0,base->{throw new IllegalStateException();});
        try {
            service.submit(other,sample(),dir,"overflow",0,null);
            throw new AssertionError();
        } catch(java.util.concurrent.RejectedExecutionException expected){}
        var closer=Thread.startVirtualThread(service::close);
        gate.countDown();
        closer.join(5000);
        assert !closer.isAlive() && first.isDone() && second.isDone();
        var ok=first.join();
        var partial=second.join();
        assert ok.failure()==null && ok.metadataFailure()==null && partial.failure() instanceof Photo.Partial;
        assert !ok.base().equals(partial.base());
        assert Files.exists(Path.of(ok.base()+".png")) && !Files.exists(Path.of(partial.base()+".png"));
        assert Files.exists(Path.of(partial.base()+".dng"));
        assert Files.readString(Path.of(partial.base()+".properties")).contains("status=dngOnly");
        assert Files.readString(Path.of(ok.base()+".properties")).contains("halfStops=2");
        try {
            service.submit(task,sample(),dir,"closed",0,null);
            throw new AssertionError();
        } catch(java.util.concurrent.RejectedExecutionException expected){}
        try(var another=new SaveService()){
            assert another.submit(task,sample(),dir,"same",0,null).join().failure() instanceof FileAlreadyExistsException;
            var disk=new SaveService.Task(java.util.UUID.randomUUID(),pro,16,16);
            assert another.submit(disk,sample(),dir,"disk",Long.MAX_VALUE,null).join().failure()
                    .getMessage().equals("Insufficient disk space");
        }
        try(var files=Files.list(dir)){ assert files.noneMatch(f->f.toString().endsWith(".part")); }
        System.out.println("Session, shutdown, overflow, collision, disk guard and DNG-only recovery OK");
    }
}
