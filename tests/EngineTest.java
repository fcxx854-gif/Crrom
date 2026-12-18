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
        start=System.nanoTime();for(int i=0;i<120;i++)v.analyze(image,n,new Vision.Settings());
        System.out.printf(Locale.US,"Vision: synthetic tests passed; %.2f ms/frame on this host (not Android FPS).%n",(System.nanoTime()-start)/120e6);
    }
}
