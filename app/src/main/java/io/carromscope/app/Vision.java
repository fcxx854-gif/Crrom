package io.carromscope.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Local, conservative computer vision on an automatically located square board.
 * No screenshots leave the phone. Thresholds are configurable; the detector
 * intentionally refuses shots it cannot identify instead of guessing. */
public final class Vision {
    public static final class Settings {
        public double coinRadius=.025, strikerRadius=.032;
        public double darkTolerance=.66, whiteDelta=19, minAimConfidence=.19;
        @Deprecated public boolean bottom=true; // direction is inferred from the detected striker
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
    private int[] labels=new int[0], queue=new int[0], luminance=new int[0], distances=new int[0], votes=new int[0];
    private int[] frameRgb;
    private int warmProfileFrames;
    private Candidate lastWarmStriker;
    private Scene locked;
    private int skipped;
    public void reset(){warmProfileFrames=0;lastWarmStriker=null;locked=null;skipped=0;}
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
        frameRgb=pixels;
        if(locked!=null&&skipped<15&&rackVisible(locked,pixels,size)){
            skipped++;
            return findAim(locked.discs,locked.striker,size,s);
        }
        skipped=0;
        Scene wood=woodScene(pixels,size,s);
        if(wood!=null){
            locked=wood.striker>=0&&wood.discs.size()>1?wood:null;
            return wood;
        }
        locked=null;
        if(luminance.length!=n||labels.length!=n){labels=new int[n];queue=new int[n];luminance=new int[n];distances=new int[n];votes=new int[n];}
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
        // A second, shape-based detector catches patterned discs/strikers when
        // their interiors do not form one connected color component.
        addCircularCandidates(pixels,size,s,median,candidates);
        candidates.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
        List<Physics.Disc> discs=new ArrayList<>();
        Candidate striker=null;double best=-1;
        for(Candidate c:candidates){
            boolean inBaseline=c.y>.69||c.y<.31;
            double rfit=Math.abs(c.r-s.strikerRadius)/s.strikerRadius;
            if(inBaseline&&rfit<.40&&c.kind==4&&c.r>s.coinRadius*1.08){
                double baseline=c.y>.5?.84:.16;
                double score=c.score-.65*rfit-.55*Math.abs(c.y-baseline)+(c.kind==4?.19:0);
                if(score>best){best=score;striker=c;}
            }
        }
        for(Candidate c:candidates){
            if(c==striker||c.kind==4||c.r<s.coinRadius*.65||c.r>s.coinRadius*1.38)continue;
            if(striker!=null&&Math.hypot(c.x-striker.x,c.y-striker.y)<Math.max(c.r,striker.r)*1.2)continue;
            boolean duplicate=false;
            for(Physics.Disc d:discs)if(Math.hypot(c.x-d.x,c.y-d.y)<s.coinRadius*1.5){duplicate=true;break;}
            if(!duplicate&&discs.size()<19){int kind=c.kind==1?Physics.DARK:c.kind==2?Physics.LIGHT:Physics.QUEEN;
                discs.add(new Physics.Disc(c.x,c.y,s.coinRadius,kind));}
        }
        if(striker==null)return new Scene(fitDiscs(discs,pixels,size,s),-1,0,0,0,false);
        int si=discs.size();discs.add(new Physics.Disc(striker.x,striker.y,s.strikerRadius,Physics.STRIKER));
        return findAim(fitDiscs(discs,pixels,size,s),si,size,s);
    }
    // On the observed wooden board, real coins have neutral dark/ivory centers
    // and a strong circular boundary. Flat orange markings are not coins.
    private static int woodKind(int rgb){
        if(isOverlay(rgb))return 0;
        int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255,l=lum(rgb),span=max3(r,g,b)-min3(r,g,b);
        if(l<113&&span<60)return 1;
        if(l>158&&span<72&&r-g<38&&g-b<37)return 2;
        if(r>118&&r>1.65*g&&r>1.45*b&&g<105&&b>r*.14&&span>65)return 3;
        return 0;
    }
    private static boolean hot(int c){
        int r=c>>16&255,g=c>>8&255,b=c&255;
        return !isOverlay(c)&&r>130&&r-g>65&&r-b>82;
    }
    private final static double[] COS=new double[16],SIN=new double[16];
    static {for(int i=0;i<16;i++){COS[i]=Math.cos(i*Math.PI/8);SIN[i]=Math.sin(i*Math.PI/8);}}
    private static double coinScore(int[] im,int n,int x,int y,double rad,int kind){
        int inn=0,outer=0,contrast=0;double strength=0;
        for(int i=0;i<16;i++){
            int in=at(im,n,x+COS[i]*rad*.43,y+SIN[i]*rad*.43);
            int mid=at(im,n,x+COS[i]*rad*.74,y+SIN[i]*rad*.74);
            int out=at(im,n,x+COS[i]*rad*1.19,y+SIN[i]*rad*1.19);
            if(woodKind(in)==kind)inn++;
            if(woodKind(out)!=kind&&!isOverlay(out))outer++;
            int diff=colorDistance(mid,out);
            if(diff>=19)contrast++;
            strength+=Math.min(75,diff);
        }
        if(inn<12||outer<9||contrast<8)return 0;
        return .42*inn/16+.26*outer/16+.21*contrast/16+.11*strength/(16*75);
    }
    // Check the interior, away from both the drawn outline and the animated center.
    private static boolean warmRing(int[] im,int n,double x,double y,double r){
        int warm=0,red=0;
        for(int i=0;i<16;i++){
            int a=at(im,n,x+COS[i]*r*.64,y+SIN[i]*r*.64);
            if(hot(a))warm++;
            if((a>>16&255)-(a>>8&255)>85&&(a&255)>15)red++;
        }
        return warm>=10&&red>=4;
    }
    private static boolean rackVisible(Scene scene,int[] im,int n){
        for(Physics.Disc d:scene.discs){
            double x=d.x*n-.5,y=d.y*n-.5,r=d.r*n;
            if(d.kind==Physics.STRIKER){
                if(!warmRing(im,n,x,y,r))return false;
                // A displaced striker uncovers one edge even if its center remains warm.
                int outside=0;
                for(int i=0;i<16;i++)if(hot(at(im,n,x+COS[i]*r*1.16,y+SIN[i]*r*1.16)))outside++;
                if(outside>=5)return false;
                // Follow the luminous hub promptly when the player slides the striker.
                int count=0;double sx=0,sy=0;
                int range=(int)(r*.68);
                for(int j=-range;j<=range;j++)for(int i=-range;i<=range;i++){
                    int c=at(im,n,x+i,y+j);
                    if(lum(c)>220&&(c&255)>150&&!isOverlay(c)){sx+=i;sy+=j;count++;}
                }
                if(count>=5&&Math.hypot(sx/count,sy/count)>r*.19)return false;
                continue;
            }
            int same=0,visible=0;
            for(int i=0;i<16;i++){
                int a=at(im,n,x+COS[i]*r*.57,y+SIN[i]*r*.57);
                if(isOverlay(a))continue;
                visible++;if(woodKind(a)==d.kind+1)same++;
            }
            if(visible<8||same*10<visible*6)return false;
        }
        return true;
    }
    private Candidate hotStriker(int[] im,int n,Settings s){
        Candidate best=null;
        int minX=(int)(n*.16),maxX=(int)(n*.84);
        double[] radii={s.strikerRadius*n,s.strikerRadius*n*1.13};
        for(int y=(int)(n*.10);y<n*.90;y++){
            double baseline=Math.min(Math.abs(y/(double)n-.16),Math.abs(y/(double)n-.84));
            if(baseline>.065)continue;
            for(int x=minX;x<=maxX;x++){
                int center=im[y*n+x];
                boolean brightCenter=lum(center)>=208&&!isOverlay(center);
                boolean nearPrior=lastWarmStriker!=null&&warmProfileFrames>0
                        &&Math.abs(y/(double)n-lastWarmStriker.y)<.036
                        &&Math.abs(x/(double)n-lastWarmStriker.x)<.095;
                if(!brightCenter&&(!nearPrior||isOverlay(center)||!hot(center)))continue;
                for(double radius:radii){
                    int heat=0,edge=0,bright=0,deepRed=0;double innerMin=255,innerMax=0;
                    for(int i=0;i<16;i++){
                        int a=at(im,n,x+COS[i]*radius*.57,y+SIN[i]*radius*.57);
                        int b=at(im,n,x+COS[i]*radius*.80,y+SIN[i]*radius*.80);
                        int c=at(im,n,x+COS[i]*radius*1.21,y+SIN[i]*radius*1.21);
                        if(hot(a)||hot(b))heat++;
                        int ac=a>>16&255,ag=a>>8&255,ab=a&255;
                        if(ac>120&&ac-ag>100&&ac-ab>80)deepRed++;
                        innerMin=Math.min(innerMin,lum(a));innerMax=Math.max(innerMax,lum(a));
                        if(colorDistance(b,c)>24)edge++;
                        if(lum(at(im,n,x+COS[i]*radius*.22,y+SIN[i]*radius*.22))>180)bright++;
                    }
                    boolean primary=brightCenter&&heat>=8&&bright>=9&&edge>=5;
                    boolean fallback=nearPrior&&heat>=10&&edge>=7&&deepRed>=5&&innerMax-innerMin>=40;
                    if(!primary&&!fallback)continue;
                    double score=.46*heat/16+.27*bright/16+.18*edge/16+.09*(1-baseline/.065);
                    if(!primary)score-=.12+Math.hypot(x/(double)n-lastWarmStriker.x,y/(double)n-lastWarmStriker.y)*.45;
                    Candidate test=new Candidate(x/(double)n,y/(double)n,radius/n,score,4);
                    if(best==null||score>best.score)best=test;
                }
            }
        }
        return best;
    }
    // Reconstruct the firing point independently of the artwork on the striker.
    // Compact white islands vote for a line. Require both a baseline intersection
    // and contrast around a striker-sized circle before accepting that line.
    private Candidate guideOrigin(int[] im,int n,Settings s){
        if(labels.length!=im.length){labels=new int[im.length];queue=new int[im.length];}
        for(int i=0;i<n*n;i++){
            int c=im[i],r=c>>16&255,g=c>>8&255,b=c&255;
            labels[i]=r>=224&&g>=221&&b>=209&&max3(r,g,b)-min3(r,g,b)<35?1:0;
        }
        double[] x=new double[80],y=new double[80];int count=0;
        for(int i=0;i<n*n;i++){
            if(labels[i]==0)continue;
            int head=0,t=1,left=n,right=0,top=n,bottom=0;long sx=0,sy=0;
            queue[0]=i;labels[i]=0;
            while(head<t){
                int p=queue[head++],u=p%n,v=p/n;sx+=u;sy+=v;
                left=Math.min(left,u);right=Math.max(right,u);top=Math.min(top,v);bottom=Math.max(bottom,v);
                if(u>0&&labels[p-1]!=0){labels[p-1]=0;queue[t++]=p-1;}
                if(u<n-1&&labels[p+1]!=0){labels[p+1]=0;queue[t++]=p+1;}
                if(v>0&&labels[p-n]!=0){labels[p-n]=0;queue[t++]=p-n;}
                if(v<n-1&&labels[p+n]!=0){labels[p+n]=0;queue[t++]=p+n;}
            }
            int w=right-left+1,h=bottom-top+1;
            if(t<2||Math.max(w,h)>.019*n||Math.max(w,h)>2*Math.min(w,h)||t<.46*w*h)continue;
            if(count==x.length)return null;
            x[count]=(double)sx/t;y[count++]=(double)sy/t;
        }
        int best=4;double slope=0,intercept=0,lo=0,hi=0;
        for(int i=0;i<count;i++)for(int j=i+1;j<count;j++){
            double dx=x[j]-x[i],dy=y[j]-y[i],len=Math.hypot(dx,dy);
            if(len<n*.11||Math.abs(dy)<len*.24)continue;
            double sx=0,sy=0,sxy=0,syy=0,a=n,b=0;int m=0;
            for(int k=0;k<count;k++){
                if(Math.abs((x[k]-x[i])*dy-(y[k]-y[i])*dx)>len*Math.max(1.2,n*.003))continue;
                sx+=x[k];sy+=y[k];sxy+=x[k]*y[k];syy+=y[k]*y[k];m++;
                a=Math.min(a,y[k]);b=Math.max(b,y[k]);
            }
            if(m<=best)continue;
            best=m;slope=(m*sxy-sx*sy)/(m*syy-sy*sy);intercept=(sx-slope*sy)/m;lo=a;hi=b;
        }
        if(best<5)return null;
        Candidate result=null;
        for(int side=0;side<2;side++){
            double cy=(side==0?.158:.842)*n-.5,cx=intercept+slope*cy;
            double gap=(side==0?lo-cy:cy-hi)*Math.hypot(1,slope)/n;
            if(gap<.038||gap>.36||cx<.13*n||cx>.87*n)continue;
            double rad=n*s.strikerRadius*1.09;
            for(int v=-3;v<=3;v++)for(int u=-4;u<=4;u++){
                double px=cx+u,py=cy+v;
                int edges=0;double strength=0;
                for(int k=0;k<16;k++){
                    int inner=at(im,n,px+COS[k]*rad*.83,py+SIN[k]*rad*.83);
                    int outer=at(im,n,px+COS[k]*rad*1.18,py+SIN[k]*rad*1.18);
                    if(isOverlay(inner)||isOverlay(outer))continue;
                    int delta=colorDistance(inner,outer);
                    if(delta>=22)edges++;
                    strength+=Math.min(delta,70);
                }
                double score=edges+strength/112.-.35*Math.hypot(u,v)-gap*3;
                if(edges>=10&&(result==null||score>result.score))result=new Candidate(px/n,py/n,rad/n,score,4);
            }
        }
        return result;
    }
    // Keep touching coins but discard fragments inside the selected striker.
    static Scene placeStriker(List<Physics.Disc> source,double x,double y,double radius){
        ArrayList<Physics.Disc> rack=new ArrayList<>();
        for(Physics.Disc d:source)if(d.kind!=Physics.STRIKER&&Math.hypot(d.x-x,d.y-y)>=.88*(radius+d.r))rack.add(d);
        rack.add(new Physics.Disc(x,y,radius,Physics.STRIKER));
        return new Scene(rack,rack.size()-1,0,0,0,false);
    }
    private Scene woodScene(int[] im,int n,Settings s){
        Candidate striker=hotStriker(im,n,s);
        Candidate inferred=guideOrigin(im,n,s);
        if(inferred!=null&&(striker==null||Math.hypot(striker.x-inferred.x,striker.y-inferred.y)>.014))striker=inferred;
        if(lastWarmStriker!=null&&warmProfileFrames>0){
            Candidate prior=lastWarmStriker;
            if((striker==null||striker.score<.74||Math.hypot(striker.x-prior.x,striker.y-prior.y)<.005)
                    &&warmRing(im,n,prior.x*n,prior.y*n,prior.r*n))striker=prior;
        }
        if(striker==null){
            if(warmProfileFrames<=0){lastWarmStriker=null;return null;}
            warmProfileFrames--;
        }else{warmProfileFrames=15;lastWarmStriker=striker;}
        ArrayList<Candidate> all=new ArrayList<>();
        double expected=s.coinRadius*n;
        int margin=Math.max(4,(int)(n*.035));
        double[] factors={.90,1.03,1.14};
        for(int y=margin;y<n-margin;y+=2)for(int x=margin;x<n-margin;x+=2){
            int k=woodKind(im[y*n+x]);if(k==0)continue;
            Candidate exclusion=striker!=null?striker:lastWarmStriker;
            if(exclusion!=null&&Math.hypot(x-exclusion.x*n,y-exclusion.y*n)<exclusion.r*n+expected*.55)continue;
            int core=0;
            for(int j=0;j<4;j++)if(woodKind(at(im,n,x+COS[j*4]*expected*.25,y+SIN[j*4]*expected*.25))==k)core++;
            if(core<3)continue;
            Candidate best=null;
            for(double f:factors){
                double radius=expected*f,score=coinScore(im,n,x,y,radius,k);
                if(score>=.73&&(best==null||score>best.score))best=new Candidate(x/(double)n,y/(double)n,radius/n,score,k);
            }
            if(best!=null)all.add(best);
        }
        all.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
        ArrayList<Physics.Disc> discs=new ArrayList<>();
        for(Candidate c:all){
            boolean nearPocket=(c.x<.10||c.x>.90)&&(c.y<.10||c.y>.90);
            if(nearPocket&&Math.hypot(Math.min(c.x,1-c.x)-.043,Math.min(c.y,1-c.y)-.043)<.044)continue;
            boolean duplicate=false;
            for(Physics.Disc d:discs)if(Math.hypot(c.x-d.x,c.y-d.y)<s.coinRadius*1.55){duplicate=true;break;}
            if(duplicate||discs.size()>=19)continue;
            // Refine the center within two pixels to remove coarse grid bias.
            Candidate refine=c;
            int x=(int)Math.round(c.x*n),y=(int)Math.round(c.y*n);
            for(int dy=-2;dy<=2;dy++)for(int dx=-2;dx<=2;dx++){
                if(woodKind(at(im,n,x+dx,y+dy))!=c.kind)continue;
                double score=coinScore(im,n,x+dx,y+dy,c.r*n,c.kind);
                if(score>refine.score)refine=new Candidate((x+dx)/(double)n,(y+dy)/(double)n,c.r,score,c.kind);
            }
            int kind=refine.kind==1?Physics.DARK:refine.kind==2?Physics.LIGHT:Physics.QUEEN;
            discs.add(new Physics.Disc(refine.x,refine.y,refine.r,kind));
        }
        if(striker==null)return new Scene(fitDiscs(discs,im,n,s),-1,0,0,0,false);
        int si=discs.size();discs.add(new Physics.Disc(striker.x,striker.y,Math.max(striker.r,s.strikerRadius*1.10),Physics.STRIKER));
        return findAim(fitDiscs(discs,im,n,s),si,n,s);
    }
    // Measure the exterior circular edge rather than drawing the coarse radius
    // guessed during candidate detection. Reject occluded/painted spokes and
    // robustly solve for center and radius with subpixel radial sampling.
    private static final int SPOKES=32;
    private static final double[] EDGE_X=new double[SPOKES],EDGE_Y=new double[SPOKES];
    static {for(int i=0;i<SPOKES;i++){double a=2*Math.PI*i/SPOKES;EDGE_X[i]=Math.cos(a);EDGE_Y[i]=Math.sin(a);}}
    private static List<Physics.Disc> fitDiscs(List<Physics.Disc> found,int[] im,int n,Settings s){
        ArrayList<Physics.Disc> out=new ArrayList<>(found.size());
        for(int i=0;i<found.size();i++){
            Physics.Disc d=found.get(i);
            double nominal=(d.kind==Physics.STRIKER?s.strikerRadius:s.coinRadius)*n;
            double cx=d.x*n,cy=d.y*n,r=Math.max(nominal*.82,Math.min(nominal*1.18,d.r*n));
            double origX=cx,origY=cy,origR=r;
            ArrayList<Physics.Disc> neighbors=new ArrayList<>();
            for(int j=0;j<found.size();j++)if(j!=i){Physics.Disc other=found.get(j);if(Math.hypot(other.x-d.x,other.y-d.y)*n<nominal*2.9+other.r*n)neighbors.add(other);}
            double minR=nominal*(d.kind==Physics.STRIKER?.83:.80),maxR=nominal*(d.kind==Physics.STRIKER?1.23:1.18);
            for(int iteration=0;iteration<2;iteration++){
                double[] radii=new double[SPOKES],weights=new double[SPOKES];
                int count=0;
                for(int k=0;k<SPOKES;k++){
                    double ux=EDGE_X[k],uy=EDGE_Y[k],best=-1,dist=0;
                    for(double q=Math.max(minR,r-nominal*.25);q<=Math.min(maxR,r+nominal*.25)+.01;q+=.45){
                        double x=cx+ux*q,y=cy+uy*q;
                        if(x<2||y<2||x>=n-2||y>=n-2)continue;
                        boolean blocked=false;
                        for(Physics.Disc other:neighbors){
                            double ax=x-other.x*n,ay=y-other.y*n;
                            if(ax*ax+ay*ay<other.r*other.r*n*n*.90){blocked=true;break;}
                        }
                        if(blocked)continue;
                        int a=at(im,n,cx+ux*(q-1.0),cy+uy*(q-1.0)),b=at(im,n,cx+ux*(q+1.0),cy+uy*(q+1.0));
                        if(isOverlay(a)||isOverlay(b)||isOverlay(at(im,n,x,y)))continue;
                        double gradient=colorDistance(a,b);
                        // Prefer the exterior of a dark or ivory disc over its inner decorative rings.
                        if(d.kind==Physics.DARK&&lum(b)<lum(a)+5)gradient*=.25;
                        if(d.kind==Physics.LIGHT&&woodKind(a)!=2&&woodKind(b)==2)gradient*=.38;
                        double quality=gradient-3.4*Math.abs(q-r);
                        if(quality>best){best=quality;dist=q;}
                    }
                    if(best>=11){radii[k]=dist;weights[k]=Math.min(55,best);count++;}
                }
                if(count<17)break;
                double[] fit=solveCircle(radii,weights,r,null);
                if(fit==null)break;
                double[] errors=new double[count];int e=0;
                for(int k=0;k<SPOKES;k++)if(weights[k]>0)errors[e++]=Math.abs(radii[k]-r-fit[0]*EDGE_X[k]-fit[1]*EDGE_Y[k]-fit[2]);
                java.util.Arrays.sort(errors);
                double tolerance=Math.max(.85,errors[count/2]*2.2);
                double[] refined=solveCircle(radii,weights,r,new double[]{fit[0],fit[1],fit[2],tolerance});
                if(refined!=null)fit=refined;
                double dx=Math.max(-2.2,Math.min(2.2,fit[0])),dy=Math.max(-2.2,Math.min(2.2,fit[1]));
                double nr=Math.max(minR,Math.min(maxR,r+fit[2]));
                if(Math.hypot(cx+dx-origX,cy+dy-origY)>nominal*.39||Math.abs(nr-origR)>nominal*.27)break;
                cx+=dx;cy+=dy;r=nr;
            }
            // Blend the fitted rim with the centroid of the visible face.
            // This reduces bias from the drop shadow below an ivory disc.
            if(d.kind==Physics.LIGHT||d.kind==Physics.DARK||d.kind==Physics.STRIKER){
                boolean hub=d.kind==Physics.STRIKER;
                double area=0,sx=0,sy=0,limit=(hub?.55:1.09)*r;
                for(int yy=Math.max(0,(int)(cy-limit));yy<=Math.min(n-1,cy+limit);yy++)
                    for(int xx=Math.max(0,(int)(cx-limit));xx<=Math.min(n-1,cx+limit);xx++){
                        double dx=xx-cx,dy=yy-cy;
                        if(dx*dx+dy*dy>limit*limit)continue;
                        int rgb=im[yy*n+xx];
                        if(isOverlay(rgb))continue;
                        if(hub?(lum(rgb)<222||(rgb&255)<155):woodKind(rgb)!=d.kind+1)continue;
                        area++;sx+=dx;sy+=dy;
                    }
                if(area>(hub?.055:1.35)*r*r&&Math.hypot(sx,sy)<area*r*.23){
                    double weight=hub?.8:d.kind==Physics.LIGHT?.84:.57;
                    cx+=weight*sx/area;cy+=weight*sy/area;
                }
            }
            // A lower cast shadow can be classified as part of a dark rim.
            // Only compensate when the band below is darker than the opposite band.
            if(d.kind==Physics.DARK){
                int shadow=0;
                for(int k=-4;k<=4;k++){
                    double u=k*.15,off=r*Math.sqrt(1-u*u)*1.10;
                    int above=at(im,n,cx+u*r,cy-off),below=at(im,n,cx+u*r,cy+off);
                    if(!isOverlay(above)&&!isOverlay(below)&&lum(above)-lum(below)>24)shadow++;
                }
                if(shadow>=5)cy-=r*.046;
            }
            // Pixel index i corresponds to the center of sample i, not the left/top corner.
            out.add(new Physics.Disc((cx+.5)/n,(cy+.5)/n,r/n,d.kind,d.mass));
        }
        // Coins in a rack share a physical diameter; partial occlusions should
        // not shrink one coin or inflate another. Use the measured median, never
        // the old fixed marker padding. The striker is measured separately.
        double[] sizes=new double[out.size()];int coins=0;
        for(Physics.Disc d:out)if(d.kind!=Physics.STRIKER)sizes[coins++]=d.r;
        if(coins>=3){
            java.util.Arrays.sort(sizes,0,coins);double median=sizes[coins/2];
            for(int i=0;i<out.size();i++){Physics.Disc d=out.get(i);if(d.kind==Physics.STRIKER)continue;
                double rr=Math.max(median*.95,Math.min(median*1.05,d.r*.35+median*.65));
                out.set(i,new Physics.Disc(d.x,d.y,rr,d.kind,d.mass));
            }
        }
        return out;
    }
    private static double[] solveCircle(double[] radii,double[] weights,double base,double[] trim){
        double[][] m=new double[3][4];int count=0;int quadrants=0;
        for(int k=0;k<SPOKES;k++){
            double weight=weights[k];if(weight<=0)continue;
            double x=EDGE_X[k],y=EDGE_Y[k],value=radii[k]-base;
            if(trim!=null&&Math.abs(value-trim[0]*x-trim[1]*y-trim[2])>trim[3])continue;
            double[] row={x,y,1};count++;quadrants|=1<<(k/(SPOKES/4));
            for(int i=0;i<3;i++){for(int j=0;j<3;j++)m[i][j]+=weight*row[i]*row[j];m[i][3]+=weight*row[i]*value;}
        }
        if(count<15||Integer.bitCount(quadrants)<4)return null;
        for(int k=0;k<3;k++){
            int p=k;for(int j=k+1;j<3;j++)if(Math.abs(m[j][k])>Math.abs(m[p][k]))p=j;
            if(Math.abs(m[p][k])<1e-6)return null;
            double[] swap=m[k];m[k]=m[p];m[p]=swap;
            double v=m[k][k];for(int j=k;j<4;j++)m[k][j]/=v;
            for(int i=0;i<3;i++)if(i!=k){double z=m[i][k];for(int j=k;j<4;j++)m[i][j]-=z*m[k][j];}
        }
        return new double[]{m[0][3],m[1][3],m[2][3]};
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
    private static int colorDistance(int a,int b){
        return (Math.abs((a>>16&255)-(b>>16&255))+Math.abs((a>>8&255)-(b>>8&255))+Math.abs((a&255)-(b&255)))/3;
    }
    private static int channel(int p,int shift){return p>>shift&255;}
    private static int at(int[] p,int n,double x,double y){
        int i=(int)Math.round(x),j=(int)Math.round(y);if(i<0||j<0||i>=n||j>=n)return 0;
        return p[j*n+i];
    }
    private void addCircularCandidates(int[] rgb,int n,Settings s,double bg,ArrayList<Candidate> candidates){
        java.util.Arrays.fill(votes,0);
        double coin=s.coinRadius*n,str=s.strikerRadius*n;
        int[] radii={(int)Math.round(coin*.85),(int)Math.round(coin),(int)Math.round(coin*1.16),(int)Math.round(str),(int)Math.round(str*1.12)};
        int margin=(int)(n*.055);
        for(int y=margin;y<n-margin;y++)for(int x=margin;x<n-margin;x++){
            int p=y*n+x;
            if(isOverlay(rgb[p]))continue;
            int gx=0,gy=0,best=0;
            for(int shift=0;shift<=16;shift+=8){
                int dx=channel(rgb[p+1],shift)-channel(rgb[p-1],shift);
                int dy=channel(rgb[p+n],shift)-channel(rgb[p-n],shift);
                int m=dx*dx+dy*dy;if(m>best){best=m;gx=dx;gy=dy;}
            }
            if(best<34*34)continue;
            double scale=1/Math.sqrt(best),ux=gx*scale,uy=gy*scale;
            for(int radius:radii){
                if(radius<4)continue;
                for(int sign=-1;sign<=1;sign+=2){
                    int xx=(int)Math.round(x+sign*radius*ux),yy=(int)Math.round(y+sign*radius*uy);
                    if(xx>margin&&xx<n-margin&&yy>margin&&yy<n-margin)votes[yy*n+xx]++;
                }
            }
        }
        ArrayList<Candidate> extra=new ArrayList<>();
        for(int y=margin;y<n-margin;y++)for(int x=margin;x<n-margin;x++){
            int p=y*n+x,v=votes[p];if(v<10||v<votes[p-1]||v<votes[p+1]||v<votes[p-n]||v<votes[p+n])continue;
            double cx=(double)x/n,cy=(double)y/n;
            boolean duplicate=false;
            for(Candidate c:candidates)if(Math.hypot(cx-c.x,cy-c.y)<Math.min(c.r,s.coinRadius)*.9){duplicate=true;break;}
            if(duplicate)continue;
            Candidate bestShape=null;
            for(int radius:radii){
                if(radius<4)continue;
                int good=0;double sum=0,insideLum=0,outsideLum=0;int[] kinds=new int[5];
                for(int k=0;k<20;k++){
                    double a=2*Math.PI*k/20,ux=Math.cos(a),uy=Math.sin(a);
                    int inner=at(rgb,n,x+ux*radius*.72,y+uy*radius*.72);
                    int outer=at(rgb,n,x+ux*radius*1.22,y+uy*radius*1.22);
                    if(isOverlay(inner)||isOverlay(outer))continue;
                    int c=colorDistance(inner,outer);if(c>20)good++;
                    sum+=Math.min(c,95);insideLum+=lum(inner);outsideLum+=lum(outer);
                    kinds[classify(inner,bg,s)]++;
                }
                if(good<13||sum/20<26)continue;
                int cls=0;for(int k=1;k<5;k++)if(kinds[k]>kinds[cls])cls=k;
                double relative=(insideLum-outsideLum)/20;
                boolean inBaseline=cy>.69||cy<.31;
                boolean likelyStriker=inBaseline&&radius>coin*1.12&&Math.abs(radius-str)<str*.38&&cls==4;
                if(likelyStriker)cls=4;
                else if(cls==0){if(relative>14)cls=2;else if(relative<-18)cls=1;else continue;}
                if(cls==4&&!likelyStriker)continue;
                double quality=.56+good/20.0*.22+Math.min(.16,sum/20/400);
                Candidate c=new Candidate(cx,cy,radius/(double)n,quality,cls);
                if(bestShape==null||quality>bestShape.score)bestShape=c;
            }
            if(bestShape!=null)extra.add(bestShape);
        }
        extra.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
        for(Candidate c:extra){
            boolean dup=false;for(Candidate other:candidates)
                if(Math.hypot(c.x-other.x,c.y-other.y)<Math.max(c.r,other.r)*1.25){dup=true;break;}
            if(!dup&&candidates.size()<30)candidates.add(c);
        }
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
    // Independent vote from white points: a clear run can start well beyond
    // the arrow. Count distinct distances so one bright coin cannot win.
    private final long[] pointBins=new long[181];
    private double dottedAngle(List<Physics.Disc> discs,int si,int n){
        java.util.Arrays.fill(pointBins,0L);
        Physics.Disc st=discs.get(si);double cx=st.x*n-.5,cy=st.y*n-.5;
        boolean bottom=st.y>.5;
        for(int y=3;y<n-3;y++){
            double dy=y-cy;if(bottom?dy>=0:dy<=0)continue;
            for(int x=3;x<n-3;x++){
                int c=frameRgb[y*n+x];int b=c&255,g=c>>8&255,r=c>>16&255;
                if(b<201||g<215||r<214||max3(r,g,b)-min3(r,g,b)>40)continue;
                double dx=x-cx,dist=Math.hypot(dx,dy);
                if(dist<n*.065||dist>n*.76)continue;
                boolean coin=false;
                for(Physics.Disc d:discs){
                    double ax=x+.5-d.x*n,ay=y+.5-d.y*n,rad=d.r*n+2;
                    if(ax*ax+ay*ay<rad*rad){coin=true;break;}
                }
                if(coin)continue;
                int k=(int)Math.round(Math.toDegrees(Math.atan2(dy,dx))+(bottom?180:0));
                long mask=1L<<(int)(dist*60/n);
                for(int j=Math.max(0,k-1);j<=Math.min(180,k+1);j++)pointBins[j]|=mask;
            }
        }
        int top=0,score=0;
        for(int j=2;j<179;j++){int count=Long.bitCount(pointBins[j]);if(count>score){top=j;score=count;}}
        if(score<6)return Double.NaN;
        long bits=pointBins[top];
        if(63-Long.numberOfLeadingZeros(bits)-Long.numberOfTrailingZeros(bits)<7)return Double.NaN;
        for(int j=2;j<179;j++)if(Math.abs(j-top)>5&&Long.bitCount(pointBins[j])>=score-1)return Double.NaN;
        return refineGuide(Math.toRadians(top-(bottom?180:0)),discs,si,n);
    }
    private Scene findAim(List<Physics.Disc> discs,int si,int n,Settings s){
        Physics.Disc st=discs.get(si);
        double cx=st.x*n-.5,cy=st.y*n-.5;
        boolean bottom=st.y>.5;
        for(Physics.Disc d:discs)if(d!=st&&Math.hypot(d.x-st.x,d.y-st.y)<.88*(d.r+st.r)){
            Scene clean=placeStriker(discs,st.x,st.y,st.r);
            discs=clean.discs;si=clean.striker;break;
        }
        double dots=dottedAngle(discs,si,n);
        if(Double.isFinite(dots))return new Scene(discs,si,Math.cos(dots),Math.sin(dots),.90,true);
        int nAngles=181;
        double[] scores=new double[nAngles];
        int[] support=new int[nAngles];
        for(int i=0;i<nAngles;i++){
            double angle=(bottom?-Math.PI:0)+Math.PI*i/(nAngles-1);
            double ux=Math.cos(angle),uy=Math.sin(angle);
            // The baseline itself is not an aiming guide.
            if(Math.abs(uy)<.035)continue;
            double step=Math.max(2,n*.0055),sum=0,best=0;int valid=0,strong=0,bestStrong=0;
            for(double dist=st.r*n+step;dist<n*.57;dist+=step){
                double x=cx+ux*dist,y=cy+uy*dist;
                if(x<n*.06||x>n*.94||y<n*.06||y>n*.94)break;
                boolean blocked=false;
                for(int j=0;j<discs.size();j++)if(j!=si){
                    Physics.Disc d=discs.get(j);
                    if(Math.hypot(x-(d.x*n-.5),y-(d.y*n-.5))<d.r*n+step*.7){blocked=true;break;}
                }
                if(blocked)break;
                double lateral=Math.max(3,n*.012);
                int l=at(frameRgb,n,x-uy*lateral,y+ux*lateral);
                int r=at(frameRgb,n,x+uy*lateral,y-ux*lateral);
                if(isOverlay(l))l=at(frameRgb,n,x-uy*lateral*1.7,y+ux*lateral*1.7);
                if(isOverlay(r))r=at(frameRgb,n,x+uy*lateral*1.7,y-ux*lateral*1.7);
                double strength=0;int readable=0;
                for(int offset=-2;offset<=2;offset++){
                    int a=at(frameRgb,n,x-uy*offset,y+ux*offset);
                    if(isOverlay(a)||isOverlay(l)||isOverlay(r))continue;
                    readable++;strength=Math.max(strength,guideResponse(a,l,r));
                }
                if(readable==0)continue; // our own stroke is missing data, not negative evidence
                if(strength>.18)strong++;
                sum+=strength;valid++;
                // Short and dotted guides are common. Score the strongest prefix
                // instead of diluting a visible guide by sampling far beyond it.
                if(valid>=5&&strong>=4){
                    double v=sum/valid*Math.min(1,strong/7.0);
                    if(v>best){best=v;bestStrong=strong;}
                }
            }
            scores[i]=best;support[i]=bestStrong;
        }
        int best=0;for(int i=1;i<nAngles;i++)if(scores[i]>scores[best])best=i;
        double rival=0;for(int i=0;i<nAngles;i++)if(Math.abs(i-best)>7)rival=Math.max(rival,scores[i]);
        boolean found=scores[best]>=Math.max(.13,s.minAimConfidence*.82)&&support[best]>=4&&scores[best]-rival>.032;
        double offset=0;
        if(best>0&&best<nAngles-1){double l=scores[best-1],m=scores[best],r=scores[best+1],d=l-2*m+r;if(Math.abs(d)>1e-5)offset=Math.max(-.5,Math.min(.5,.5*(l-r)/d));}
        double angle=(bottom?-Math.PI:0)+Math.PI*(best+offset)/(nAngles-1);
        if(found)angle=refineGuide(angle,discs,si,n);
        return new Scene(discs,si,Math.cos(angle),Math.sin(angle),scores[best],found);
    }
    /** Refine an already credible ray using bright native guide points;
     * ignore disc highlights and isolated UI marks. */
    private double refineGuide(double angle,List<Physics.Disc> discs,int si,int n){
        Physics.Disc st=discs.get(si);double cx=st.x*n-.5,cy=st.y*n-.5;
        double ux=Math.cos(angle),uy=Math.sin(angle);
        double xx=0,xy=0;int count=0;long bins=0;
        double corridor=n*.024;
        int left=Math.max(1,(int)Math.floor(Math.min(cx,cx+ux*n*.76)-corridor));
        int right=Math.min(n-2,(int)Math.ceil(Math.max(cx,cx+ux*n*.76)+corridor));
        int top=Math.max(1,(int)Math.floor(Math.min(cy,cy+uy*n*.76)-corridor));
        int bottom=Math.min(n-2,(int)Math.ceil(Math.max(cy,cy+uy*n*.76)+corridor));
        for(int y=top;y<=bottom;y++)for(int x=left;x<=right;x++){
            double along=(x-cx)*ux+(y-cy)*uy,cross=-(x-cx)*uy+(y-cy)*ux;
            if(along<st.r*n+8||along>n*.76||Math.abs(cross)>corridor)continue;
            int c=frameRgb[y*n+x],r=c>>16&255,g=c>>8&255,b=c&255;
            if(lum(c)<216||max3(r,g,b)-min3(r,g,b)>58||isOverlay(c))continue;
            boolean blocked=false;
            for(int j=0;j<discs.size();j++)if(j!=si){
                Physics.Disc d=discs.get(j);
                if(Math.hypot(x-(d.x*n-.5),y-(d.y*n-.5))<d.r*n+2){blocked=true;break;}
            }
            if(blocked)continue;
            int l=at(frameRgb,n,x-uy*5,y+ux*5),rr=at(frameRgb,n,x+uy*5,y-ux*5);
            if(lum(c)-Math.max(lum(l),lum(rr))<12)continue;
            bins|=1L<<Math.min(63,(int)(along/(n*.022)));
            count++;xx+=along*along;xy+=along*cross;
        }
        if(count<10||Long.bitCount(bins)<5||xx<1)return angle;
        double delta=Math.atan2(xy,xx);
        return Math.abs(delta)<Math.toRadians(4.5)?angle+delta:angle;
    }
    static double guideResponse(int c,int l,int r){
        int rr=c>>16&255,g=c>>8&255,b=c&255;
        double bright=lum(c)-Math.max(lum(l),lum(r));
        double whiteResponse=Math.max(0,Math.min(1,(bright-8)/67.0));
        // Yellow/orange aiming arrows can be darker than a pale wooden board.
        boolean warm=rr>145&&rr-b>60&&(g-b>20||rr-g>75);
        double contrast=Math.min(colorDistance(c,l),colorDistance(c,r));
        int sat=Math.max(rr,Math.max(g,b))-Math.min(rr,Math.min(g,b));
        int lSat=max3(l>>16&255,l>>8&255,l&255)-min3(l>>16&255,l>>8&255,l&255);
        int rSat=max3(r>>16&255,r>>8&255,r&255)-min3(r>>16&255,r>>8&255,r&255);
        double warmResponse=warm&&sat>Math.max(lSat,rSat)+18?Math.min(1,Math.max(0,(contrast-10)/63.0)):0;
        return Math.max(whiteResponse,warmResponse);
    }
}
