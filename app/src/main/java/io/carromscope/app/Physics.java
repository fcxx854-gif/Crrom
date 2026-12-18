package io.carromscope.app;

import java.util.ArrayList;
import java.util.List;

/** Event-driven 2D disc simulation. Board coordinates are normalized to [0,1].
 * The model is independent of (and is not extracted from) any commercial game. */
public final class Physics {
    public static final int DARK=0, LIGHT=1, QUEEN=2, STRIKER=3;
    public static final class Disc {
        public final double x,y,r,mass; public final int kind;
        public Disc(double x,double y,double r,int kind) {
            this(x,y,r,kind,kind==STRIKER?1.45:1.0);
        }
        public Disc(double x,double y,double r,int kind,double mass) {
            this.x=x; this.y=y; this.r=r; this.kind=kind; this.mass=mass;
        }
    }
    public static final class Options {
        public double drag=1.10, restitution=0.88, wallRestitution=0.84;
        public double pocketInset=0.040, pocketRadius=0.047;
        public double stopSpeed=0.018, horizon=5.0;
        public int maxEvents=100;
    }
    public static final class Point {
        public final double x,y;
        Point(double x,double y){this.x=x;this.y=y;}
    }
    public static final class Track {
        public final int kind;
        public final ArrayList<Point> points=new ArrayList<>();
        public boolean pocketed;
        Track(int kind,double x,double y){this.kind=kind;points.add(new Point(x,y));}
        void add(double x,double y){
            Point p=points.get(points.size()-1);
            if(Math.hypot(x-p.x,y-p.y)>.00012)points.add(new Point(x,y));
        }
    }
    public static final class Result {
        public final List<Track> tracks;
        public final int events;
        public final boolean eventLimit;
        Result(List<Track> tracks,int events,boolean limit){this.tracks=tracks;this.events=events;eventLimit=limit;}
    }
    private static final class Body {
        double x,y,vx,vy,r,m; boolean active=true; Track track;
        Body(Disc d){r=d.r;m=d.mass;x=clamp(d.x,r,1-r);y=clamp(d.y,r,1-r);track=new Track(d.kind,x,y);}
    }
    private static double clamp(double x,double a,double b){return Math.max(a,Math.min(b,x));}
    private static final double EPS=1e-8, PUSH=0.000005;
    /** Earliest approaching contact of two circles in effective travel-time units. */
    static double contact(double x,double y,double vx,double vy,double radius) {
        double a=vx*vx+vy*vy, b=x*vx+y*vy, c=x*x+y*y-radius*radius;
        if(a<EPS || b>=-EPS) return Double.POSITIVE_INFINITY;
        if(c<=0) return 0;
        double disc=b*b-a*c;
        if(disc<0)return Double.POSITIVE_INFINITY;
        double t=c/(-b+Math.sqrt(disc));
        return t>=0?t:Double.POSITIVE_INFINITY;
    }
    public static Result simulate(List<Disc> discs,int striker,double dx,double dy,double speed,Options o){
        if(discs.isEmpty()||striker<0||striker>=discs.size()) return new Result(new ArrayList<>(),0,false);
        if(!Double.isFinite(dx)||!Double.isFinite(dy)||!Double.isFinite(speed)||speed<=0)throw new IllegalArgumentException("invalid shot");
        if(o.drag<0||o.horizon<=0||o.maxEvents<=0)throw new IllegalArgumentException("invalid physics options");
        Body[] b=new Body[discs.size()];
        ArrayList<Track> tracks=new ArrayList<>(b.length);
        for(int i=0;i<b.length;i++){Disc d=discs.get(i);if(!(d.r>0&&d.r<.2&&d.mass>0&&Double.isFinite(d.x)&&Double.isFinite(d.y)))throw new IllegalArgumentException("invalid disc"); b[i]=new Body(d);tracks.add(b[i].track);}
        double len=Math.hypot(dx,dy);if(len<EPS)return new Result(tracks,0,false);
        b[striker].vx=dx/len*speed;b[striker].vy=dy/len*speed;
        double elapsed=0;
        int events=0;
        double[] px={o.pocketInset,1-o.pocketInset,o.pocketInset,1-o.pocketInset};
        double[] py={o.pocketInset,o.pocketInset,1-o.pocketInset,1-o.pocketInset};
        while(events<o.maxEvents && elapsed<o.horizon-EPS){
            double fastest=0;
            for(Body a:b)if(a.active)fastest=Math.max(fastest,Math.hypot(a.vx,a.vy));
            if(fastest<o.stopSpeed)break;
            double remaining=o.horizon-elapsed;
            if(o.drag>EPS)remaining=Math.min(remaining,Math.log(fastest/o.stopSpeed)/o.drag);
            double travel=o.drag>EPS?-Math.expm1(-o.drag*remaining)/o.drag:remaining;
            if(travel<EPS)break;
            double best=travel;int first=-1,second=-1,kind=0; // 0=end,1=pair,2=x wall,3=y wall,4=pocket
            for(int i=0;i<b.length;i++){
                Body a=b[i];if(!a.active)continue;
                double t;
                if(a.vx>EPS)t=(1-a.r-a.x)/a.vx;else if(a.vx<-EPS)t=(a.r-a.x)/a.vx;else t=Double.POSITIVE_INFINITY;
                if(t>=-EPS&&t<best){best=Math.max(0,t);first=i;kind=2;}
                if(a.vy>EPS)t=(1-a.r-a.y)/a.vy;else if(a.vy<-EPS)t=(a.r-a.y)/a.vy;else t=Double.POSITIVE_INFINITY;
                if(t>=-EPS&&t<best){best=Math.max(0,t);first=i;kind=3;}
                if(Math.hypot(a.vx,a.vy)>EPS)for(int k=0;k<4;k++){
                    t=contact(a.x-px[k],a.y-py[k],a.vx,a.vy,o.pocketRadius);
                    if(t<=best && Double.isFinite(t)){best=t;first=i;kind=4;}
                }
                for(int j=i+1;j<b.length;j++){
                    Body c=b[j];if(!c.active)continue;
                    t=contact(a.x-c.x,a.y-c.y,a.vx-c.vx,a.vy-c.vy,a.r+c.r);
                    if(t<best){best=t;first=i;second=j;kind=1;}
                }
            }
            double f=o.drag>EPS?Math.max(EPS,1-o.drag*best):1.0;
            double dt=o.drag>EPS?-Math.log(f)/o.drag:best;
            for(Body a:b)if(a.active){
                a.x=clamp(a.x+a.vx*best,a.r,1-a.r);
                a.y=clamp(a.y+a.vy*best,a.r,1-a.r);
                a.vx*=f;a.vy*=f;a.track.add(a.x,a.y);
            }
            elapsed+=dt;
            if(kind==0||first<0)break;
            Body a=b[first];
            if(kind==4){a.active=false;a.vx=a.vy=0;a.track.pocketed=true;}
            else if(kind==2){a.vx=-a.vx*o.wallRestitution;a.x=clamp(a.x,a.r+PUSH,1-a.r-PUSH);}
            else if(kind==3){a.vy=-a.vy*o.wallRestitution;a.y=clamp(a.y,a.r+PUSH,1-a.r-PUSH);}
            else if(kind==1){
                Body c=b[second];double nx=c.x-a.x,ny=c.y-a.y,d=Math.hypot(nx,ny);
                if(d<EPS){nx=1;ny=0;d=EPS;}else{nx/=d;ny/=d;}
                double approach=(a.vx-c.vx)*nx+(a.vy-c.vy)*ny;
                if(approach>0){
                    double impulse=(1+o.restitution)*approach/(1/a.m+1/c.m);
                    a.vx-=impulse*nx/a.m;a.vy-=impulse*ny/a.m;
                    c.vx+=impulse*nx/c.m;c.vy+=impulse*ny/c.m;
                }
                double shift=Math.max(PUSH,a.r+c.r-d+PUSH), weight=c.m/(a.m+c.m);
                a.x=clamp(a.x-nx*shift*weight,a.r,1-a.r);a.y=clamp(a.y-ny*shift*weight,a.r,1-a.r);
                c.x=clamp(c.x+nx*shift*(1-weight),c.r,1-c.r);c.y=clamp(c.y+ny*shift*(1-weight),c.r,1-c.r);
            }
            events++;
        }
        return new Result(tracks,events,events>=o.maxEvents);
    }
}
