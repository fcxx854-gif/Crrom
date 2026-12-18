package io.carromscope.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Local, conservative computer vision on a calibrated square board.
 * No screenshots leave the phone. Thresholds are configurable; the detector
 * intentionally refuses shots it cannot identify instead of guessing. */
public final class Vision {
    public static final class Settings {
        public double coinRadius=.025, strikerRadius=.032;
        public double darkTolerance=.66, whiteDelta=19, minAimConfidence=.19;
        public boolean bottom=true;
    }
    public static final class Scene {
        public final List<Physics.Disc> discs;
        public final int striker;
        public final double dx,dy,confidence;
        public final boolean hasAim;
        Scene(List<Physics.Disc> discs,int striker,double dx,double dy,double confidence,boolean aim){
            this.discs=discs;this.striker=striker;this.dx=dx;this.dy=dy;this.confidence=confidence;hasAim=aim;
        }
    }
    private static final class Candidate {
        double x,y,r,score;int kind;
        Candidate(double x,double y,double r,double score,int kind){this.x=x;this.y=y;this.r=r;this.score=score;this.kind=kind;}
    }
    private int[] labels=new int[0], queue=new int[0], luminance=new int[0], distances=new int[0];
    private static int lum(int c){return (77*(c>>16&255)+150*(c>>8&255)+29*(c&255))>>8;}
    private static int max3(int a,int b,int c){return Math.max(a,Math.max(b,c));}
    private static int min3(int a,int b,int c){return Math.min(a,Math.min(b,c));}
    private static boolean isOverlay(int c){int r=c>>16&255,g=c>>8&255,b=c&255;return r>g+32&&b>g+26&&b>110;}
    static int classify(int rgb,double bg, Settings s) {
        int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255,l=lum(rgb),span=max3(r,g,b)-min3(r,g,b);
        // Exclude the special magenta colour used by our own overlay.
        if(isOverlay(rgb))return 0;
        if(r>100&&r>1.32*g&&r>1.40*b&&span>55)return 3;
        if(l<bg*s.darkTolerance&&l<125&&span<95)return 1;
        if(l>Math.max(156,bg+s.whiteDelta)&&span<55)return 2;
        if(span>75&&((b>g+25&&b>r+22)||(g>r+23&&g>b+16)||(r>g+18&&g>b+40&&l>bg+15)))return 4;
        return 0;
    }
    public Scene analyze(int[] pixels,int size,Settings s){
        if(size<80||pixels.length<size*size)throw new IllegalArgumentException("invalid board image");
        int n=size*size;
        if(labels.length!=n){labels=new int[n];queue=new int[n];luminance=new int[n];distances=new int[n];}
        int[] hist=new int[256];int count=0;
        for(int y=size/8;y<size*7/8;y+=5)for(int x=size/8;x<size*7/8;x+=5){hist[lum(pixels[y*size+x])]++;count++;}
        int median=150, total=0;
        for(int i=0;i<256;i++){total+=hist[i];if(total>=count/2){median=i;break;}}
        for(int i=0;i<n;i++){luminance[i]=isOverlay(pixels[i])?median:lum(pixels[i]);labels[i]=classify(pixels[i],median,s);}
        ArrayList<Candidate> candidates=new ArrayList<>();
        double expected=s.coinRadius*size, str=s.strikerRadius*size;
        for(int start=0;start<n;start++){
            int cls=labels[start];if(cls==0)continue;
            int head=0,tail=1;queue[0]=start;labels[start]=0;
            int minX=size,minY=size,maxX=-1,maxY=-1;long sx=0,sy=0;
            while(head<tail){
                int p=queue[head++],x=p%size,y=p/size;
                minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);sx+=x;sy+=y;
                if(x>0&&labels[p-1]==cls){labels[p-1]=0;queue[tail++]=p-1;}
                if(x+1<size&&labels[p+1]==cls){labels[p+1]=0;queue[tail++]=p+1;}
                if(y>0&&labels[p-size]==cls){labels[p-size]=0;queue[tail++]=p-size;}
                if(y+1<size&&labels[p+size]==cls){labels[p+size]=0;queue[tail++]=p+size;}
            }
            double w=maxX-minX+1,h=maxY-minY+1,r=(w+h)/4.0;
            if(r<expected*.58)continue;
            if(r>str*1.65||w/h<.63||h/w<.63){
                // A connected region can hold multiple touching coins. Separate
                // circular distance-transform peaks, rather than discard the cluster.
                if(cls!=4 && tail>=expected*expected*2.0 && tail<=expected*expected*75)
                    splitCluster(pixels,size,s,cls,median,minX,minY,maxX,maxY,tail,candidates);
                continue;
            }
            double fill=tail/(w*h);
            if(fill<.40||fill>.97)continue;
            double cx=(double)sx/tail/size,cy=(double)sy/tail/size;
            if(cx<.065||cx>.935||cy<.065||cy>.935)continue;
            double symmetry=1-Math.abs(w-h)/Math.max(w,h);
            double radial=radialSupport(pixels,size,cx*size,cy*size,r,median,s,cls);
            if(radial<.50)continue;
            double cscore=symmetry*.27+radial*.50+Math.max(0,1-Math.abs(fill-.74)*2)*.23;
            candidates.add(new Candidate(cx,cy,r/size,cscore,cls));
        }
        candidates.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
        List<Physics.Disc> discs=new ArrayList<>();
        Candidate striker=null;double best=-1;
        for(Candidate c:candidates){
            boolean inBaseline=s.bottom?c.y>.72:c.y<.28;
            double rfit=Math.abs(c.r-s.strikerRadius)/s.strikerRadius;
            if(inBaseline&&rfit<.36&&(c.kind==4||c.r>s.coinRadius*1.10)){
                double baseline=s.bottom?.85:.15;
                double score=c.score-.65*rfit-.55*Math.abs(c.y-baseline)+(c.kind==4?.19:0);
                if(score>best){best=score;striker=c;}
            }
        }
        for(Candidate c:candidates){
            if(c==striker||c.kind==4||c.r<s.coinRadius*.65||c.r>s.coinRadius*1.38)continue;
            boolean duplicate=false;
            for(Physics.Disc d:discs)if(Math.hypot(c.x-d.x,c.y-d.y)<s.coinRadius*1.5){duplicate=true;break;}
            if(!duplicate&&discs.size()<19){int kind=c.kind==1?Physics.DARK:c.kind==2?Physics.LIGHT:Physics.QUEEN;
                discs.add(new Physics.Disc(c.x,c.y,s.coinRadius,kind));}
        }
        if(striker==null)return new Scene(discs,-1,0,0,0,false);
        int si=discs.size();discs.add(new Physics.Disc(striker.x,striker.y,s.strikerRadius,Physics.STRIKER));
        return findAim(discs,si,size,s);
    }
    private void splitCluster(int[] pixels,int n,Settings s,int cls,double median,int l,int t,int r,int b,int count,ArrayList<Candidate> candidates){
        if(l<1||t<1||r>=n-1||b>=n-1)return;
        double expected=s.coinRadius*n;
        if(r-l>expected*16||b-t>expected*16)return;
        for(int y=t-1;y<=b+1;y++)java.util.Arrays.fill(distances,y*n+l-1,y*n+r+2,0);
        for(int i=0;i<count;i++)distances[queue[i]]=10000;
        for(int y=t;y<=b;y++)for(int x=l;x<=r;x++){int p=y*n+x;if(distances[p]==0)continue;
            distances[p]=Math.min(distances[p],Math.min(Math.min(distances[p-1]+3,distances[p-n]+3),Math.min(distances[p-n-1]+4,distances[p-n+1]+4)));}
        for(int y=b;y>=t;y--)for(int x=r;x>=l;x--){int p=y*n+x;if(distances[p]==0)continue;
            distances[p]=Math.min(distances[p],Math.min(Math.min(distances[p+1]+3,distances[p+n]+3),Math.min(distances[p+n+1]+4,distances[p+n-1]+4)));}
        ArrayList<Candidate> peaks=new ArrayList<>();
        int threshold=(int)(expected*3*.68);
        for(int y=t;y<=b;y++)for(int x=l;x<=r;x++){
            int p=y*n+x,d=distances[p];if(d<threshold||d>expected*3*1.45)continue;
            if(d<distances[p-1]||d<distances[p+1]||d<distances[p-n]||d<distances[p+n])continue;
            double cx=(double)x/n,cy=(double)y/n;
            if(cx<.065||cx>.935||cy<.065||cy>.935)continue;
            double radial=radialSupport(pixels,n,x,y,expected,median,s,cls);
            if(radial<.80)continue;
            peaks.add(new Candidate(cx,cy,s.coinRadius,Math.min(.90,radial*.70+.20*Math.min(1,d/(expected*3))),cls));
        }
        peaks.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
        ArrayList<Candidate> chosen=new ArrayList<>();
        for(Candidate p:peaks){
            boolean dup=false;
            for(Candidate q:chosen)if(Math.hypot(p.x-q.x,p.y-q.y)<s.coinRadius*1.55){dup=true;break;}
            if(!dup&&chosen.size()<19)chosen.add(p);
        }
        candidates.addAll(chosen);
    }
    private double radialSupport(int[] rgb,int n,double x,double y,double r,double bg,Settings s,int cls){
        int hit=0;
        for(int k=0;k<16;k++){
            double a=2*Math.PI*k/16;
            int ix=(int)Math.round(x+.62*r*Math.cos(a)),iy=(int)Math.round(y+.62*r*Math.sin(a));
            if(ix>=0&&iy>=0&&ix<n&&iy<n&&classify(rgb[iy*n+ix],bg,s)==cls)hit++;
        }
        return hit/16.0;
    }
    private Scene findAim(List<Physics.Disc> discs,int si,int n,Settings s){
        Physics.Disc st=discs.get(si);
        double cx=st.x*n,cy=st.y*n;
        int nAngles=181;
        double[] scores=new double[nAngles];
        int[] support=new int[nAngles];
        // Rays point toward the far side, allowing almost-horizontal shots.
        for(int i=0;i<nAngles;i++){
            double angle=(s.bottom?-Math.PI:0)+Math.PI*i/(nAngles-1);
            double ux=Math.cos(angle),uy=Math.sin(angle);double sum=0;int valid=0,strong=0;
            double step=Math.max(2,n*.006);
            for(double dist=st.r*n+step*2;dist<n*.40;dist+=step){
                double x=cx+ux*dist,y=cy+uy*dist;
                if(x<n*.07||x>n*.93||y<n*.07||y>n*.93)break;
                boolean blocked=false;
                for(int j=0;j<discs.size();j++)if(j!=si){
                    Physics.Disc d=discs.get(j);
                    if(Math.hypot(x-d.x*n,y-d.y*n)<d.r*n+step*1.5){blocked=true;break;}
                }
                if(blocked)break;
                double lateral=Math.max(3,n*.011);
                double left=sample(x-uy*lateral,y+ux*lateral,n),right=sample(x+uy*lateral,y-ux*lateral,n);
                double center=Math.max(sample(x,y,n),Math.max(sample(x-uy,y+ux,n),sample(x+uy,y-ux,n)));
                double diff=center-Math.max(left,right);
                // A bright thin guide must contrast with both neighbors.
                double response=Math.max(0,Math.min(1,(diff-12)/75.0));
                if(response>.20)strong++;sum+=response;valid++;
            }
            scores[i]=valid>=7?sum/valid*Math.min(1,strong/6.0):0;
            support[i]=strong;
        }
        int best=0;for(int i=1;i<nAngles;i++)if(scores[i]>scores[best])best=i;
        double rival=0;
        for(int i=0;i<nAngles;i++)if(Math.abs(i-best)>6)rival=Math.max(rival,scores[i]);
        boolean found=scores[best]>=s.minAimConfidence&&support[best]>=5&&scores[best]-rival>.045;
        double offset=0;
        if(best>0&&best<nAngles-1){double l=scores[best-1],m=scores[best],r=scores[best+1],d=l-2*m+r;if(Math.abs(d)>1e-5)offset=Math.max(-.5,Math.min(.5,.5*(l-r)/d));}
        double angle=(s.bottom?-Math.PI:0)+Math.PI*(best+offset)/(nAngles-1);
        return new Scene(discs,si,Math.cos(angle),Math.sin(angle),scores[best],found);
    }
    private int sample(double x,double y,int n){int ix=(int)Math.round(x),iy=(int)Math.round(y);if(ix<0||iy<0||ix>=n||iy>=n)return 0;return luminance[iy*n+ix];}
}
