package pp.camera;

import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import static org.lwjgl.glfw.GLFW.*;

/** One displayed texture, one decoder and at most one queued selection across all screens. */
final class Album extends Screen {
    private static final ThreadPoolExecutor IO=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),Thread.ofPlatform().daemon(true).name("PP album").factory(),
        new ThreadPoolExecutor.DiscardOldestPolicy());
    static {IO.allowCoreThreadTimeOut(true);}
    private final Finder parent;
    private final AlbumFiles files;
    private final ArrayList<AlbumFiles.Entry> entries=new ArrayList<>();
    private Button star,filter;
    private final ArrayList<AlbumFiles.Entry> all=new ArrayList<>();
    private final java.util.Map<AlbumFiles.Entry,ResourceLocation> thumbs=new java.util.HashMap<>();
    private boolean starred;
    private int previous;
    private static final ThreadPoolExecutor MINI=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),Thread.ofPlatform().daemon(true).name("PP thumbnails").factory(),
        new ThreadPoolExecutor.DiscardOldestPolicy());
    static { MINI.allowCoreThreadTimeOut(true); }
    private void clearMini(){
        for(var id:thumbs.values())if(id!=null)minecraft.getTextureManager().release(id);
        thumbs.clear();
    }
    private void visible(){
        var page=List.copyOf(entries.subList(first,Math.min(first+count(),entries.size())));
        thumbs.keySet().removeIf(e->{
            if(page.contains(e))return false;
            var id=thumbs.get(e);
            if(id!=null)minecraft.getTextureManager().release(id);
            return true;
        });
        int ticket=generation;
        var todo=page.stream().filter(e->e.png()&&!thumbs.containsKey(e)).toList();
        MINI.execute(()->{
            for(var e:todo){
                if(ticket!=generation)return;
                var im=files.load(e,true).pixels();
                minecraft.execute(()->{
                    if(ticket!=generation)return;
                    var current=entries.subList(first,Math.min(first+count(),entries.size())).stream()
                        .filter(row->row.base().equals(e.base())).findFirst().orElse(null);
                    if(current==null||thumbs.containsKey(current))return;
                    ResourceLocation id=null;
                    if(im!=null)try{
                        id=CameraTextures.upload("pp_mini",im.getWidth(),im.getHeight(),(x,y)->{
                            int c=im.getRGB(x,y);
                            return (c&0xff00ff00)|((c&255)<<16)|((c>>16)&255);
                        });
                    }catch(RuntimeException|OutOfMemoryError ignored){}
                    thumbs.put(current,id);
                });
            }
        });
    }
    private void develop(){
        if(!saving&&texture==null&&!entries.isEmpty()&&problem.equals("onlyRaw")){
            var entry=entries.get(index);
            var client=minecraft;
            int ticket=generation;
            saving=true;problem="opening";
            try{
                CompletableFuture.supplyAsync(()->{
                    try{return Develop.recoverCopy(entry);}
                    catch(Exception ex){throw new CompletionException(ex);}
                },STAR_IO).whenComplete((copy,error)->client.execute(()->{
                    saving=false;
                    if(client.screen!=this)return;
                    if(error==null)client.setScreen(new Album(parent));
                    else if(ticket==generation)problem="rawFailed";
                }));
            }catch(RejectedExecutionException ex){saving=false;problem="rawFailed";}
            return;
        }
        if(texture!=null&&!saving)minecraft.setScreen(new Darkroom(this,files,entries.get(index),displayedHash));
    }
    private String group="";
    private Button roll,cover;
    private void roll(){
        if(saving||entries.isEmpty())return;
        var e=entries.get(index);
        if(group.isEmpty()&&e.group().isEmpty())return;
        group=group.isEmpty()?e.group():"";
        starred=false;entries.clear();clearMini();
        for(var row:all)if(group.isEmpty()||row.group().equals(group))entries.add(row);
        int start=entries.indexOf(e);
        if(!group.isEmpty()){
            entries.sort(java.util.Comparator.comparing(AlbumFiles.Entry::frame));
            start=0;
            for(int i=0;i<entries.size();i++)if(entries.get(i).frame().equals(files.covers.get(group)))start=i;
        }
        select(start);
    }
    private void cover(){
        if(saving||entries.isEmpty()||group.isEmpty()||texture==null)return;
        var e=entries.get(index);
        saving=true;starError=false;
        try{
            CompletableFuture.runAsync(()->{
                try{files.cover(e);}catch(Exception ex){throw new CompletionException(ex);}
            },STAR_IO).whenComplete((v,error)->minecraft.execute(()->{saving=false;starError=error!=null;}));
        }catch(RejectedExecutionException ex){saving=false;starError=true;}
    }
    private void filter(){
        if(!group.isEmpty())return;
        if(saving||all.isEmpty())return;
        if(!starred)previous=index;
        starred=!starred;
        entries.clear();
        for(var e:all)if(!starred||e.star())entries.add(e);
        first=0;
        if(entries.isEmpty()){release();clearMini();problem="emptyAlbum";}
        else select(starred?0:previous);
    }
    private int index,first,iw,ih;
    private volatile int generation;
    private String displayedHash;
    private boolean showingDetails;
    private int detailOffset;
    private java.util.Map<String,String> data=java.util.Map.of();
    private void toggleDetails(){
        showingDetails=!showingDetails;dragging=false;detailOffset=0;
    }
    private String field(String key){return data.getOrDefault(key,"?");}
    private String ms(String key){
        try{
            long value=Long.parseLong(field(key));
            if(value>=0)return String.format(java.util.Locale.ROOT,"%.2f",value/1e6);
        }catch(NumberFormatException ignored){}
        return "?";
    }
    private void details(GuiGraphics g){
        int left=LEFT+6,span=width-left-6;
        if(span<=0)return;
        g.fill(LEFT,TOP,width,height-30,0xfa10212c);
        var rows=new ArrayList<Component>();
        var entry=entries.get(index);
        if(!entry.group().isEmpty())rows.add(text("albumSeries"));
        if(texture==null)rows.add(text(problem));
        if(data.isEmpty())rows.add(text("albumNoData"));
        else{
            rows.add(Component.literal(field("mode")+" · "+field("frames")+" f · "+field("source")+" · "+field("delaySeconds")+" s"));
            rows.add(Component.literal(field("input")+" → "+field("output")));
            rows.add(Component.literal(field("projection")));
            String focus=field("focus");
            int aperture=focus.indexOf(" f/");
            rows.add(Component.literal(focus.split(" z=",2)[0]+(aperture<0?"":focus.substring(aperture))));
            rows.add(Component.translatable("pp_camera.albumLight",field("metering"),field("opticsState")));
            rows.add(Component.translatable("pp_camera.albumTime",ms("sampleSpanNs")));
            if(data.containsKey("targetNs"))
                rows.add(Component.translatable("pp_camera.albumGap",ms("coveredNs"),ms("targetNs"),ms("maxGapNs")));
            rows.add(text(switch(field("syncDng")){case "false"->"albumProtected";case "true"->"albumSync";default->"albumUnknown";}));
            rows.add(Component.literal(field("version")));
        }
        rows.add(text("albumOriginal"));
        var lines=new ArrayList<net.minecraft.util.FormattedCharSequence>();
        for(var row:rows)lines.addAll(font.split(row,span));
        int count=Math.max(1,(height-TOP-51)/12);
        detailOffset=Math.clamp(detailOffset,0,Math.max(0,lines.size()-count));
        g.drawString(font,font.plainSubstrByWidth(text("albumDetails").getString(),span),left,TOP+4,0xffffcd70);
        for(int i=0;i<count&&i+detailOffset<lines.size();i++)
            g.drawString(font,lines.get(i+detailOffset),left,TOP+18+i*12,-1);
    }
    private volatile AlbumFiles.Loaded ready;
    private ResourceLocation texture;
    private String problem="opening",info="";
    private double zoom,ox,oy;
    private boolean scanned,dragging,saving,starError;
    private static final int LEFT=110, TOP=30;
    private static Component text(String id){return Component.translatable("pp_camera."+id);}
    private boolean linkError;
    private String target;
    void showCopy(java.nio.file.Path file){
        Album next=new Album(parent);
        next.target=file.getFileName().toString();
        Minecraft.getInstance().setScreen(next);
    }
    Album(Finder parent){
        super(text("album"));
        this.parent=parent;
        files=new AlbumFiles(Minecraft.getInstance().gameDirectory.toPath());
    }
    private Button button(int x,int w,String key,Runnable action){
        return addRenderableWidget(Button.builder(text(key),b->action.run()).bounds(x,5,w,19).build());
    }
    @Override protected void init(){
        button(5,48,"backAlbum",this::onClose);
        button(55,50,"folder",()->net.minecraft.Util.getPlatform().openFile(minecraft.gameDirectory.toPath().resolve("screenshots/PP_Camera").toFile()));
        star=button(LEFT,58,"starPhoto",this::toggle);
        button(170,42,"fitPhoto",this::fit);
        button(214,38,"actual",()->scale(1,(LEFT+width)*.5,(TOP+height-30)*.5));
        button(width-63,28,"prevPhoto",()->select(index-1));
        button(width-33,28,"nextPhoto",()->select(index+1));
        filter=button(254,28,"filterStars",this::filter);
        filter.visible=width>=347;
        button(284,46,"darkroom",this::develop).visible=width>=395;
        roll=button(332,44,"roll",this::roll);
        cover=button(378,48,"cover",this::cover);
        if(scanned&&texture==null&&!entries.isEmpty()&&!problem.equals("opening")){select(index);return;}
        if(texture!=null)fit();
        if(!entries.isEmpty()){first=index/count()*count();visible();}
        if(scanned)return;
        scanned=true;
        var client=minecraft;
        // A reopened album must observe all favorite writes already requested.
        try{
            STAR_IO.execute(()->{
                try{
                    var rows=files.scan();
                    client.execute(()->{
                        if(client.screen!=this)return;
                        all.addAll(rows);entries.addAll(rows);
                        if(rows.isEmpty())problem="emptyAlbum";else {
                            int pos=0;
                            if(target!=null)for(int i=0;i<rows.size();i++)if(target.equals(rows.get(i).name()+".png"))pos=i;
                            select(pos);
                        }
                    });
                }catch(Exception e){client.execute(()->problem="badPhoto");}
            });
        }catch(RejectedExecutionException e){problem="badPhoto";}
    }
    private int count(){return Math.clamp((height-TOP-30)/22,1,24);}
    private void select(int next){
        if(entries.isEmpty())return;
        index=Math.clamp(next,0,entries.size()-1);
        first=index/count()*count();
        release();
        linkError=false;info="";problem="opening";dragging=false;
        visible();
        int ticket=generation;
        var entry=entries.get(index);
        IO.execute(()->{
            var result=files.load(entry);
            synchronized(this){if(ticket==generation)ready=result;}
        });
    }
    private synchronized void release(){
        generation++;ready=null;data=java.util.Map.of();detailOffset=0;
        if(texture!=null)minecraft.getTextureManager().release(texture);
        texture=null;
    }
    private void toggle(){
        if(saving||entries.isEmpty())return;
        var e=entries.get(index);int target=index;
        saving=true;starError=false;
        var client=minecraft;
        try{
            CompletableFuture.runAsync(()->{
                try{files.favorite(e,!e.star());}
                catch(Exception ex){throw new CompletionException(ex);}
            },STAR_IO).whenComplete((v,error)->client.execute(()->{
                saving=false;starError=error!=null;
                if(!starError&&client.screen==this){
                    var updated=e.favorite(!e.star());
                    all.set(all.indexOf(e),updated);
                    if(starred){
                        entries.remove(target);
                        if(entries.isEmpty()){release();clearMini();problem="emptyAlbum";}
                        else select(index>target?index-1:index);
                    }else{
                        entries.set(target,updated);
                        if(thumbs.containsKey(e))thumbs.put(updated,thumbs.remove(e));
                    }
                }
            }));
        }catch(RejectedExecutionException ex){saving=false;starError=true;}
    }
    private static final ThreadPoolExecutor STAR_IO=new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(8),Thread.ofPlatform().daemon(true).name("PP favorite").factory());
    @Override public void tick(){
        var r=ready;if(r==null)return;
        ready=null;displayedHash=r.hash();info=r.info();data=r.details();problem=r.problem();
        if(r.pixels()==null)return;
        iw=r.pixels().getWidth();ih=r.pixels().getHeight();
        try{
            texture=CameraTextures.upload("pp_album",iw,ih,(x,y)->{
                int c=r.pixels().getRGB(x,y);
                return (c&0xff00ff00)|((c&255)<<16)|((c>>16)&255);
            });
            fit();
        }catch(RuntimeException|OutOfMemoryError failure){problem="badPhoto";}
    }
    private double unit(){return minecraft.getWindow().getGuiScale();}
    private double fitZoom(){return Math.min((width-LEFT)*unit()/iw,(height-TOP-30)*unit()/ih);}
    private void fit(){
        if(texture==null)return;
        zoom=fitZoom();ox=(width+LEFT)*.5-iw*zoom/unit()/2;oy=height*.5-ih*zoom/unit()/2;
    }
    private void scale(double next,double x,double y){
        if(texture==null)return;
        next=Math.clamp(next,Math.min(1,fitZoom()),Math.max(8,fitZoom()));
        ox=x+(ox-x)*next/zoom;oy=y+(oy-y)*next/zoom;zoom=next;
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float dt){}
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        g.fill(0,0,width,height,0xff101e28);
        g.fill(LEFT,TOP,width,height-30,0xff060b0e);
        filter.setMessage(Component.literal(starred?"★✓":"★"));
        roll.visible=width>=442&&!entries.isEmpty()&&!entries.get(index).group().isEmpty();
        cover.visible=width>=492&&!group.isEmpty();
        roll.active=!saving;cover.active=!saving&&texture!=null;
        roll.setMessage(text(group.isEmpty()?"roll":"allShots"));
        filter.active=group.isEmpty()&&!saving&&!all.isEmpty();
        star.active=!entries.isEmpty()&&!saving;
        for(int i=first;i<Math.min(entries.size(),first+count());i++){
            int y=TOP+(i-first)*22;var e=entries.get(i);
            if(i==index)g.fill(3,y,LEFT-4,y+21,0xff216453);
            var mini=thumbs.get(e);
            if(mini!=null)g.blit(mini,5,y+2,30,17,0f,0f,1,1,1,1);
            String n=e.name();
            if(n.matches("[0-9]{8}_[0-9]{6}_.*"))n=n.substring(4,6)+"/"+n.substring(6,8)+" "+n.substring(9,11)+":"+n.substring(11,13)+":"+n.substring(13,15)+(n.matches("[0-9]{8}_[0-9]{6}_[0-9]{3}_.*")?"."+n.substring(16,19):"");
            if(!e.group().isEmpty())n=(e.frame().equals(files.covers.get(e.group()))?"◆":"S")+e.group().substring(0,4)+" #"+e.frame();
            g.drawString(font,font.plainSubstrByWidth((e.star()?"★ ":"")+n,69),37,y+7,e.star()?0xffffcd70:-1);
        }
        if(!entries.isEmpty()){
            var e=entries.get(index);
            star.setMessage(text(e.star()?"unstarPhoto":"starPhoto"));
            String s=(index+1)+"/"+entries.size()+"  "+(e.png()?"PNG ":"")+(e.dng()?"DNG ":"−DNG ")+(e.meta()?"META":"−META")+info;
            if(texture!=null)s+="  "+iw+"×"+ih+"  "+Math.round(zoom*100)+"%";
            g.drawString(font,font.plainSubstrByWidth(s,width-10),5,height-26,0xff77e7ce);
        }
        if(texture!=null){
            double u=unit();
            g.enableScissor(LEFT,TOP,width,height-30);g.pose().pushPose();
            try{
                g.pose().scale((float)(1/u),(float)(1/u),1);
                g.blit(texture,(int)Math.round(ox*u),(int)Math.round(oy*u),(int)Math.round(iw*zoom),(int)Math.round(ih*zoom),0f,0f,iw,ih,iw,ih);
            }finally{g.pose().popPose();g.disableScissor();}
        }else g.drawCenteredString(font,text(problem),(width+LEFT)/2,height/2,-1);
        if(showingDetails&&!entries.isEmpty())details(g);
        g.drawString(font,font.plainSubstrByWidth(text(linkError?"linkError":starError?"starFailed":!entries.isEmpty()&&!entries.get(index).group().isEmpty()?"albumRollHelp":"albumHelp").getString(),width-10),5,height-13,0xffffcd70);
        super.render(g,mx,my,dt);
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(b==0&&y>=height-30&&!entries.isEmpty()){toggleDetails();return true;}
        if(y>=TOP&&y<height-30){
            if(x<LEFT){int i=first+(int)(y-TOP)/22;if(i<entries.size()&&i<first+count())select(i);}
            else if(showingDetails)toggleDetails();
            else if(b==1)scale(1,x,y);
            else dragging=b==0&&texture!=null;
            return true;
        }
        return super.mouseClicked(x,y,b);
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(!dragging||b!=0)return false;
        ox=Math.clamp(ox+dx,LEFT+8-iw*zoom/unit(),width-8);
        oy=Math.clamp(oy+dy,TOP+8-ih*zoom/unit(),height-38);
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int b){dragging=false;return super.mouseReleased(x,y,b);}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(x<LEFT)select(index-(int)Math.signum(dy));
        else if(showingDetails)detailOffset-=(int)Math.signum(dy);
        else if(y>=TOP&&y<height-30)scale(zoom*Math.pow(1.25,dy),x,y);
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        // The default C belongs to Save Toolbar in creative. Provide explicit
        // album chords without disabling any of the player's mappings.
        if(mods==GLFW_MOD_CONTROL){
            if(key==GLFW_KEY_C){cover();return true;}
            if(key==GLFW_KEY_I){toggleDetails();return true;}
            if(key==GLFW_KEY_J){develop();return true;}
            if(key==GLFW_KEY_R){roll();return true;}
            if(key==GLFW_KEY_N){filter();return true;}
        }
        if(mods!=0)return super.keyPressed(key,scan,mods);
        if(showingDetails&&key==GLFW_KEY_ESCAPE){toggleDetails();return true;}
        if(showingDetails&&(key==GLFW_KEY_PAGE_UP||key==GLFW_KEY_PAGE_DOWN)){
            detailOffset+=key==GLFW_KEY_PAGE_UP?-5:5;return true;
        }
        if(key==GLFW_KEY_I||key==GLFW_KEY_R||key==GLFW_KEY_C||key==GLFW_KEY_BACKSPACE||key==GLFW_KEY_J||key==GLFW_KEY_N||key==GLFW_KEY_COMMA||key==GLFW_KEY_PERIOD){
            for(var map:minecraft.options.keyMappings)
                if(!map.isUnbound()&&map.matches(key,scan))return super.keyPressed(key,scan,mods);
        }
        if(key==GLFW_KEY_I){toggleDetails();return true;}
        if(key==GLFW_KEY_R){roll();return true;}
        if(key==GLFW_KEY_C){cover();return true;}
        if(key==GLFW_KEY_J){develop();return true;}
        if(key==GLFW_KEY_N){filter();return true;}
        if(key==GLFW_KEY_BACKSPACE&&!entries.isEmpty()){
            if(saving)return true;
            int ticket=generation;
            var copy=java.nio.file.Path.of(entries.get(index).base()+".png");
            var rows=List.copyOf(all);
            saving=true;
            try{
                CompletableFuture.supplyAsync(()->{
                    try{return Develop.original(copy,rows);}
                    catch(Exception bad){return -1;}
                },STAR_IO).whenComplete((i,error)->minecraft.execute(()->{
                    saving=false;
                    if(minecraft.screen!=this||generation!=ticket)return;
                    if(error!=null||i<0){linkError=true;return;}
                    group="";starred=false;entries.clear();entries.addAll(all);select(i);
                }));
            }catch(RejectedExecutionException busy){saving=false;linkError=true;}
            return true;
        }
        if(key==GLFW_KEY_HOME||key==GLFW_KEY_END){select(key==GLFW_KEY_HOME?0:entries.size()-1);return true;}
        if(key==GLFW_KEY_COMMA||key==GLFW_KEY_PERIOD){select(index+(key==GLFW_KEY_COMMA?-count():count()));return true;}
        if(key==GLFW_KEY_LEFT||key==GLFW_KEY_RIGHT){select(index+(key==GLFW_KEY_LEFT?-1:1));return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void removed(){release();clearMini();super.removed();}
    @Override public void onClose(){minecraft.setScreen(parent);}
}

