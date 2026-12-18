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
    private static final class Hole {
        final double x,y,r;
        Hole(double x,double y,double r){this.x=x;this.y=y;this.r=r;}
    }
    /** Fit centers of the four actual pockets, rather than a broad contrast maximum. */
    private Match fromPockets(int[] pixels,int w,int h){
        int min=Math.min(w,h),n=w*h;
        byte[] mask=new byte[n];int[] queue=new int[n];
        for(int i=0;i<n;i++){
            int c=pixels[i],r=c>>16&255,g=c>>8&255,b=c&255;
            if(lum(c)<78&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<59)mask[i]=1;
        }
        java.util.ArrayList<Hole> holes=new java.util.ArrayList<>();
        for(int i=0;i<n;i++){
            if(mask[i]==0)continue;int head=0,tail=1;mask[i]=0;queue[0]=i;
            int l=w,t=h,r=0,b=0;long sx=0,sy=0;
            while(head<tail){
                int v=queue[head++],x=v%w,y=v/w;
                l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);sx+=x;sy+=y;
                if(x>0&&mask[v-1]!=0){mask[v-1]=0;queue[tail++]=v-1;}
                if(x+1<w&&mask[v+1]!=0){mask[v+1]=0;queue[tail++]=v+1;}
                if(y>0&&mask[v-w]!=0){mask[v-w]=0;queue[tail++]=v-w;}
                if(y+1<h&&mask[v+w]!=0){mask[v+w]=0;queue[tail++]=v+w;}
            }
            int ww=r-l+1,hh=b-t+1;
            double diam=(ww+hh)*.5,fill=tail/(double)(ww*hh);
            if(diam<min*.054||diam>min*.11||Math.min(ww,hh)<Math.max(ww,hh)*.76||fill<.55||fill>.91)continue;
            if(l<=0||t<=0||r>=w-1||b>=h-1)continue;
            holes.add(new Hole(sx/(double)tail,sy/(double)tail,diam*.5));
        }
        if(holes.size()<4||holes.size()>45)return null;
        Match best=null;double bestScore=0;
        for(Hole tl:holes)for(Hole tr:holes){
            double gap=tr.x-tl.x;
            if(gap<min*.61||gap>min*.94||Math.abs(tl.y-tr.y)>min*.018)continue;
            for(Hole bl:holes){
                if(Math.abs(bl.x-tl.x)>min*.018||Math.abs((bl.y-tl.y)-gap)>min*.03)continue;
                for(Hole br:holes){
                    if(Math.abs(br.x-tr.x)>min*.018||Math.abs(br.y-bl.y)>min*.018||Math.abs((br.y-tr.y)-gap)>min*.03)continue;
                    double rr=(tl.r+tr.r+bl.r+br.r)/4;
                    double mismatch=Math.max(Math.max(Math.abs(tl.r-rr),Math.abs(tr.r-rr)),Math.max(Math.abs(bl.r-rr),Math.abs(br.r-rr)));
                    if(mismatch>rr*.30)continue;
                    double cx=(tl.x+tr.x+bl.x+br.x)/4,cy=(tl.y+tr.y+bl.y+br.y)/4;
                    double span=(tr.x-tl.x+br.x-bl.x+bl.y-tl.y+br.y-tr.y)/4;
                    int side=(int)Math.round(span+2*rr),x=(int)Math.round(cx-side*.5),y=(int)Math.round(cy-side*.5);
                    if(x<0||y<0||x+side>=w||y+side>=h)continue;
                    double v=.99-.10*mismatch/rr-.06*Math.abs(cx-w*.5)/min;
                    if(v>bestScore){bestScore=v;best=new Match(x,y,side,v);}
                }
            }
        }
        return best;
    }
    public Match locate(int[] pixels,int w,int h){
        if(w<80||h<80||pixels.length<w*h)return null;
        Match geometric=fromPockets(pixels,w,h);if(geometric!=null)return geometric;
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
