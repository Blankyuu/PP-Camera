package pp.camera;

final class ZoomCheck {
    static void run(){
        for(int fps:new int[]{15,30,60,144,240}){
            Zoom z=new Zoom();
            long now=1;
            int mm=24;
            for(int target:new int[]{200,24,85,50,35,135,136,135}){
                int dir=Integer.compare(target,mm);
                mm=z.begin(mm,target,false,now);
                while(z.moving()){
                    now+=1_000_000_000L/fps;
                    assert now-z.started<400_000_000L;
                    int before=mm;
                    mm=z.advance(mm,now,false);
                    assert dir*(mm-before)>=0&&dir*(target-mm)>=0;
                }
                assert mm==target&&z.arrived==now;
            }
            mm=z.begin(mm,24,false,now);
            mm=z.advance(mm,now+=40_000_000L,false);
            assert mm>24&&mm<135;
            int reversal=z.begin(mm,200,false,now);
            assert reversal==mm&&z.target(mm)==200;
            assert z.advance(mm,now+1,true)==mm&&!z.moving();
            assert z.begin(mm,210,true,now)==200&&!z.moving();
            assert z.begin(mm,0,false,now)==0&&!z.moving();
        }
        for(int mm=24;mm<=200;mm++){
            assert Zoom.at(Zoom.position(mm))==mm;
            for(int[] wh:new int[][]{{320,240},{427,240},{1920,1080},{3840,2160},{1080,1920}}){
                double h=Zoom.sensor(wh[0],wh[1]),w=h*wh[0]/wh[1];
                assert h<=24&&w<=36.0000001;
                double v=Zoom.angle(h,mm),a=Zoom.angle(w,mm);
                assert Math.abs(Math.tan(Math.toRadians(a/2))/Math.tan(Math.toRadians(v/2))-(double)wh[0]/wh[1])<1e-10;
            }
        }
        assert Math.abs(Zoom.angle(Zoom.sensor(1920,1080),35)-32.2688)<.001;
    }
}
