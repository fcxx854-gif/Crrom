package io.carromscope.app;
import java.util.*;
public final class EngineTest {
    static void require(boolean b,String s){if(!b)throw new AssertionError(s);}
    static Physics.Point last(Physics.Track t){return t.points.get(t.points.size()-1);}
    static Physics.Options options(){Physics.Options o=new Physics.Options();o.drag=.55;o.horizon=4;return o;}
    static void disc(int[] image,int n,double x,double y,double radius,int color){
        for(int iy=0;iy<n;iy++)for(int ix=0;ix<n;ix++)if(Math.hypot(ix-x*n,iy-y*n)<radius*n)image[iy*n+ix]=color;
    }
    static void stroke(int[] image,int n,double x,double y,double x2,double y2,int color){
        for(int i=0;i<350;i++){double t=i/349.;int ix=(int)Math.round((x+(x2-x)*t)*n), iy=(int)Math.round((y+(y2-y)*t)*n);if(ix>=1&&ix<n-1&&iy>=1&&iy<n-1){image[iy*n+ix]=color;image[iy*n+ix+1]=color;image[(iy+1)*n+ix]=color;}}
    }
    public static void main(String[] args){
        // A split-color face can look like two coins. Recover the origin from
        // the guide in either direction without the usual red center.
        for(int sign:new int[]{-1,1}){
            int size=432;int[] board=new int[size*size];Arrays.fill(board,0xffdbac75);
            double by=sign<0?.842:.158;
            disc(board,size,.47,by,.035,0xff252525);
            for(int k=0;k<board.length;k++)if(k%size>.47*size&&board[k]==0xff252525)board[k]=0xffeeeeee;
            disc(board,size,.31,.52,.026,0xff262626);
            for(int i=0;i<11;i++){
                double dist=.21+i*.025;
                disc(board,size,.47+dist*.6,by+sign*dist*.8,.005,0xffffffff);
            }
            Vision.Scene shot=new Vision().analyze(board,size,new Vision.Settings());
            require(shot.striker>=0&&shot.discs.size()==2,"split face detected as one striker");
            Physics.Disc hub=shot.discs.get(shot.striker);
            require(Math.hypot(hub.x-.47,hub.y-by)<.007,"striker center");
            require(shot.hasAim&&Math.abs(shot.dx-.6)<.025&&shot.dy*sign>.77,"recovered dotted direction");
            disc(board,size,.47,by,.05,0xffdbac75);
            require(new Vision().analyze(board,size,new Vision.Settings()).striker<0,"no striker from dots alone");
        }
        List<Physics.Disc> pieces=Arrays.asList(new Physics.Disc(.5,.82,.032,Physics.STRIKER),new Physics.Disc(.48,.84,.025,0),new Physics.Disc(.52,.84,.025,1),
            new Physics.Disc(.56,.84,.025,0),new Physics.Disc(.5,.5,.025,1));
        Vision.Scene corrected=Vision.placeStriker(pieces,.5,.84,.035);
        require(corrected.discs.size()==3&&corrected.striker==2&&pieces.size()==5,"manual selection removes two fragments, preserves tangent and original");
        require(Physics.simulate(corrected.discs,corrected.striker,0,-1,1.65,options()).tracks.get(1).points.size()>1,"virtual shot");
        System.out.println("PASS split face, top/bottom guides, missing striker, manual replacement and contact");
        Physics.Disc s=new Physics.Disc(.5,.82,.032,Physics.STRIKER);
        Physics.Disc c=new Physics.Disc(.5,.5,.025,Physics.LIGHT), d=new Physics.Disc(.5,.3,.025,Physics.DARK);
        Physics.Result hit=Physics.simulate(Arrays.asList(s,c,d),0,0,-1,1.65,options());
        require(last(hit.tracks.get(1)).y<.48,"first coin moves");
        require(last(hit.tracks.get(2)).y<.28,"chain collision");
        Physics.Result wall=Physics.simulate(List.of(new Physics.Disc(.5,.5,.032,Physics.STRIKER)),0,1,0,2,options());
        require(wall.events>=1&&wall.tracks.get(0).points.stream().anyMatch(p->p.x>.96),"wall rebound");
        require(last(wall.tracks.get(0)).x<.95,"movement after wall");
        Physics.Result pocket=Physics.simulate(List.of(new Physics.Disc(.5,.5,.025,Physics.STRIKER)),0,-1,-1,2,options());
        require(pocket.tracks.get(0).pocketed,"diagonal pocket");
        Physics.Result miss=Physics.simulate(Arrays.asList(s,new Physics.Disc(.7,.5,.025,Physics.DARK)),0,0,-1,1.8,options());
        require(miss.tracks.get(1).points.size()==1,"untouched coin stationary");
        Random random=new Random(12);
        List<Physics.Disc> rack=new ArrayList<>();
        rack.add(s);
        for(int y=0;y<4;y++)for(int x=0;x<4;x++)rack.add(new Physics.Disc(.37+x*.067,.35+y*.067,.025,(x+y)%2));
        long start=System.nanoTime();int total=0;
        for(int i=0;i<600;i++){
            double a=-Math.PI*random.nextDouble();
            Physics.Result result=Physics.simulate(rack,0,Math.cos(a),Math.sin(a),1.75,options());
            require(!result.eventLimit,"event cap unexpectedly reached");total+=result.events;
            for(Physics.Track t:result.tracks)for(Physics.Point p:t.points)require(Double.isFinite(p.x)&&Double.isFinite(p.y)&&p.x>=0&&p.x<=1&&p.y>=0&&p.y<=1,"finite board coords");
        }
        System.out.printf(Locale.US,"Physics: 604 scenarios passed; 600 rack shots, %.3f ms/shot on this host (%d events).%n",(System.nanoTime()-start)/600e6,total);
        int n=360;int[] image=new int[n*n];Arrays.fill(image,0xffd2b27a);
        disc(image,n,.5,.84,.032,0xff485cff);disc(image,n,.42,.47,.025,0xff282828);disc(image,n,.58,.42,.025,0xfffaf8ee);disc(image,n,.64,.55,.025,0xffc42b2b);
        stroke(image,n,.5,.79,.5,.56,0xfffcfcfc);
        Vision v=new Vision();Vision.Scene scene=v.analyze(image,n,new Vision.Settings());
        System.out.printf(Locale.US,"Vision synthetic: %d discs, striker=%d, confidence=%.3f, aim=(%.3f, %.3f)%n",scene.discs.size(),scene.striker,scene.confidence,scene.dx,scene.dy);
        require(scene.striker>=0,"striker detected");require(scene.discs.size()==4,"3 coins and striker detected");require(scene.hasAim&&scene.dy<-.98,"vertical aim detected");
        Arrays.fill(image,0xffd2b27a);
        disc(image,n,.44,.47,.025,0xff282828);disc(image,n,.485,.47,.025,0xff282828);disc(image,n,.53,.47,.025,0xff282828);disc(image,n,.5,.84,.032,0xff485cff);
        Vision.Scene cluster=v.analyze(image,n,new Vision.Settings());
        System.out.println("Vision touching-disc cluster: "+cluster.discs.size()+" discs");
        require(cluster.discs.size()==4,"touching discs separated");
        Arrays.fill(image,0xffd2b27a);disc(image,n,.5,.84,.032,0xff485cff);
        require(!v.analyze(image,n,new Vision.Settings()).hasAim,"no false aim on blank board");
        // A dotted orange guide on pale wood, with a patterned striker.
        Arrays.fill(image,0xffe0c99c);
        disc(image,n,.5,.84,.032,0xff2536aa);disc(image,n,.5,.84,.020,0xffddd8e8);
        disc(image,n,.42,.47,.025,0xff343434);
        disc(image,n,.58,.42,.025,0xfffaf8ee);
        for(int i=0;i<12;i++){
            double t=.052+i*.016;
            disc(image,n,.5+t*.6,.84-t*.8,.0038,0xffffa524);
        }
        Vision.Scene warm=v.analyze(image,n,new Vision.Settings());
        System.out.printf(Locale.US,"Orange dotted guide: discs=%d striker=%d aim=%b vector=(%.3f,%.3f) conf=%.3f%n",warm.discs.size(),warm.striker,warm.hasAim,warm.dx,warm.dy,warm.confidence);
        require(warm.striker>=0&&warm.hasAim&&Math.abs(warm.dx-.6)<.07&&Math.abs(warm.dy+.8)<.07,"patterned striker and orange guide");
        // Regression: neutral ivory pieces, black pieces, orange decorations,
        // and a bright patterned striker on either baseline.
        for(boolean top:new boolean[]{false,true}){
            Arrays.fill(image,0xffe9b682);
            double sy=top?.16:.84;
            for(double x:new double[]{.22,.78})for(double y:new double[]{.16,.84}){
                disc(image,n,x,y,.035,0xff805330);disc(image,n,x,y,.028,0xffd17d0b);
            }
            disc(image,n,.32,.42,.025,0xff353535);disc(image,n,.72,.60,.025,0xffe9d6bd);
            disc(image,n,.50,sy,.035,0xff8f2e12);disc(image,n,.50,sy,.029,0xffde6614);
            disc(image,n,.50,sy,.010,0xffffeecc);
            if(!top){
                stroke(image,n,.525,sy-.043,.59,sy-.16,0xffffa125);
                for(int i=0;i<8;i++){double t=.19+i*.016;disc(image,n,.5+.5*t,sy-.866*t,.004,0xfffdfcf8);}
            }
            Vision.Scene profile=v.analyze(image,n,new Vision.Settings());
            require(profile.striker>=0,"warm patterned striker detected");
            Physics.Disc striker=profile.discs.get(profile.striker);
            require(Math.hypot(striker.x-.5,striker.y-sy)<.012,"striker center on actual baseline");
            require(profile.discs.size()==3,"orange decoration excluded from coin count");
            require(top?!profile.hasAim:profile.hasAim&&profile.dy<-.75,"actual direction or no guide");
        }
        System.out.println("Wooden-board profile: 2 baseline scenarios passed; decorations ignored.");
        // Tracking replay: short loss of guide, immediate direction change,
        // stop on a moved coin, never draw without a confirmed guide.
        SceneTracker tracker=new SceneTracker();
        List<Physics.Disc> still=List.of(new Physics.Disc(.43,.46,.025,Physics.DARK),new Physics.Disc(.52,.84,.035,Physics.STRIKER));
        Vision.Scene good=new Vision.Scene(still,1,.6,-.8,.8,true);
        Vision.Scene absent=new Vision.Scene(still,1,0,0,0,false);
        require(!tracker.update(absent,1000).scene.hasAim,"no fabricated initial path");
        require(tracker.update(good,1050).scene.hasAim,"credible initial direction");
        require(tracker.update(absent,1100).held,"retain path during one missing frame");
        require(tracker.update(absent,1390).held,"retain path during several missing frames");
        require(!tracker.update(absent,1480).scene.hasAim,"expire missing guide");
        tracker.update(good,1510);
        Vision.Scene weak=new Vision.Scene(still,1,.6,-.8,.13,false);
        require(tracker.update(weak,2060).held,"weak consistent direction extends hold");
        require(!tracker.update(weak,2300).scene.hasAim,"weak evidence cannot hold indefinitely");
        tracker.update(good,2320);
        Vision.Scene rotate=new Vision.Scene(still,1,-.8,-.6,.85,true);
        require(tracker.update(rotate,2360).scene.dx<-.79,"large aim changes follow immediately");
        List<Physics.Disc> moved=List.of(new Physics.Disc(.49,.49,.025,Physics.DARK),still.get(1));
        Vision.Scene moving=new Vision.Scene(moved,1,-.8,-.6,.8,true);
        require(!tracker.update(moving,2410).scene.hasAim,"cancel stale trajectories during motion");
        tracker.reset();require(!tracker.update(absent,2500).scene.hasAim,"reset clears preview");
        System.out.println("Scene tracker: 10 timing and motion checks passed.");
        // A stationary rack must stay fixed through sensor jitter, while the
        // guide and striker can change independently of the coin positions.
        tracker.reset();tracker.update(good,3000);
        for(int j=1;j<=40;j++){
            double e=j%2==0?.002:-.002;
            List<Physics.Disc> jitter=List.of(new Physics.Disc(.43+e,.46-e,.025+e,Physics.DARK),
                new Physics.Disc(.52+e,.84-e,.035+e,Physics.STRIKER));
            double angle=Math.atan2(-.8,.6)+e;
            Vision.Scene stable=tracker.update(new Vision.Scene(jitter,1,Math.cos(angle),Math.sin(angle),.85,true),3000+j*40).scene;
            require(stable.hasAim&&Math.abs(stable.dx-.6)<1e-6,"steady aim must not drift");
            require(stable.discs.get(0).x==.43&&stable.discs.get(0).r==.025&&stable.discs.get(1).y==.84,"fixed markers");
        }
        Vision follow=new Vision();int size=432;int[] sample=new int[size*size];
        for(int j=0;j<36;j++){
            Arrays.fill(sample,0xffe9b682);
            double x=j<18?.47:.56,angle=Math.toRadians(-115+j*1.5);
            disc(sample,size,.24,.46,.026,0xff383838);
            disc(sample,size,.78,.4,.026,0xfff5efdf);
            disc(sample,size,x,.84,.035,0xff9e3816);
            disc(sample,size,x,.84,.029,0xffdc5b17);
            disc(sample,size,x,.84,.010,j%6<3?0xfffffaff:0xff874b30);
            for(int k=0;k<13;k++){
                double t=.21+.021*k;
                disc(sample,size,x+Math.cos(angle)*t,.84+Math.sin(angle)*t,.0046,0xffffffff);
            }
            Vision.Scene turn=follow.analyze(sample,size,new Vision.Settings());
            require(turn.hasAim&&turn.striker>=0,"dotted guide alone must track");
            require(Math.abs(turn.discs.get(turn.striker).x-x)<.012,"follow striker relocation");
            require(turn.dx*Math.cos(angle)+turn.dy*Math.sin(angle)>.998,"guide angle follows turn");
        }
        System.out.println("Stable rack: 40 jitter frames. Dotted guide: 36 turns and a striker relocation.");
        BoardLocator locator=new BoardLocator();
        for(int k=0;k<3;k++){
            int w=210,h=460,side=184+k*6,x=(w-side)/2+2,y=105+k*37;
            int[] full=new int[w*h];Arrays.fill(full,0xff343d4a);
            for(int yy=y;yy<y+side;yy++)for(int xx=x;xx<x+side;xx++){
                int color=k==1?0xffb98950:0xffd9bd88;
                double inset=side*.044,r=side*.032;
                for(int u=0;u<2;u++)for(int z=0;z<2;z++){
                    double cx=x+(u==0?inset:side-inset),cy=y+(z==0?inset:side-inset);
                    if(Math.hypot(xx-cx,yy-cy)<r)color=0xff292527;
                }
                full[yy*w+xx]=color;
            }
            BoardLocator.Match match=locator.locate(full,w,h);
            require(match!=null,"automatic board located");
            System.out.printf(Locale.US,"Board %d: x=%d y=%d side=%d expected=%d,%d,%d confidence=%.3f%n",k,match.x,match.y,match.side,x,y,side,match.confidence);
            require(Math.abs(match.x-x)<=5&&Math.abs(match.y-y)<=5&&Math.abs(match.side-side)<=8,"board geometry within tolerance");
        }
        int[] emptyScreen=new int[210*460];Arrays.fill(emptyScreen,0xff998a76);
        require(locator.locate(emptyScreen,210,460)==null,"no false board on empty screen");
        System.out.println("Board locator: 4 screen scenarios passed.");
        start=System.nanoTime();for(int i=0;i<120;i++)v.analyze(image,n,new Vision.Settings());
        System.out.printf(Locale.US,"Vision: synthetic tests passed; %.2f ms/frame on this host (not Android FPS).%n",(System.nanoTime()-start)/120e6);
    }
}
