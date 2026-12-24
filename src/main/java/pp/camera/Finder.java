package pp.camera;

import java.util.List;
import java.util.HashSet;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static org.lwjgl.glfw.GLFW.*;

final class Finder extends Screen {
    private static final int PANEL=0xe00c171f, GOLD=0xffffcc77, MINT=0xff77e7ce;
    private final Camera camera;
    private final Settings settings;
    private final HashSet<Integer> pressed=new HashSet<>();
    private final HashSet<Integer> detailKeys=new HashSet<>();
    private final Tile[] rows=new Tile[5], stars=new Tile[5], tabs=new Tile[3];
    private Tile path,aa,undo,redo,reset,grid,folder,shoot,cancel,skip,fold,retake,action,clean;
    private Tile minus, zero, plus, scope, delay, inspect;
    private boolean inspecting;
    private boolean beforeKey,beforeMouse;
    private final ExposurePreview exposurePreview=new ExposurePreview();
    private boolean aiming;
    private record Scene(Settings.Choice settings,int mm,double aperture,long duration,Focus focus){}
    private Scene previous;
    private boolean advice;
    final AutoExposure ae=new AutoExposure();
    boolean automatic(){
        var c=settings.current();
        return folded&&ae.enabled()&&c.mode()==Mode.SINGLE&&!c.nativeOffscreen()&&!c.syncDng()&&camera.lens.duration==0;
    }
    private long meteredSelection;
    void validateSubject(){
        if(!subjectReady()||camera.lens.focus.selection!=meteredSelection)ae.subjectChanged();
    }
    String meteringState(){
        validateSubject();
        if(!automatic())return "manual";
        if(!ae.usable(System.nanoTime()))return "fallback";
        return ae.pattern.name()+(ae.locked?" locked":"");
    }
    private boolean subjectReady(){
        var f=camera.lens.focus;
        return !f.lost&&!f.pending&&f.ray>0;
    }
    void meterUpdated(){
        var f=camera.lens.focus;
        meteredSelection=f.selection;
        ae.update(camera.meter,System.nanoTime(),f.x,f.y,subjectReady());
    }
    Settings.Choice freeze(){
        validateSubject();
        var c=settings.snapshot();
        if(!automatic())return c;
        return new Settings.Choice(c.mode(),c.tab(),c.grid(),ae.stops(c.halfStops(),System.nanoTime()),
                c.syncDng(),c.nativeOffscreen(),c.highAA(),c.delay());
    }
    private String hint;
    private long hintUntil;
    boolean adviceRequested(){return (automatic()&&!ae.locked||advice&&folded&&!clear)&&!inspecting;}

    void invalidateScene(){previous=null;aiming=false;}
    private void scene(int i){
        if(camera.locked()||i!=0&&camera.rig.fixed())return;
        var l=camera.lens;
        if(i<0&&previous!=null){
            settings.restoreChoice(previous.settings);
            l.select(previous.mm,true);l.duration=previous.duration;l.aperture=previous.aperture;
            l.focus.restore(previous.focus);previous=null;
        }else{
            previous=new Scene(settings.snapshot(),l.mm,l.aperture,l.duration,l.focus.copy());
            if(camera.rig.fixed())camera.toggleRig();
            settings.reset();l.reset();
            if(i==5)l.mm=24;
            if(i==6){l.mm=70;l.focus.toggleTracking();}
            if(i==7){l.mm=50;settings.select(Mode.STACK4);}
            if(i==8){l.mm=35;settings.select(Mode.STACK16);}
            if(i==9){l.mm=28;camera.timer.select(10);}
            if(i==1)l.mm=35;
            if(i==2){l.mm=35;l.duration=1000000000L;}
            if(i==3){l.mm=85;l.aperture=2;l.focus.aim(.5,.5);}
        }
        ae.reset();advice=i>=0;hint=null;camera.forgetMeter();
        aiming=false;search.setValue("");camera.changed();refresh();
    }
    private final Tile[] scenes=new Tile[5];
    private boolean advanced;
    private Tile more,quickDelay,darker,lighter;
    private final Tile[] purposes=new Tile[5];
    private Tile track,interval,slow,aperture,af,lockAF,infinite,offAF;
    private Tile compare,mark,lens,fix,remember,guide;
    private int marks;
    private boolean comparing;
    private boolean localHeld,localReady,localButton;
    private int localX,localY,localStops;
    private long localGeneration;
    private LocalMeter local;
    private double wheel;
    private boolean folded, clear, holdingFinder, details;
    boolean cleanView(){ return clear; }
    boolean busy(){return camera.locked();}
    boolean metering(){ return !folded && !inspecting && !clear && settings.guided() && settings.tab()==Settings.Tab.PRO; }
    private EditBox search;
    private List<Mode> matches=List.of();
    private boolean conflict, wasLocked, wasReviewing;

    Finder(Camera camera){ this(camera,false); }
    Finder(Camera camera,boolean holdingFinder){
        super(Component.translatable("key.pp_camera.finder"));
        this.camera=camera;
        this.holdingFinder=holdingFinder;
        settings=camera.settings;
        folded=settings.tab()==Settings.Tab.AUTO;
    }

    private static Component t(String key,Object... args){
        return Component.translatable("pp_camera."+key,args);
    }

    private final class Tile extends Button {
        boolean marked;
        Tile(int x,int y,int w,Component title,Runnable run){
            super(x,y,w,18,title,b->run.run(),DEFAULT_NARRATION);
        }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float dt){
            int x=getX(), y=getY();
            boolean hover=active && isHoveredOrFocused();
            g.fill(x,y,x+width,y+height,marked?0xff205950:hover?0xff385063:0xd721313e);
            if(marked) g.fill(x,y,x+2,y+height,MINT);
            if(hover) g.renderOutline(x,y,width,height,GOLD);
            line(g,getMessage(),x+2,y+(height-8)/2,width-4,!active?0xff8395a2:hover?GOLD:marked?MINT:0xfff5f8fa);
        }
    }
    private Tile tile(int x,int y,int w,String key,Runnable run){
        return addRenderableWidget(new Tile(x,y,w,t(key),run));
    }
    private void edit(Runnable run){
        if(!camera.locked()){
            int old=settings.current().halfStops();
            run.run();
            if(old!=settings.current().halfStops()) camera.forgetMeter();
            camera.changed();
            refresh();
        }
    }
    private void refresh(){
        matches=settings.results(search.getValue(),key->Component.translatable(key).getString());
        for(int i=0;i<5;i++){
            rows[i].visible=stars[i].visible=!comparing && !folded && !clear && !camera.locked() && i<matches.size();
            if(i<matches.size()){
                Mode m=matches.get(i);
                rows[i].setMessage(t(m==Mode.HIGH && camera.settings.current().highAA()?"aaMode":
                    settings.tab().name().toLowerCase(java.util.Locale.ROOT)+"."+m.id));
                stars[i].setMessage(t(settings.favorite(m)?"remove":"add"));
            }
        }
    }
    @Override protected void init(){
        beforeKey=beforeMouse=false;
        // A resize is not a key release. Suppress repeats until the physical key is up.
        resetLocal();
        camera.forgetMeter();
        wheel=0;
        conflict=camera.conflict();
        String query=search==null?"":search.getValue();
        for(var tab:Settings.Tab.values())
            tabs[tab.ordinal()]=tile(6+tab.ordinal()*52,5,50,tab.name(),()->edit(()->{ ae.reset(); folded=tab==Settings.Tab.AUTO; settings.finishGuide(); settings.tab(tab); search.setValue(""); setFocused(null); }));
        fold=tile(162,5,42,"fold",()->{
            comparing=false;
            ae.reset();folded=!folded;
            if(!folded){ settings.finishGuide(); camera.changed(); }else advanced=settings.tab()!=Settings.Tab.AUTO;
            setFocused(null);
            sync();
        });
        clean=tile(width-148,5,46,"clean",this::toggleClean);
        grid=tile(width-100,width<454?30:5,48,"grid",()->edit(settings::toggleGrid));
        tile(width-50,5,44,"close",this::onClose);
        var f=camera.lens.focus;
        more=tile(width-50,30,44,"more",()->{advanced=!advanced;sync();});
        quickDelay=tile(65,30,80,"delayOff",()->{if(camera.canDelay())settings.cycleDelay();});
        darker=tile(147,30,31,"minus",()->adjust(-1));
        lighter=tile(180,30,31,"plus",()->adjust(1));
        for(int i=0;i<5;i++){
            int id=i+5;
            purposes[i]=tile(6+i*61,107,59,"scene"+id,()->scene(id));
        }
        track=tile(222,65,52,"track",()->{
            f.toggleTracking();aiming=f.tracking;
        });
        interval=tile(140,65,80,"interval",camera::interval);
        for(int i=0;i<5;i++){
            int j=i;
            scenes[i]=tile(6+i*61,87,59,"scene"+i,()->scene(j==4?-1:j));
        }
        slow=tile(73,65,65,"slow",camera.lens::cycleTime);
        aperture=tile(6,65,65,"blur",()->{
            var l=camera.lens;
            l.duration=0;
            l.aperture=l.aperture==0?4:l.aperture==4?2:l.aperture==2?1:0;
        });
        af=tile(6,30,57,"focus",()->{aiming=true;f.clear();f.aim(.5,.5);});
        lockAF=tile(65,30,48,"afLock",()->{f.toggleLock();aiming=false;});
        infinite=tile(115,30,40,"infinity",()->{f.clear();f.z=Double.POSITIVE_INFINITY;aiming=false;});
        offAF=tile(157,30,54,"clear",()->{f.clear();aiming=false;});
        fix=tile(width/2-90,height-65,58,"fix",camera::toggleRig);
        remember=tile(width/2-30,height-65,58,"remember",camera.rig::request);
        guide=tile(width/2+30,height-65,58,"guideView",()->camera.rig.guide(minecraft));
        lens=tile(width<454?width-100:206,5,width<454?48:Math.min(width-356,168),"lens",()->{
            if(camera.locked()||camera.rig.fixed())return;
            if(hasShiftDown())toggleZoom();else camera.lens.cycle();
        });
        search=addRenderableWidget(new EditBox(font,9,35,113,16,t("query")));
        search.setHint(t("query"));
        search.setValue(query);
        lens.setTooltip(net.minecraft.client.gui.components.Tooltip.create(t("lens")));
        tile(125,34,18,"clear",()->search.setValue(""));
        tile(8,55,42,"all",()->search.setValue(""));
        tile(52,55,44,"favorites",()->search.setValue(t("filter_fav").getString()));
        tile(98,55,45,"recent",()->search.setValue(t("recent").getString()));
        for(int i=0;i<5;i++){
            int n=i;
            rows[i]=tile(8,76+i*20,101,"ready",()->edit(()->settings.select(matches.get(n))));
            stars[i]=tile(111,76+i*20,32,"add",()->edit(()->settings.toggleFavorite(matches.get(n))));
        }
        undo=tile(8,177,43,"undo",()->edit(settings::undo));
        redo=tile(53,177,43,"redo",()->edit(settings::redo));
        reset=tile(98,177,45,"reset",()->scene(0));
        skip=tile(width-59,110,51,"skip",()->edit(settings::finishGuide));
        folder=tile(6,height-23,66,"folder",()->{ if(camera.waiting()) camera.fade(); else minecraft.setScreen(new Album(this)); });
        inspect=tile(74,height-23,Math.clamp(width/2-117,1,65),"inspect",()->{
            if(camera.inspect()){
                setFocused(null);
                beforeKey=beforeMouse=false;
                inspecting=true;
            }
        });
        shoot=tile(width/2-41,height-23,82,"shoot",this::fire);
        var plan=camera.plan();
        shoot.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            t("zHint",(Negative.extra(plan.width(),plan.height())+1048575)/1048576)));
        cancel=tile(width-72,height-23,66,"cancelTask",()->{
            if(camera.locked() && !camera.writing()) camera.cycle();
        });
        retake=tile(width/2-86,height-23,43,"retakeA",camera::retake);
        path=tile(width-153,height-61,146,"native",()->{
            if(!camera.locked()){
                settings.offscreen(!camera.settings.current().nativeOffscreen());
            }
        });
        aa=tile(width-153,height-61,146,"aaOff",()->{
            if(!camera.locked() && settings.mode()==Mode.HIGH && settings.tab()==Settings.Tab.PRO && details){
                settings.toggleAA();
                camera.changed();
                refresh();
            }
        });
        action=tile(width-72,height-23,66,"details",this::shortcut);
        delay=tile(width-153,49,146,"delayOff",()->{
            if(!camera.locked() && camera.canDelay()&&camera.lens.duration==0) settings.cycleDelay();
        });
        minus=tile(width-153,112,22,"minus",()->adjust(-1));
        compare=tile(width-46,43,40,"compare",()->{
            if(!metering() || camera.locked()) return;
            comparing=!comparing;
            folded=false;
            setFocused(null);
            sync();
        });
        mark=tile(103,29,42,"showClip",()->{
            if(comparing && metering() && !camera.locked() && camera.meter.total>0){
                marks=(marks+1)%3;
                sync();
            }
        });
        mark.setHeight(13);
        zero=tile(width-129,112,22,"zero",()->adjust(0));
        plus=tile(width-105,112,22,"plus",()->adjust(1));
        scope=tile(width-81,112,74,"protected",()->{
            if(metering() && !camera.locked()) settings.toggleScope();
        });
        search.setResponder(v->refresh());
        refresh();
        sync();
    }
    private void adjust(int delta){
        if(camera.locked() || (delta!=0 && !metering()&&!folded)) return;
        int stops=delta==0?0:Math.clamp(camera.settings.current().halfStops()+delta,-6,6);
        if(stops==camera.settings.current().halfStops()) return;
        settings.exposure(stops);
        if(!metering() || !camera.meterMatches(this) || !camera.meter.replay(stops,System.nanoTime()))
            camera.forgetMeter();
    }
    @Override public void removed(){
        camera.leaveLens();
        resetLocal();
        localButton=false;
        beforeKey=beforeMouse=false;
        detailKeys.clear();
        exposurePreview.close();
        camera.forgetMeter();
        super.removed();
    }
    private boolean zoomPanel,dragZoom;
    private double zoomWheel;
    private boolean canZoom(){return !camera.locked()&&!camera.rig.fixed()&&!inspecting;}
    private void toggleZoom(){
        zoomPanel=!zoomPanel;
        dragZoom=false;
        setFocused(null);
        resetLocal();
    }
    private void zoomKey(int sign){
        if(!canZoom())return;
        if(sign==0)camera.lens.select(0,true);
        else camera.lens.step(sign*(hasShiftDown()?1:settings.zoomStep),settings.instantZoom);
    }
    private void zoomOption(boolean speed){
        if(speed){
            settings.zoom(!settings.instantZoom,settings.zoomStep);
            if(settings.instantZoom)camera.lens.select(camera.lens.zoom.target(camera.lens.mm),true);
        }else settings.zoom(settings.instantZoom,switch(settings.zoomStep){case 1->5;case 5->10;default->1;});
        camera.changed();
    }
    private void scaleZoom(double x){
        camera.lens.select(Zoom.at((x-(width/2-132))/264.),settings.instantZoom);
    }
    private void zoomClick(double x,double y){
        double u=x-(width/2-140);
        if(u<0||u>=280||y<30||y>=126){toggleZoom();return;}
        if(y>=48&&y<67){
            int i=(int)(u/28);
            camera.lens.select(i==9?0:Zoom.STOPS[i],settings.instantZoom);
        }else if(y>=67&&y<88){
            dragZoom=true;
            scaleZoom(x);
        }else if(y>=88&&y<108)zoomOption(u<140);
    }
    private void drawZoom(GuiGraphics g,String state){
        int left=width/2-140;
        var l=camera.lens;
        int goal=l.zoom.target(l.mm);
        g.fill(left-4,30,left+284,126,0xff0c171f);
        line(g,Component.literal(l.description()+(goal>0?" → "+goal+" mm":"")),left,35,280,MINT);
        for(int i=0;i<10;i++){
            int stop=i==9?0:Zoom.STOPS[i],x=left+28*i;
            g.fill(x,48,x+27,66,goal==stop?0xff205950:0xff21313e);
            line(g,Component.literal(stop==0?"MC":String.valueOf(stop)),x,53,27,goal==stop?MINT:-1);
            if(stop>0){
                int px=left+8+(int)Math.round(Zoom.position(stop)*264);
                g.fill(px,73,px+1,81,MINT);
            }
        }
        g.fill(left+8,77,left+273,78,MINT);
        if(goal>0){
            int px=left+8+(int)Math.round(Zoom.position(goal)*264);
            g.fill(px-1,70,px+2,85,GOLD);
        }
        g.fill(left,88,left+139,107,0xff21313e);
        g.fill(left+141,88,left+280,107,0xff21313e);
        line(g,t(settings.instantZoom?"zoomInstant":"zoomSmooth"),left,93,139,MINT);
        line(g,t("zoomStep",settings.zoomStep),left+141,93,139,MINT);
        line(g,t(state.isEmpty()?"zoomHelp":state),left,112,280,GOLD);
    }
    private boolean overMeter(double x,double y){
        return x>=width-156 && x<width-4 && y>=44 && y<110;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(inspecting) return true;
        if(canZoom()&&(zoomPanel||lens.visible&&lens.isMouseOver(x,y))){
            if(Double.isFinite(dy)&&dy!=0){
                if(Math.signum(zoomWheel)!=Math.signum(dy))zoomWheel=0;
                zoomWheel+=Math.clamp(dy,-10.,10.);
                int steps=(int)zoomWheel;
                if(steps!=0){zoomKey(steps);zoomWheel-=steps;}
            }
            return true;
        }
        zoomWheel=0;
        if(af.visible&&af.isMouseOver(x,y)&&dy!=0){camera.lens.focus.manual(dy>0?1:-1);aiming=false;return true;}
        if(!metering() || camera.locked() || search.isFocused() || !overMeter(x,y)){
            wheel=0;
            return super.mouseScrolled(x,y,dx,dy);
        }
        if(Double.isFinite(dy) && dy!=0){
            if(Math.signum(wheel)!=Math.signum(dy)) wheel=0;
            wheel+=dy;
            if(Math.abs(wheel)>=1-1e-9){
                adjust(wheel>0?1:-1);
                wheel=0;
            }
        }
        return true;
    }
    @Override public void mouseMoved(double x,double y){
        if(!overMeter(x,y)) wheel=0;
        if(localHeld) pointLocal(x,y);
        super.mouseMoved(x,y);
    }
    private void resetLocal(){
        localHeld=localReady=false;
        local=null;
    }
    private void pointLocal(double x,double y){
        var win=minecraft.getWindow();
        int px=(int)Math.floor(x),py=(int)Math.floor(y);
        if(!Double.isFinite(x) || !Double.isFinite(y) ||
                !LocalMeter.hit(win.getWidth(),win.getHeight(),px,py)){
            localHeld=false;
            local=null;
            return;
        }
        if(px!=localX || py!=localY) local=null;
        localX=px;
        localY=py;
        localHeld=true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button==GLFW_MOUSE_BUTTON_LEFT&&dragZoom&&canZoom()){
            scaleZoom(x);
            return true;
        }
        if(button==GLFW_MOUSE_BUTTON_RIGHT && localHeld){
            pointLocal(x,y);
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }
    private void shortcut(){
        if(camera.locked()) return;
        Mode m=settings.mode();
        if((camera.lens.duration>0||camera.lens.aperture>0)&&(!camera.limit().isEmpty()||camera.shortRisk())){
            scene(0);return;
        }
        if((m==Mode.HIGH || m==Mode.SINGLE && camera.settings.current().nativeOffscreen()) && !camera.limit().isEmpty()){
            settings.fallback();
            m=Mode.SINGLE;
        }
        else if(settings.tab()==Settings.Tab.AUTO && m!=Mode.HIGH && m!=Mode.SINGLE ||
                settings.tab()==Settings.Tab.CREATIVE && m!=Mode.STACK4 && m!=Mode.STACK16) return;
        else switch(settings.tab()){
            case AUTO -> m=m==Mode.HIGH?Mode.SINGLE:Mode.HIGH;
            case CREATIVE -> m=m==Mode.STACK4?Mode.STACK16:Mode.STACK4;
            case PRO -> { details=!details; return; }
        }
        Mode next=m;
        search.setValue("");
        edit(()->settings.select(next));
    }
    private void toggleClean(){
        clear=!clear;
        setFocused(null);
        sync();
    }
    private void sync(){
        if(!canZoom()||clear||width<320||height<240)zoomPanel=dragZoom=false;
        if(!metering()&&!adviceRequested() || camera.locked()){
            wheel=0;
            camera.forgetMeter();
        }
        if(!matches.contains(settings.mode()) || settings.tab()!=Settings.Tab.PRO || width<320 || height<240) comparing=false;
        if(!comparing) marks=0;
        if(!comparing || !metering() || camera.locked()){
            resetLocal();
            exposurePreview.close();
        }
        boolean panel=!clear && !folded && !comparing && !camera.locked();
        for(var widget:children()){
            if(widget instanceof net.minecraft.client.gui.components.AbstractWidget w)
                w.visible=!clear && (w.getY()<28 || w.getY()>=height-23 || panel);
        }
        for(int i=0;i<5;i++) rows[i].visible=stars[i].visible=panel && i<matches.size();
        path.visible=aa.visible=false;
        inspect.visible=!clear && width>=300 && camera.canInspect();
        delay.visible=!folded&&!clear && !camera.locked() && settings.guided() && camera.canDelay()
            && settings.tab()==Settings.Tab.AUTO && matches.contains(Mode.SINGLE);
        delay.marked=camera.timer.delay()>0;
        delay.setMessage(delay.marked?t("delaySet",camera.timer.delay()):t("delayOff"));
        minus.visible=zero.visible=plus.visible=scope.visible=metering() && !camera.locked();
        compare.visible=minus.visible && width>=320 && height>=240;
        compare.active=comparing || camera.meter.total>0 && matches.contains(settings.mode());
        compare.marked=comparing;
        compare.setMessage(t(comparing?"list":"compare"));
        mark.visible=comparing && compare.visible;
        mark.active=camera.meter.total>0;
        mark.marked=marks!=0;
        mark.setMessage(t(marks==0?"showClip":marks==1?"showTone":"showPlain"));
        minus.active=camera.settings.current().halfStops()>-6;
        plus.active=camera.settings.current().halfStops()<6;
        scope.marked=camera.settings.current().syncDng();
        scope.setMessage(t(camera.settings.current().syncDng()?"sync":"protected"));
        skip.visible=!folded&&!clear && !camera.locked() && !settings.guided() && settings.tab()==Settings.Tab.AUTO;
        lens.visible=!clear&&(width>=320);
        grid.visible=!clear&&(width>=454||folded);
        af.visible=more.visible=folded&&!clear&&!camera.locked();
        more.marked=advanced;
        more.setMessage(t(advanced?"less":"more"));
        quickDelay.visible=darker.visible=lighter.visible=af.visible&&!advanced;
        quickDelay.active=camera.canDelay()&&camera.lens.duration==0;
        quickDelay.setMessage(t(camera.timer.delay()==0?"timerShort":"delaySet",camera.timer.delay()));
        quickDelay.marked=camera.timer.delay()!=0;
        darker.active=minus.active; lighter.active=plus.active;
        lockAF.visible=infinite.visible=offAF.visible=af.visible&&advanced;
        track.visible=af.visible&&advanced;
        track.active=!camera.lens.focus.locked;
        track.marked=camera.lens.focus.tracking;
        interval.visible=track.visible;
        for(int i=0;i<5;i++){
            scenes[i].visible=purposes[i].visible=track.visible;
            purposes[i].active=!camera.rig.fixed();
            scenes[i].active=i==0||!camera.rig.fixed()&&(i!=4||previous!=null);
        }
        slow.visible=track.visible;
        slow.marked=camera.lens.duration>0;
        slow.setMessage(t("slow",camera.lens.shutter()));
        aperture.visible=track.visible;
        aperture.setMessage(t("blur",camera.lens.aperture==0?"–":"f/"+(int)camera.lens.aperture));
        aperture.marked=camera.lens.aperture>0;
        af.active=!camera.lens.focus.locked;
        lockAF.active=camera.lens.focus.z>0;
        lockAF.marked=camera.lens.focus.locked;
        af.marked=aiming;
        lens.active=!camera.locked()&&!camera.rig.fixed();
        fix.visible=remember.visible=guide.visible=!clear&&(folded?advanced:width>=520&&height>=260)&&!camera.reviewing()&&!camera.waiting();
        fix.marked=camera.rig.fixed();
        fix.active=fix.marked||!camera.locked();
        fix.setMessage(t(fix.marked?"releaseRig":"fix"));
        remember.active=fix.marked&&!camera.locked()&&minecraft.hasSingleplayerServer();
        guide.active=!camera.locked()&&minecraft.hasSingleplayerServer();
        guide.marked=camera.rig.showing();
        lens.marked=camera.lens.mm!=0;
        lens.setMessage(Component.literal(width<454?(camera.lens.mm==0?"MC":camera.lens.valid()?camera.lens.mm+"mm":"!"):camera.lens.description()));
        clean.visible=!clear && width>=355;
        retake.visible=!clear && (camera.waiting() || camera.reviewing());
        action.visible=!clear && !camera.locked();
        cancel.visible=!clear && camera.locked();
        fold.active=!camera.locked();
        fold.setMessage(t(folded?"expand":"fold"));
        if(getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget focused && !focused.visible)
            setFocused(null);
    }
    private boolean canShoot(){
        return camera.waiting() || camera.reviewing() ||
            (!camera.locked() && matches.contains(settings.mode()) && camera.limit().isEmpty());
    }
    private void fire(){
        if(camera.reviewing() && !wasReviewing){ clear=false; return; }
        if(canShoot()) camera.shoot();
        else if(camera.locked())camera.rejectPress("busy");
        else if(!camera.locked()&&!camera.limit().isEmpty())camera.reject();
        else if(!camera.locked()){
            folded=clear=false;
            sync();
        }
    }
    @Override public void onClose(){
        if(!camera.locked() && !matches.contains(settings.mode())){
            search.setValue("");
            setFocused(null);
            folded=clear=false;
            sync();
            return;
        }
        super.onClose();
    }
    @Override public boolean isPauseScreen(){ return false; }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt){}
    static String percent(int count,int total){
        if(count>0 && count*1000L<total) return "<0.1";
        return Float.toString(Math.round(count*1000f/total)/10f);
    }
    private static String luminance(double value){
        if(value>0 && value<.001) return "<0.1";
        return Double.toString(Math.round(value*1000)/10.);
    }
    private void localPanel(GuiGraphics g,LocalMeter a,int right,int span){
        for(int i=0;i<2;i++){
            int x=a.x(),y=i==0?a.topY():a.bottomY(),w=a.width(),h=a.height();
            g.fill(x,y,x+w,y+1,-1);
            g.fill(x,y+h-1,x+w,y+h,-1);
            g.fill(x,y+1,x+1,y+h-1,-1);
            g.fill(x+w-1,y+1,x+w,y+h-1,-1);
        }
        int y=height-102,x=right+3,start=width-130;
        g.fill(right,y,width-4,y+60,PANEL);
        line(g,t("local",a.total()),x,y+3,span,MINT);
        line(g,t("linearY",luminance(a.before()),luminance(a.after())),x,y+15,span,-1);
        g.fill(start,y+26,start+100,y+31,0xff263640);
        g.fill(start,y+26,start+(int)Math.round(a.before()*100),y+28,MINT);
        g.fill(start,y+29,start+(int)Math.round(a.after()*100),y+31,GOLD);
        line(g,t("warn",percent(a.dark(),a.total()),percent(a.bright(),a.total())),x,y+34,span,GOLD);
        line(g,t("clip",percent(a.sourceWhite(),a.total()),percent(a.clipped(),a.total())),x,y+47,span,
            a.clipped()>0 || a.sourceWhite()>0?0xffffaa82:-1);
    }
    private void line(GuiGraphics g,Component title,int x,int y,int w,int color){
        String value=title.getString();
        float scale=Math.min(1f,(float)w/Math.max(1,font.width(value)));
        g.pose().pushPose();
        g.pose().translate(x+w/2f,y+4f,0);
        g.pose().scale(scale,scale,1);
        g.drawString(font,value,-font.width(value)/2,-4,color,false);
        g.pose().popPose();
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        if(camera.capturing()) return;
        if(inspecting){
            if(!minecraft.isWindowActive()){ beforeKey=beforeMouse=false; detailKeys.remove(GLFW_KEY_SPACE); }
            if(camera.canInspect()){ camera.drawDetail(g,beforeKey || beforeMouse); return; }
            inspecting=false;
        }
        boolean free=!camera.locked();
        if(free && wasLocked) refresh();
        wasLocked=!free;
        if(camera.reviewing() && !wasReviewing) clear=false;
        wasReviewing=camera.reviewing();
        sync();
        if(camera.reviewing() || (!clear && camera.waiting())) camera.drawPreview(g,width,height);
        if(clear) return;
        if(!camera.locked())camera.rig.draw(minecraft,camera.lens,g,width,height);
        if(settings.grid() && !camera.reviewing()){
            for(int i=1;i<=2;i++){
                int x=i*width/3,y=i*height/3;
                g.fill(x,0,x+1,height,0x80ffffff);
                g.fill(0,y,width,y+1,0x80ffffff);
            }
        }
        g.fill(0,0,width,28,PANEL);
        if(search.visible) g.fill(3,29,148,199,PANEL);
        g.fill(0,height-40,width,height,PANEL);

        for(var tab:Settings.Tab.values()){
            tabs[tab.ordinal()].marked=settings.tab()==tab;
            tabs[tab.ordinal()].active=free;
        }
        Mode selected=settings.mode(), preview=selected;
        for(int i=0;i<matches.size();i++){
            Mode m=matches.get(i);
            rows[i].marked=m==selected;
            stars[i].marked=settings.favorite(m);
            rows[i].active=stars[i].active=free;
            if(search.visible && rows[i].isMouseOver(mx,my)) preview=m;
        }
        if(search.visible && matches.isEmpty()) line(g,t("empty"),8,116,135,GOLD);
        undo.active=free && settings.canUndo();
        redo.active=free && settings.canRedo();
        grid.active=reset.active=free;
        grid.marked=settings.grid();
        folder.active=camera.waiting() || free;
        folder.setMessage(camera.waiting()?t("opacity",camera.opacity):t("album"));
        cancel.setMessage(t(camera.replacing?"keep":"cancelTask"));
        cancel.active=!free && !camera.writing();
        String reason=free?camera.limit():"";
        shoot.active=camera.waiting() || camera.reviewing() ||
            (free && matches.contains(settings.mode()) && reason.isEmpty());
        shoot.marked=shoot.active;
        shoot.setMessage(t(camera.reviewing()?"save":camera.replacing?"replace":camera.waiting()?"second":"shoot",camera.shutter.getTranslatedKeyMessage()));
        retake.setMessage(t(camera.reviewing()?"retakeB":camera.replacing?"keep":"retakeA"));
        if(camera.timer.running()) shoot.setMessage(t("remaining",camera.timer.seconds(System.nanoTime())));
        else if(camera.timer.delay()>0) shoot.setMessage(t("delayShot",camera.timer.delay()));
        boolean fallback=(selected==Mode.HIGH || selected==Mode.SINGLE && camera.settings.current().nativeOffscreen()) && !reason.isEmpty();
        boolean safe=(camera.lens.duration>0||camera.lens.aperture>0)&&(!reason.isEmpty()||camera.shortRisk());
        action.setMessage(t(safe?"scene0":fallback?"native":switch(settings.tab()){
            case AUTO -> selected==Mode.HIGH?"native":camera.settings.current().highAA()?"aaMode":"quality";
            case CREATIVE -> selected==Mode.STACK4?"long":"short";
            case PRO -> details?"less":"details";
        }));
        action.visible &= safe||switch(settings.tab()){
            case AUTO -> selected==Mode.HIGH || selected==Mode.SINGLE;
            case CREATIVE -> selected==Mode.STACK4 || selected==Mode.STACK16 || fallback;
            case PRO -> true;
        };
        action.marked=settings.tab()==Settings.Tab.PRO && details;
        int right=width-156, span=146;
        if(skip.visible){
            g.fill(right,43,width-4,132,PANEL);
            line(g,t("intro"),right+3,46,span,MINT);
            line(g,t("step1",camera.shutter.getTranslatedKeyMessage()),right+3,62,span,-1);
            line(g,t("step2"),right+3,75,span,-1);
            line(g,t("step3"),right+3,92,span,-1);
        }
        if(delay.visible && delay.marked){
            g.fill(right,68,width-4,85,PANEL);
            line(g,t("follow"),right+3,72,span,MINT);
        }
        var report=camera.report();
        if(!folded&&report!=null && free && !skip.visible && settings.tab()==Settings.Tab.AUTO && height>=240){
            String tip=report.clipped()>0?"tipClip":report.dark()>report.total()/3?"tipDark":
                report.sourceWhite()>report.total()/20?"tipWhite":null;
            if(tip!=null){
                g.fill(right,87,width-4,104,PANEL);
                line(g,t(tip),right+3,91,span,GOLD);
            }
        }
        boolean hintLocal=false;
        if(free && metering()){
            if(camera.meter.total>0 && (!camera.meterMatches(this) || !camera.meter.fresh(System.nanoTime())))
                camera.forgetMeter();
            int x=right+3;
            g.fill(right,44,width-4,131,PANEL);
            line(g,t(overMeter(mx,my) && !search.isFocused()?"wheel":"meter",camera.settings.current().halfStops()*.5),
                x,49,compare.visible?span-42:span,MINT);
            Meter a=camera.meter;
            if(a.total>0){
                for(int i=0;i<64;i++){
                    int size=a.bins[i]==0?0:Math.max(1,(int)(21*Math.sqrt((double)a.bins[i]/a.peak)));
                    g.fill(x+9+2*i,82-size,x+11+2*i,82,i<3?0xff82aeff:i>=61?GOLD:MINT);
                }
                line(g,t("warn",percent(a.dark,a.total),percent(a.bright,a.total)),x,86,span,GOLD);
                line(g,t("clip",percent(a.sourceWhite,a.total),percent(a.clipped,a.total)),x,99,span,
                    a.clipped>0 || a.sourceWhite>0 ? 0xffffaa82 : -1);
            } else line(g,t(a.unavailable),x,76,span,GOLD);
            if(comparing){
                g.fill(3,29,148,199,PANEL);
                var win=minecraft.getWindow();
                if(a.total>0 && exposurePreview.draw(g,a,camera.settings.current().halfStops(),win.getWidth(),win.getHeight(),6,43,128,138,69,marks)){
                    line(g,t(marks==0?"before":marks==1?"maxMap":"highMap"),6,32,95,
                        marks==0?MINT:marks==1?0xffff527a:0xffffe058);
                    line(g,t(marks==0?"after":marks==1?"clipMap":"lowMap",camera.settings.current().halfStops()*.5),6,116,138,
                        marks==0?GOLD:marks==1?0xffffac40:0xff509dff);
                    localReady=minecraft.isWindowActive();
                    if(!localReady) resetLocal();
                    if(localHeld && a.fresh(System.nanoTime())){
                        if(local==null || localGeneration!=a.generation() || localStops!=camera.settings.current().halfStops()){
                            local=LocalMeter.at(a,camera.settings.current().halfStops(),System.nanoTime(),win.getWidth(),win.getHeight(),localX,localY);
                            localGeneration=a.generation();
                            localStops=camera.settings.current().halfStops();
                        }
                    } else local=null;
                    hintLocal=localReady && local==null && LocalMeter.hit(win.getWidth(),win.getHeight(),mx,my);
                } else {
                    resetLocal();
                    line(g,t(a.total>0?"meterFailed":a.unavailable),6,109,138,GOLD);
                }
            }

        }
        var p=camera.plan();
        if(local!=null) localPanel(g,local,right,span);
        if(!folded&&local==null && free && preview==selected && !(settings.tab()==Settings.Tab.PRO && details))
            camera.drawThumb(g,width-9,height-45);
        if(!folded&&local==null && free && (preview!=selected || settings.tab()==Settings.Tab.PRO && details)){
            int y=height-102;
            g.fill(right,y,width-4,y+60,PANEL);
            if(preview!=selected){
                line(g,t("hover",t(camera.aaOutput(preview)?"aaMode":"pro."+preview.id)),right+3,y+7,span,GOLD);
                line(g,t("hint."+preview.id),right+3,y+23,span,-1);
                line(g,t("selected",t(camera.aaOutput(selected)?"aaMode":"pro."+selected.id)),right+3,y+40,span,MINT);
            } else {
                line(g,selected==Mode.HIGH?t("aaInput",p.w(),p.h()):t("source"),right+3,y+5,span,MINT);
                line(g,t("budget",(p.heapBytes()+1048575)>>20),right+3,y+18,span,-1);
                line(g,t("diskEstimate",(p.diskBytes()+1048575)>>20),right+3,y+31,span,-1);
                if(selected==Mode.SINGLE){
                    path.visible=true;
                    path.setMessage(t(camera.settings.current().nativeOffscreen()?"pathOff":"pathMain"));
                } else if(selected==Mode.HIGH){
                    aa.visible=true;
                    aa.marked=camera.settings.current().highAA();
                    aa.setMessage(t(camera.settings.current().highAA()?"aaOn":"aaOff"));
                } else line(g,t("hint."+selected.id),right+3,y+44,span,GOLD);
            }
        }
        String warning=settings.warning();
        if(conflict || !warning.isEmpty()){
            g.fill(150,28,width-4,42,PANEL);
            line(g,!warning.isEmpty()?Component.translatable(warning):t("conflict"),153,31,width-161,GOLD);
        }
        String state=free?camera.lens.status(minecraft,System.nanoTime()):"";
        if(!zoomPanel&&!conflict&&warning.isEmpty()&&!state.isEmpty()){
            int x=folded?4:150,y=folded?138:28;
            g.fill(x,y,width-4,y+14,PANEL);
            line(g,t(state),x+3,y+3,width-x-10,GOLD);
        }
        boolean hidden=free && !matches.contains(selected);
        boolean filtered=camera.aaOutput(p.mode());
        line(g,t(free?"selected":"task",t(filtered?"aaMode":"pro."+p.mode().id)),4,height-35,102,MINT);
        line(g,filtered?t("aaPixels",p.width(),p.height()):t("pixels",p.w(),p.h(),p.mode().frames),108,height-35,100,filtered?MINT:-1);
        if(!folded&&camera.settings.current().halfStops()!=0 && (!metering() || !free)){
            g.fill(right,height-119,width-4,height-103,PANEL);
            line(g,t(camera.settings.current().syncDng()?"evSync":"evPng",camera.settings.current().halfStops()*.5),right+3,height-115,span,camera.settings.current().syncDng()?GOLD:MINT);
        }
        if(camera.timer.running()){
            g.fill(right,45,width-4,82,PANEL);
            line(g,t("remaining",camera.timer.seconds(System.nanoTime())),right+3,52,span,GOLD);
            line(g,t("follow"),right+3,68,span,MINT);
        }
        line(g,hidden?t("choose"):!reason.isEmpty()?Component.literal(reason):hintLocal?t("holdLocal"):camera.status(),
             211,height-35,width-216,hidden || !reason.isEmpty()?GOLD:-1);
        if(af.visible){
            if(advice&&camera.meterMatches(this)&&camera.meter.total>0&&camera.meter.fresh(System.nanoTime())){
                var a=camera.meter;
                hint=a.clipped>0?"meterClip":a.sourceWhite>a.total/20?"meterWhite":a.dark>a.total/3?"meterDark":"holdEV";
                hintUntil=System.nanoTime()+4000000000L;advice=false;
            }
            if(advanced){
                g.fill(4,125,width-4,138,PANEL);
                if(hint!=null&&System.nanoTime()<hintUntil)line(g,t(hint),6,128,width-12,MINT);
                else if(camera.shortRisk())line(g,t("shortRisk"),6,128,width-12,GOLD);
            else if(!reason.isEmpty())line(g,Component.literal(reason),6,128,width-12,GOLD);
            else if(track.isMouseOver(mx,my))line(g,t("trackHint"),6,128,width-12,GOLD);
            else if(camera.lens.duration>0||camera.lens.aperture>0||interval.isMouseOver(mx,my))
                line(g,t("sceneHelp"),6,128,width-12,GOLD);
            else if(!Offscreen.restriction(minecraft).isEmpty())line(g,t("rpHint"),6,128,width-12,GOLD);
            else line(g,t("sceneHelp"),6,128,width-12,MINT);
            }
            var f=camera.lens.focus;
            g.fill(4,49,width-4,63,PANEL);
            line(g,!advanced&&f.z==0&&!f.lost&&!f.pending?t("aimHelp"):Component.literal(f.display()),6,52,width-12,MINT);
            int bar=advanced?height-82:height-57;
            g.fill(4,bar,width-4,bar+14,PANEL);
            long now=System.nanoTime();
            validateSubject();
            var label=ae.enabled()&&(!automatic()||!ae.usable(now)||!ae.locked&&ae.pattern==AutoExposure.Pattern.SUBJECT&&!subjectReady())
                    ?t("aeWait"):t("ae"+ae.pattern);
            line(g,t("aeLine",label,ae.locked?"L":"",settings.current().syncDng()?"PNG+DNG":"PNG",freeze().halfStops()*.5),6,bar+3,width-12,-1);
            if(camera.lens.aperture>0&&reason.isEmpty()&&height>264&&advanced){
                String range=Defocus.range(camera.lens,p.w(),p.h());
                if(!range.isEmpty()){
                    g.fill(4,bar-14,width-4,bar,PANEL);
                    line(g,t("focusRange",range),6,bar-11,width-12,MINT);
                }
            }
            if(f.marker())g.renderOutline((int)(f.x*width)-5,(int)(f.y*height)-5,11,11,f.lost?0xffaaaaaa:GOLD);
        }
        super.render(g,zoomPanel?-1:mx,zoomPanel?-1:my,dt);
        if(zoomPanel)drawZoom(g,state);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        wheel=0;
        if(inspecting){
            if(button==GLFW_MOUSE_BUTTON_RIGHT){
                beforeMouse=camera.canCompare();
                return true;
            }
            beforeMouse=beforeKey=inspecting=false;
            setFocused(null);
            return true;
        }
        if(!search.isFocused()&&button>1){
            if(camera.shutter.matchesMouse(button)){if(!camera.conflicts(camera.shutter))fire();return true;}
            if(camera.finder.matchesMouse(button)){if(!camera.conflicts(camera.finder))onClose();return true;}
            if(camera.mode.matchesMouse(button)){if(!camera.conflicts(camera.mode))cycle();return true;}
        }
        if(!search.isFocused()&&canZoom()&&button!=GLFW_MOUSE_BUTTON_LEFT&&button!=GLFW_MOUSE_BUTTON_RIGHT){
            var key=camera.zoomIn.matchesMouse(button)?camera.zoomIn:camera.zoomOut.matchesMouse(button)?camera.zoomOut:
                camera.zoomReset.matchesMouse(button)?camera.zoomReset:null;
            if(key!=null&&!camera.conflicts(key)){
                zoomKey(key==camera.zoomIn?1:key==camera.zoomOut?-1:0);
                return true;
            }
        }
        if(canZoom()){
            if(zoomPanel){
                if(button==GLFW_MOUSE_BUTTON_LEFT)zoomClick(x,y);
                else toggleZoom();
                return true;
            }
            if(button==GLFW_MOUSE_BUTTON_RIGHT&&lens.visible&&lens.isMouseOver(x,y)){
                toggleZoom();
                return true;
            }
        }
        if(button==GLFW_MOUSE_BUTTON_RIGHT && comparing && metering() && !camera.locked() &&
                x>=3 && x<148 && y>=29 && y<199){
            localButton=true;
            if(localReady && minecraft.isWindowActive() && camera.meterMatches(this) && camera.meter.fresh(System.nanoTime()))
                pointLocal(x,y);
            return true;
        }
        boolean typing=search.isFocused();
        if(!clear && super.mouseClicked(x,y,button)) return true;
        if(!typing&&!camera.locked()&&af.visible&&!camera.finder.matchesMouse(button)&&!camera.mode.matchesMouse(button)&&!camera.shutter.matchesMouse(button)&&button==0&&x>=0&&x<width&&y>=0&&y<height){
            camera.lens.focus.aim(x/width,y/height);aiming=false;return true;
        }
        if(typing) return true;
        if(camera.finder.matchesMouse(button)){ onClose(); return true; }
        if(camera.mode.matchesMouse(button)){ cycle(); return true; }
        if(camera.shutter.matchesMouse(button)){ if(!camera.conflicts(camera.shutter)) fire(); return true; }
        return false;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==GLFW_MOUSE_BUTTON_LEFT&&dragZoom){dragZoom=false;return true;}
        boolean handled=false;
        if(button==GLFW_MOUSE_BUTTON_RIGHT){
            handled=localButton || beforeMouse;
            localButton=false;
            beforeMouse=false;
            localHeld=false;
            local=null;
        }
        return super.mouseReleased(x,y,button) || inspecting || handled;
    }
    private void cycle(){
        search.setValue("");
        camera.cycle();
        refresh();
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        wheel=0;
        // A repeat after leaving the detail overlay must not trigger a shot or close the finder.
        if(detailKeys.contains(key)) return true;
        if(inspecting){
            detailKeys.add(key);
            if(key==GLFW_KEY_SPACE && camera.canCompare()){
                beforeKey=true;
            } else if(key==GLFW_KEY_ESCAPE || key==GLFW_KEY_ENTER || camera.finder.matches(key,scan)){
                beforeKey=beforeMouse=inspecting=false;
                setFocused(null);
            }
            return true;
        }
        if(!search.isFocused()&&canZoom()&&key!=GLFW_KEY_ESCAPE){
            var binding=camera.zoomIn.matches(key,scan)?camera.zoomIn:camera.zoomOut.matches(key,scan)?camera.zoomOut:
                camera.zoomReset.matches(key,scan)?camera.zoomReset:null;
            if(binding!=null&&!camera.conflicts(binding)){
                zoomKey(binding==camera.zoomIn?1:binding==camera.zoomOut?-1:0);
                return true;
            }
        }
        if(key==GLFW_KEY_P&&!zoomPanel&&!search.isFocused()&&!camera.shutter.matches(key,scan)&&
            !camera.mode.matches(key,scan)&&!camera.finder.matches(key,scan)){
            if(pressed.add(key))camera.negative();
            return true;
        }
        if(zoomPanel&&canZoom()&&!camera.shutter.matches(key,scan)&&!camera.finder.matches(key,scan)&&!camera.mode.matches(key,scan)){
            if(!pressed.add(key))return true;
            if(key==GLFW_KEY_ESCAPE)toggleZoom();
            else if(key>=GLFW_KEY_1&&key<=GLFW_KEY_9)camera.lens.select(Zoom.STOPS[key-GLFW_KEY_1],settings.instantZoom);
            else if(key==GLFW_KEY_0)zoomKey(0);
            else if(key==GLFW_KEY_S||key==GLFW_KEY_X)zoomOption(key==GLFW_KEY_S);
            return true;
        }
        if(folded&&!clear&&!camera.locked()&&!search.isFocused()&&!camera.finder.matches(key,scan)
                &&!camera.shutter.matches(key,scan)&&!camera.mode.matches(key,scan)){
            if(key==GLFW_KEY_M||key==GLFW_KEY_L){
                if(pressed.add(key)){
                    validateSubject();
                    if(key==GLFW_KEY_M)ae.cycle();else ae.lock(System.nanoTime());
                }
                return true;
            }
            if(key==GLFW_KEY_LEFT_BRACKET||key==GLFW_KEY_RIGHT_BRACKET||key==GLFW_KEY_BACKSLASH){
                if(pressed.add(key))settings.exposure(key==GLFW_KEY_BACKSLASH?0:
                    Math.clamp(settings.current().halfStops()+(key==GLFW_KEY_LEFT_BRACKET?-1:1),-6,6));
                return true;
            }
        }
        if(metering() && !camera.locked() && !search.isFocused() &&
                (key==GLFW_KEY_LEFT_BRACKET || key==GLFW_KEY_RIGHT_BRACKET || key==GLFW_KEY_BACKSLASH)){
            if(pressed.add(key)){
                adjust(key==GLFW_KEY_BACKSLASH?0:key==GLFW_KEY_LEFT_BRACKET?-1:1);
            }
            return true;
        }
        if(key==GLFW_KEY_ESCAPE&&camera.locked()&&!camera.writing()){
            if(pressed.add(key))camera.cancelTask();
            return true;
        }
        if(clear && key==GLFW_KEY_ESCAPE){ toggleClean(); return true; }
        if(search.isFocused() && (key==GLFW_KEY_ENTER || key==GLFW_KEY_KP_ENTER)){
            if(!pressed.add(key)) return true;
            if(!matches.isEmpty()) edit(()->settings.select(matches.getFirst()));
            setFocused(null);
            return true;
        }
        if(key==GLFW_KEY_ESCAPE && (search.isFocused() || !search.getValue().isEmpty())){
            search.setValue("");
            setFocused(null);
            return true;
        }
        if(search.isFocused() && key==GLFW_KEY_F1){
            if(pressed.add(key)) toggleClean();
            return true;
        }
        if(!search.isFocused() || key>=GLFW_KEY_F2 && key<=GLFW_KEY_F25 && camera.finder.matches(key,scan)){
            if(camera.finder.matches(key,scan)){
                if(!holdingFinder && pressed.add(key)) onClose();
                return true;
            }
            if(camera.mode.matches(key,scan) || camera.shutter.matches(key,scan) || key==GLFW_KEY_F1){
                if(pressed.add(key)){
                    if(camera.mode.matches(key,scan)) cycle();
                    else if(camera.shutter.matches(key,scan)){ if(!camera.conflicts(camera.shutter)) fire(); }
                    else toggleClean();
                }
                return true;
            }
            if(hasControlDown() && (key==GLFW_KEY_Z || key==GLFW_KEY_Y)){
                edit(key==GLFW_KEY_Z?settings::undo:settings::redo);
                return true;
            }
        }
        // Button activation also receives GLFW repeats, including after the save finishes.
        if((key==GLFW_KEY_ENTER || key==GLFW_KEY_KP_ENTER || key==GLFW_KEY_SPACE && !search.isFocused())
                && !pressed.add(key)) return true;
        return clear || super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW_KEY_SPACE) beforeKey=false;
        detailKeys.remove(key);
        if(camera.finder.matches(key,scan)) holdingFinder=false;
        pressed.remove(key);
        return super.keyReleased(key,scan,mods);
    }
}

