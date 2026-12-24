package pp.camera;

final class FocusWindowCheck {
    static void run(){
        Object a=new Object(),b=new Object();
        var win=new FocusWindow();
        assert !win.active()&&!win.accept(null);
        win.update(a,.7,.25,1.,1.,100);
        assert win.accept(a)&&!win.accept(b)&&!win.accept(null);
        assert Math.abs(win.u(2)-.9)<1e-6&&Math.abs(win.v(1.5)-.125)<1e-6;
        assert win.u(3)>1&&win.v(3)<0;
        assert !win.expired(100+FocusWindow.HOLD)&&win.expired(101+FocusWindow.HOLD);
        try{win.update(b,.4,.5,1.,1.,110);throw new AssertionError();}
        catch(IllegalArgumentException ok){}
        win.clear();
        assert win.accept(b);
        assert !FocusWindow.flat(8,Double.POSITIVE_INFINITY)&&!FocusWindow.flat(8,9)&&FocusWindow.flat(8,8.01);
        assert FocusWindow.smooth(0,10,0)==10&&FocusWindow.smooth(2,1,100)==1;
        double plane=FocusWindow.smooth(8,8.04,16_666_667L);
        assert plane>=8.019&&plane<8.04;
        var focus=new Focus();
        focus.toggleTracking();
        assert focus.tracking&&focus.pending&&!focus.marker();
        focus.aim(.7,.6);
        assert focus.x==.7&&focus.y==.6&&focus.pending&&focus.z==0;
        focus.pending=false;focus.z=8;focus.ray=9;
        assert !focus.copy().tracking&&focus.copy().z==0;
        focus.toggleLock();focus.aim(.1,.1);
        assert focus.locked&&!focus.tracking&&focus.z==8&&focus.ray==0&&!focus.marker();
        focus.toggleLock();focus.manual(-1);
        assert focus.z==7.9;
        focus.clear();assert !focus.locked&&!focus.tracking&&focus.z==0;
        System.out.println("FocusWindowCheck passed");
    }
}
