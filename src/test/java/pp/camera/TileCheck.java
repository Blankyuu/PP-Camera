package pp.camera;

// Projection feasibility only. No runtime tiling or sampling claims.
final class TileCheck {
    // Map full-frame clip coordinates to a tile including its guard border.
    record Axis(int full,int start,int end){
        double local(double clip,double jitter){
            return (full*clip+full-start-end+2*jitter)/(end-start);
        }
        double globalPixel(double local){
            return start+(local+1)*(end-start)*.5;
        }
    }
    static void run(){
        for(int size:new int[]{1,853,1080,3840,4097}){
            int covered=0;
            for(int x=0;x<size;x+=512){
                int end=Math.min(size,x+512);
                Axis tile=new Axis(size,Math.max(0,x-16),Math.min(size,end+16));
                for(int i=x;i<end;i++){
                    double center=i+.5;
                    double clip=center*2/size-1;
                    double mean=0;
                    for(double jitter:new double[]{-.375,-.125,.125,.375}){
                        double local=tile.local(clip,jitter);
                        assert Math.abs(local)<1;
                        double pixel=tile.globalPixel(local);
                        assert Math.abs(pixel-center-jitter)<1e-9;
                        mean+=pixel*.25;
                    }
                    assert Math.abs(mean-center)<1e-9;
                    covered++;
                }
            }
            assert covered==size;
        }
        System.out.println("Tile projection and centered subpixel coordinates OK");
    }
}
