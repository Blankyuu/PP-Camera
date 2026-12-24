package pp.camera;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Informational page reached from the NeoForge mod list. No automatic network access. */
final class AboutScreen extends Screen {
    private final Screen parent;
    private final String version;

    AboutScreen(Screen parent,String version){
        super(label("title"));
        this.parent=parent;
        this.version=version;
    }
    private static Component label(String key){
        return Component.translatable("pp_camera.about."+key);
    }
    private void link(int x,int y,String name,String url){
        addRenderableWidget(Button.builder(label(name),ConfirmLinkScreen.confirmLink(this,url,false))
            .bounds(x,y,130,20).build());
    }
    @Override protected void init(){
        int x=width/2,y=height/2;
        link(x-134,y,"bili","https://space.bilibili.com/1378769696");
        link(x+4,y,"github","https://github.com/Blankyuu");
        link(x-134,y+24,"mentor","https://github.com/MoePus/");
        link(x+4,y+24,"upstream","https://github.com/Min-Verstappen0530/Dream-Studio/releases");
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE,b->onClose()).bounds(x-80,y+56,160,20).build());
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float tick){
        super.render(g,mouseX,mouseY,tick);
        int x=width/2,y=height/2;
        g.drawCenteredString(font,title,x,y-84,0xff77e7ce);
        g.drawCenteredString(font,version+"  /  GPL-3.0-only",x,y-68,0xffeeeeee);
        g.drawCenteredString(font,label("author"),x,y-48,0xffffffff);
        g.drawCenteredString(font,label("guide"),x,y-33,0xffffffff);
        g.drawCenteredString(font,label("research"),x,y-18,0xffffffff);
    }
    @Override public void onClose(){ minecraft.setScreen(parent); }
}
