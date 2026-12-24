package pp.camera;

/** GUI outlines and the union of their warning cells in the cached RGBA grid.
 * before/after are mean linear Rec.709 luminance on [0,1]. */
record LocalMeter(int x,int topY,int bottomY,int width,int height,
                  int sampleX,int sampleY,int sampleWidth,int sampleHeight,
                  int total,int dark,int bright,int sourceWhite,int clipped,
                  double before,double after) {
    // Match Finder's ExposurePreview slots, including odd letterbox padding.
    private static final int LEFT=6,TOP=43,BOTTOM=128,W=138,H=69;

    static boolean hit(int frameWidth,int frameHeight,int mx,int my){
        if(frameWidth<1 || frameHeight<1 || (long)frameWidth*frameHeight>8_294_400) return false;
        double scale=Math.min((double)W/frameWidth,(double)H/frameHeight);
        int w=(int)Math.round(frameWidth*scale),h=(int)Math.round(frameHeight*scale);
        int left=LEFT+(W-w)/2,dy=(H-h)/2;
        return span(w)>=3 && span(h)>=3 && mx>=left && mx<left+w &&
            (my>=TOP+dy && my<TOP+dy+h || my>=BOTTOM+dy && my<BOTTOM+dy+h);
    }

    // Nearest odd span to 1/sqrt(20) of each axis, with a unique middle pixel.
    private static int span(int size){
        return 2*(int)(size/Math.sqrt(80.))+1;
    }

    // Each preview cell covers at least one sample, even on a tiny source grid.
    private static int end(int hi,int samples,int pixels){
        return Math.max(hi*samples/pixels,(hi-1)*samples/pixels+1);
    }

    static LocalMeter at(Meter m,int halfStops,long now,int frameWidth,int frameHeight,int mx,int my){
        if(m==null || !m.fresh(now) || halfStops < -6 || halfStops > 6 ||
            !hit(frameWidth,frameHeight,mx,my)) return null;
        double scale=Math.min((double)W/frameWidth,(double)H/frameHeight);
        int w=(int)Math.round(frameWidth*scale),h=(int)Math.round(frameHeight*scale);
        int left=LEFT+(W-w)/2,dy=(H-h)/2;
        int bw=span(w),bh=span(h);
        int x=Math.clamp(mx-left-bw/2,0,w-bw);
        int y=Math.clamp(my-(my>=BOTTOM?BOTTOM:TOP)-dy-bh/2,0,h-bh);
        int sw=m.sampleWidth(),sh=m.sampleHeight();
        int x0=x*sw/w,y0=y*sh/h,x1=end(x+bw,sw,w),y1=end(y+bh,sh,h);
        int dark=0,bright=0,sourceWhite=0,clipped=0,total=(x1-x0)*(y1-y0);
        double before=0,after=0;
        float gain=(float)Math.pow(2,halfStops*.5);
        for(int j=y0;j<y1;j++) for(int i=x0;i<x1;i++){
            int c=m.sample(i,j);
            float r=Photo.channel(c,1),g=Photo.channel(c>>>8,1),b=Photo.channel(c>>>16,1);
            before+=.2126*r+.7152*g+.0722*b;
            if(r==1 || g==1 || b==1) sourceWhite++;
            if(halfStops>0 && (r<1 && r*gain>=1 || g<1 && g*gain>=1 || b<1 && b*gain>=1)) clipped++;
            r=Math.min(1f,r*gain);
            g=Math.min(1f,g*gain);
            b=Math.min(1f,b*gain);
            double l=.2126*r+.7152*g+.0722*b;
            after+=l;
            if(l<=.04/12.92) dark++;
            if(Math.max(r,Math.max(g,b))>=.98) bright++;
        }
        return new LocalMeter(left+x,TOP+dy+y,BOTTOM+dy+y,bw,bh,x0,y0,x1-x0,y1-y0,
            total,dark,bright,sourceWhite,clipped,before/total,after/total);
    }
}
