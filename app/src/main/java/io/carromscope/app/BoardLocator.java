package io.carromscope.app;

/** Finds a square board by four dark, circular corner pockets against lighter
 * interior material. Works on a downscaled screen image, independent of UI layout.
 * A weak signal is not returned as a confident board. */
public final class BoardLocator {
    public static final class Match {
        public final int x,y,side;
        public final double confidence;
        Match(int x,int y,int side,double confidence){this.x=x;this.y=y;this.side=side;this.confidence=confidence;}
    }
    private int width,height,stride;
    private int[] integral=new int[0];
    private static int lum(int c){return (77*(c>>16&255)+150*(c>>8&255)+29*(c&255))>>8;}
    private double avg(double x,double y,double r){
        int l=Math.max(0,(int)Math.floor(x-r)),t=Math.max(0,(int)Math.floor(y-r));
        int rr=Math.min(width,(int)Math.ceil(x+r+1)),b=Math.min(height,(int)Math.ceil(y+r+1));
        if(rr<=l||b<=t)return 0;
        return (double)(integral[b*stride+rr]-integral[t*stride+rr]-integral[b*stride+l]+integral[t*stride+l])/((rr-l)*(b-t));
    }
    private double pocket(double cx,double cy,double radius,int sx,int sy){
        double center=avg(cx,cy,radius*.43);
        // Inside and diagonal samples must contrast with the hole; this avoids
        // detecting a dark line or a bright rectangle surrounded by darkness.
        double h=avg(cx+sx*radius*1.9,cy,radius*.32);
        double v=avg(cx,cy+sy*radius*1.9,radius*.32);
        double d=avg(cx+sx*radius*1.55,cy+sy*radius*1.55,radius*.32);
        double a=Math.min(h,v)-center, diff=(h+v+d)/3-center;
        if(center>170||a<12||diff<24)return 0;
        return Math.min(1,Math.max(0,(diff-18)/95.0))*.78+Math.min(1,(a-10)/65.0)*.22;
    }
    private double score(int x,int y,int side,double inset){
        if(x<0||y<0||x+side>=width||y+side>=height)return 0;
        double e=side*inset,r=side*.035;
        double a=pocket(x+e,y+e,r,1,1);
        if(a<.15)return 0;
        double b=pocket(x+side-e,y+e,r,-1,1);
        if(b<.15)return 0;
        double c=pocket(x+e,y+side-e,r,1,-1);
        if(c<.15)return 0;
        double d=pocket(x+side-e,y+side-e,r,-1,-1);
        if(d<.15)return 0;
        double minimum=Math.min(Math.min(a,b),Math.min(c,d));
        double m=(a+b+c+d)/4;
        // Rewards balanced corners and near-center alignment, softly.
        double align=1-Math.min(1,Math.abs(x+side*.5-width*.5)/(width*.3));
        return .62*m+.31*minimum+.07*align;
    }
    public Match locate(int[] pixels,int w,int h){
        if(w<80||h<80||pixels.length<w*h)return null;
        width=w;height=h;stride=w+1;
        int length=(w+1)*(h+1);if(integral.length!=length)integral=new int[length];
        else java.util.Arrays.fill(integral,0);
        for(int y=0;y<h;y++){
            int sum=0;for(int x=0;x<w;x++){sum+=lum(pixels[y*w+x]);integral[(y+1)*stride+x+1]=integral[y*stride+x+1]+sum;}
        }
        int min=Math.min(w,h),lo=Math.round(min*.65f),hi=Math.min(min-2,Math.round(min*.995f));
        int step=Math.max(2,min/75); double best=0,bestInset=.045;
        int bestX=0,bestY=0,bestSide=0;
        double[] insets={.034,.044,.055,.065};
        for(int side=lo;side<=hi;side+=step){
            // Carrom boards tend to use the width of the portrait screen but allow off-center views.
            int center=(w-side)/2,margin=Math.max(step,(int)(w*.09));
            int xs=Math.max(0,center-margin),xe=Math.min(w-side-1,center+margin);
            for(int x=xs;x<=xe;x+=step)for(int y=0;y<=h-side-1;y+=step){
                for(double inset:insets){
                    double v=score(x,y,side,inset);
                    // Prefer correct industry-standard inset when candidates tie.
                    v-=Math.abs(inset-.044)*.50;
                    if(v>best){best=v;bestX=x;bestY=y;bestSide=side;bestInset=inset;}
                }
            }
        }
        if(best<.36)return null;
        // Refine the coarse square by a small local search.
        int bx=bestX,by=bestY,bs=bestSide;
        for(int side=Math.max(lo,bs-step*2);side<=Math.min(hi,bs+step*2);side++){
            for(int x=Math.max(0,bx-step*2);x<=Math.min(w-side-1,bx+step*2);x++)
                for(int y=Math.max(0,by-step*2);y<=Math.min(h-side-1,by+step*2);y++){
                    double v=score(x,y,side,bestInset)-Math.abs(bestInset-.044)*.50;
                    if(v>best){best=v;bestSide=side;bestX=x;bestY=y;}
                }
        }
        if(best<.38)return null;
        return new Match(bestX,bestY,bestSide,best);
    }
}
