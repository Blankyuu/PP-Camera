package pp.camera;

import java.awt.image.BufferedImage;
import static org.lwjgl.glfw.GLFW.*;
import java.util.concurrent.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

final class Darkroom extends Screen {
    private static final ThreadPoolExecutor WORK=new ThreadPoolExecutor(1,1,5,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),Thread.ofPlatform().daemon(true).name("PP darkroom").factory());
    static {WORK.allowCoreThreadTimeOut(true);}
    static void shutdown(){
        WORK.shutdown();
        try{
            if(!WORK.awaitTermination(10,TimeUnit.SECONDS))System.getLogger("pp.camera").log(System.Logger.Level.WARNING,"Darkroom write pending");
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
    private final Album parent;
    private final AlbumFiles files;
    private final AlbumFiles.Entry entry;
    private Develop source;
    private final String albumHash;
    private Button switchSource;
    private Develop.Edit edit;
    private record State(Refocus focus,Develop.Edit tone){}
    private final EditHistory<State> history=new EditHistory<>();
    private BufferedImage pixels;
    private ResourceLocation texture;
    private java.nio.file.Path exported;
    private boolean busy,before,started,closed;
    private String status="";
    private static Component t(String id){return Component.translatable("pp_camera."+id);}
    Darkroom(Album parent,AlbumFiles files,AlbumFiles.Entry entry,String hash){
        super(t("darkroom"));this.parent=parent;this.files=files;this.entry=entry;albumHash=hash;
    }
    private Button button(int x,int y,int w,Component label,Runnable action){
        return addRenderableWidget(Button.builder(label,b->action.run()).bounds(x,y,w,19).build());
    }
    @Override protected void init(){
        button(4,4,46,t("backAlbum"),this::onClose);
        button(52,4,62,t("compareEdit"),()->change(edit,!before));
        button(116,4,48,t("resetEdit"),this::reset);
        button(166,4,48,t("undoEdit"),this::undo);
        button(width-94,4,90,t("exportEdit"),()->{
            if(!before&&pixels!=null)run(()->{
                var dest=source.export(edit,layer,focus);
                return ()->{exported=dest;status=t("exportedEdit").getString();};
            });
        });
        for(int i=0;i<3;i++){
            int k=i;
            button(4+i*width/3,height-24,18,Component.literal("−"),()->adjust(k,-1));
            button((i+1)*width/3-22,height-24,18,Component.literal("+"),()->adjust(k,1));
        }
        switchSource=button(4,25,92,t("toRaw"),()->load(!source.negative()));
        if(!started){started=true;load(false);}
    }
    private void load(boolean negative){
        run(()->{
            Develop src;
            try{src=new Develop(files,entry,negative,albumHash);}
            catch(java.io.IOException ex){return ()->status=t(negative?"rawMissing":"editError").getString();}
            var saved=src.open();
            var image=src.preview(saved);
            return ()->{
                source=src;history.clear();focus=Refocus.CLEAR;layer=null;pixelView=held=restoreHeld=false;
                display(image,saved,false);
                status=src.recovered?t("recovered").getString():"";
            };
        });
    }
    private Negative.Layer layer;
    private Refocus focus=Refocus.CLEAR;
    private boolean pixelView,held;
    private int centerX,centerY;
    private void studio(){
        if(layer!=null){load(false);return;}
        if(source==null||source.negative()){status=t("zMissing").getString();return;}
        run(()->{
            Negative.Layer loaded;
            try{loaded=Negative.open(entry.base(),source.w,source.h,source.pngHash);}
            catch(Exception bad){return ()->status=t("zMissing").getString();}
            var image=source.render(Develop.ZERO);
            return ()->{
                layer=loaded;focus=Refocus.CLEAR;history.clear();
                centerX=source.w/2;centerY=source.h/2;
                display(image,Develop.ZERO,false);
            };
        });
    }
    private void developZ(Refocus next,Develop.Edit tone,boolean compare){
        developZ(next,tone,compare,0);
    }
    private void developZ(Refocus next,Develop.Edit tone,boolean compare,int direction){
        run(()->{
            long start=System.nanoTime();
            var image=source.render(compare?Develop.ZERO:tone);
            if(!compare)image=next.render(image,layer);
            System.getLogger("pp.camera").log(System.Logger.Level.INFO,"PP refocus "+next+" ns="+(System.nanoTime()-start));
            var result=image;
            return ()->display(result,tone,compare,next,direction);
        });
    }
    private void reset(){if(layer==null)change(Develop.ZERO,false);else developZ(Refocus.CLEAR,Develop.ZERO,false);}
    private void undo(){navigate(-1);}
    private void navigate(int direction){
        var state=history.adjacent(direction);
        if(state==null||held)return;
        if(layer==null)change(state.tone(),false,direction);
        else developZ(state.focus(),state.tone(),false,direction);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW_KEY_ESCAPE)return super.keyPressed(key,scan,mods);
        if(busy||texture==null)return true;
        if((mods&GLFW_MOD_CONTROL)!=0&&(key==GLFW_KEY_Z||key==GLFW_KEY_Y)){
            navigate(key==GLFW_KEY_Y||(mods&GLFW_MOD_SHIFT)!=0?1:-1);
            return true;
        }
        if(key==GLFW_KEY_Z){if(!held)studio();return true;}
        if(layer==null)return super.keyPressed(key,scan,mods);
        if(key==GLFW_KEY_SPACE){if(!before){held=true;change(edit,true);}return true;}
        if(key==GLFW_KEY_I){pixelView=!pixelView;return true;}
        if(before)return true;
        if(key>=GLFW_KEY_1&&key<=GLFW_KEY_3){
            int slot=key-GLFW_KEY_0;
            if((mods&GLFW_MOD_CONTROL)!=0)run(()->{
                try{focus.store(entry.base(),layer,slot,edit);}
                catch(java.nio.file.FileAlreadyExistsException used){return ()->status=t("zUsed").getString();}
                return ()->status=t("zRecipe").getString()+" "+slot;
            });
            else run(()->{
                var saved=focus.load(entry.base(),layer,slot);
                return ()->developZ(saved.focus(),saved.tone(),false);
            });
            return true;
        }
        int n=switch(key){
            case GLFW_KEY_LEFT_BRACKET,GLFW_KEY_RIGHT_BRACKET->0;
            case GLFW_KEY_B->1;
            case GLFW_KEY_F->2;
            case GLFW_KEY_S->3;
            case GLFW_KEY_COMMA,GLFW_KEY_PERIOD->4;
            default->-1;
        };
        if(n<0)return super.keyPressed(key,scan,mods);
        developZ(focus.adjust(n,key==GLFW_KEY_LEFT_BRACKET||key==GLFW_KEY_COMMA?-1:1),edit,false);
        return true;
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW_KEY_SPACE&&held){held=false;restoreHeld=true;return true;}
        return super.keyReleased(key,scan,mods);
    }
    private boolean restoreHeld;
    private record View(int x,int y,int w,int h,int u,int v,int tw,int th){}
    private View view(){
        double scale=Math.min((width-8.)/source.w,(height-94.)/source.h);
        int w=(int)(source.w*scale),h=(int)(source.h*scale);
        int u=0,v=0,tw=pixels.getWidth(),th=pixels.getHeight();
        if(pixelView){
            int ratio=(int)minecraft.getWindow().getGuiScale();
            w=Math.min(width-8,source.w/ratio);h=Math.min(height-94,source.h/ratio);
            tw=w*ratio;th=h*ratio;
            u=Math.clamp(centerX-tw/2,0,source.w-tw);
            v=Math.clamp(centerY-th/2,0,source.h-th);
        }
        return new View((width-w)/2,50+(height-94-h)/2,w,h,u,v,tw,th);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(layer!=null&&button==0&&!busy&&!before&&texture!=null){
            var a=view();
            if(x>=a.x&&x<a.x+a.w&&y>=a.y&&y<a.y+a.h){
                centerX=a.u+(int)((x-a.x)*a.tw/a.w);
                centerY=a.v+(int)((y-a.y)*a.th/a.h);
                int point=centerY*source.w+centerX;
                if(!Float.isFinite(layer.z()[point]))status=t("zMissing").getString();
                else developZ(focus.at(point),edit,false);
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }
    private void adjust(int k,int delta){
        if(edit==null)return;
        int[] v={edit.ev(),edit.shadows(),edit.highlights()};
        v[k]=Math.clamp(v[k]+delta,-6,6);
        change(new Develop.Edit(v[0],v[1],v[2]),false);
    }
    private void change(Develop.Edit next,boolean compare){
        change(next,compare,0);
    }
    private void change(Develop.Edit next,boolean compare,int direction){
        if(source==null||next==null)return;
        if(layer!=null){developZ(focus,next,compare,direction);return;}
        run(()->{
            var image=source.preview(compare?Develop.ZERO:next);
            if(!next.equals(edit))source.save(next);
            return ()->display(image,next,compare,focus,direction);
        });
    }
    private void display(BufferedImage im,Develop.Edit next,boolean compare){
        display(im,next,compare,focus,0);
    }
    private void display(BufferedImage im,Develop.Edit next,boolean compare,Refocus lens,int direction){
        release();
        pixels=null;
        long start=System.nanoTime();
        texture=CameraTextures.upload("pp_develop",im.getWidth(),im.getHeight(),(x,y)->{
            int c=im.getRGB(x,y);
            return (c&0xff00ff00)|((c&255)<<16)|((c>>16)&255);
        });
        System.getLogger("pp.camera").log(System.Logger.Level.INFO,"PP upload "+im.getWidth()+" ns="+(System.nanoTime()-start)+" queue="+WORK.getQueue().size());
        pixels=im;
        history.commit(new State(lens,next),direction);
        focus=lens;
        edit=next;before=compare;
    }
    private void run(Callable<Runnable> job){
        if(busy||closed)return;
        busy=true;status=t("opening").getString();
        var client=minecraft;
        try{
            WORK.execute(()->{
                try{
                    Runnable done=job.call();
                    client.execute(()->{
                        if(closed)return;
                        busy=false;status="";
                        try{done.run();}catch(RuntimeException|OutOfMemoryError e){failed();}
                    });
                }catch(Exception|OutOfMemoryError e){client.execute(this::failed);}
            });
        }catch(RejectedExecutionException e){failed();}
    }
    private void failed(){busy=false;status=t("editError").getString();}
    private void release(){
        if(texture!=null)minecraft.getTextureManager().release(texture);
        texture=null;
    }
    @Override public void removed(){closed=true;release();super.removed();}
    @Override public void onClose(){if(exported!=null)parent.showCopy(exported);else minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float dt){}
    @Override public void render(GuiGraphics g,int x,int y,float dt){
        if(restoreHeld&&!busy){
            restoreHeld=false;
            if(before&&layer!=null)change(edit,false);
        }
        g.fill(0,0,width,height,0xff101e28);
        if(texture!=null){
            var a=view();
            g.blit(texture,a.x,a.y,a.w,a.h,(float)a.u,(float)a.v,a.tw,a.th,pixels.getWidth(),pixels.getHeight());
            switchSource.setMessage(t(source.negative()?"toPng":"toRaw"));
            g.drawString(font,source.source+(pixels.getWidth()!=source.w?" ≈ ":"   ")+t(before?"originalEdit":"darkroom").getString(),101,26,0xff77e7ce);
            if(layer==null)g.drawString(font,t("rawNote"),101,37,0xffffcd70);
            else g.drawString(font,font.plainSubstrByWidth("Z · "+focus.label(layer)+(pixelView?" 1:1":""),width-104),101,37,0xffffcd70);
            String[] labels={"EV "+edit.ev()*.5,t("shadowEdit").getString()+" "+edit.shadows(),t("lightEdit").getString()+" "+edit.highlights()};
            for(int i=0;i<3;i++)g.drawCenteredString(font,labels[i],(2*i+1)*width/6,height-18,-1);
        }
        for(var child:children())if(child instanceof Button b&&!(b.getX()==4&&b.getY()==4))
            b.active=!busy&&texture!=null&&(!before||!b.getMessage().equals(t("exportEdit")));
        g.drawCenteredString(font,font.plainSubstrByWidth(status.isEmpty()?t(layer==null?"zEnter":"zHelp").getString():status,width-8),width/2,height-38,0xffffcd70);
        super.render(g,x,y,dt);
    }
}
