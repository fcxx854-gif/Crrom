package io.carromscope.app;

import java.util.ArrayList;
import java.util.List;

/** Temporal stabilization of observations. Never invent a shot from a single
 * weak image, and cancel cached geometry when the playing pieces move. */
public final class SceneTracker {
    public static final long HOLD_MS=420, WEAK_HOLD_MS=760;
    private static final double STABLE=.012, STRIKER_STABLE=.019;
    private Vision.Scene previous,confirmed;
    private long confirmedAt, previousAt, movingUntil;
    public static final class Frame {
        public final Vision.Scene scene;
        public final boolean held,moving;
        Frame(Vision.Scene s,boolean h,boolean m){scene=s;held=h;moving=m;}
    }
    public void reset(){previous=confirmed=null;confirmedAt=previousAt=movingUntil=0;}
    private static double dist(Physics.Disc a,Physics.Disc b){return Math.hypot(a.x-b.x,a.y-b.y);}
    private static Physics.Disc striker(Vision.Scene s){return s==null||s.striker<0?null:s.discs.get(s.striker);}
    private static int coins(Vision.Scene s){return s.discs.size()-(s.striker>=0?1:0);}
    private static final class Match {
        int missed,extra;double max;
    }
    private static Match compare(Vision.Scene a,Vision.Scene b){
        Match c=new Match();
        boolean[] used=new boolean[b.discs.size()];
        for(Physics.Disc x:a.discs){
            if(x.kind==Physics.STRIKER)continue;
            int k=-1;double nearest=.075;
            for(int j=0;j<b.discs.size();j++){
                Physics.Disc y=b.discs.get(j);
                if(used[j]||y.kind==Physics.STRIKER)continue;
                double d=dist(x,y)+(x.kind==y.kind?0:.003);if(d<nearest){nearest=d;k=j;}
            }
            if(k<0)c.missed++;else{used[k]=true;c.max=Math.max(c.max,dist(x,b.discs.get(k)));}
        }
        for(int j=0;j<b.discs.size();j++)if(!used[j]&&b.discs.get(j).kind!=Physics.STRIKER)c.extra++;
        return c;
    }
    private static Vision.Scene smooth(Vision.Scene prior,Vision.Scene raw){
        if(prior==null)return raw;
        List<Physics.Disc> pieces=new ArrayList<>();
        boolean[] used=new boolean[prior.discs.size()];
        for(Physics.Disc d:raw.discs){
            int k=-1;double nearest=.018;
            for(int j=0;j<prior.discs.size();j++){
                Physics.Disc p=prior.discs.get(j);
                if(used[j]||p.kind!=d.kind)continue;
                double v=dist(d,p);if(v<nearest){nearest=v;k=j;}
            }
            if(k<0){pieces.add(d);continue;}
            used[k]=true;Physics.Disc p=prior.discs.get(k);
            // Dampen small measurement jitter, but follow real movements promptly.
            double alpha=nearest<.0055?0:nearest<.010?.42:1;
            if(d.kind==Physics.STRIKER)alpha=nearest<.0035?0:nearest<.008?.60:1;
            pieces.add(new Physics.Disc(p.x+(d.x-p.x)*alpha,p.y+(d.y-p.y)*alpha,
                    Math.abs(d.r-p.r)<.0025?p.r:p.r+(d.r-p.r)*.45,d.kind,d.mass));
        }
        return new Vision.Scene(pieces,raw.striker,raw.dx,raw.dy,raw.confidence,raw.hasAim);
    }
    private static Vision.Scene noAim(Vision.Scene s){return new Vision.Scene(s.discs,s.striker,0,0,0,false);}
    private static double angularDistance(Vision.Scene a,Vision.Scene b){
        return Math.acos(Math.max(-1,Math.min(1,a.dx*b.dx+a.dy*b.dy)));
    }
    public Frame update(Vision.Scene raw,long now){
        if(previous!=null&&now-previousAt>1600)reset();
        if(confirmed!=null&&now-confirmedAt<350&&raw.striker>=0&&dist(striker(confirmed),striker(raw))<.009){
            Match check=compare(confirmed,raw);
            if(check.max<.009&&check.missed+check.extra==1&&coins(confirmed)>=3){
                // One brief unmatched candidate must not rebuild the entire rack.
                raw=new Vision.Scene(confirmed.discs,confirmed.striker,raw.dx,raw.dy,raw.confidence,false);
            }
        }
        if(previous!=null){
            Match motion=compare(previous,raw);
            // A missed detection alone is not evidence that a coin moved.
            // A new position, a large displacement, or a changed rack is.
            if(motion.max>.019||(motion.missed>0&&motion.extra>0)||
                (motion.extra>1&&coins(previous)>0)){
                confirmed=null;movingUntil=now+140;
            }
        }
        Vision.Scene frame=smooth(previous,raw);
        previous=frame;previousAt=now;
        if(now<movingUntil)return new Frame(noAim(frame),false,true);
        if(frame.hasAim&&frame.striker>=0){
            if(confirmed!=null){
                Physics.Disc a=striker(confirmed),b=striker(frame);
                if(a!=null&&b!=null&&dist(a,b)<.008&&angularDistance(confirmed,frame)<Math.toRadians(2.7)){
                    // Sub-degree jitter is measurement noise; larger turns follow the player's aim immediately.
                    double gain=angularDistance(confirmed,frame)<Math.toRadians(.22)?0:.55;
                    double dx=confirmed.dx*(1-gain)+frame.dx*gain,dy=confirmed.dy*(1-gain)+frame.dy*gain,len=Math.hypot(dx,dy);
                    frame=new Vision.Scene(frame.discs,frame.striker,dx/len,dy/len,frame.confidence,true);
                }
            }
            confirmed=frame;confirmedAt=now;
            return new Frame(frame,false,false);
        }
        if(confirmed==null)return new Frame(frame,false,false);
        long age=now-confirmedAt;
        Match layout=compare(confirmed,frame);
        Physics.Disc old=striker(confirmed),current=striker(frame);
        boolean sameCoins=layout.max<STABLE&&layout.missed==0&&layout.extra==0;
        boolean oneMissing=layout.max<STABLE&&layout.missed<=1&&layout.extra==0;
        boolean sameStriker=old!=null&&current!=null&&dist(old,current)<STRIKER_STABLE
                &&(old.y>.5)==(current.y>.5);
        boolean weak=frame.confidence>=.10&&angularDistance(confirmed,frame)<Math.toRadians(7);
        // A single missing coin/striker can be a brief capture artifact. Never
        // retain it beyond a short interval, or when the visible rack changed.
        if(oneMissing&&age<=(sameCoins&&current==null?300:130)&&(sameStriker||current==null)){
            return new Frame(confirmed,true,false);
        }
        if(sameCoins&&sameStriker&&age<=(weak?WEAK_HOLD_MS:HOLD_MS)&&
                !(frame.confidence>=.13&&angularDistance(confirmed,frame)>Math.toRadians(12)&&age>100)){
            return new Frame(new Vision.Scene(frame.discs,frame.striker,confirmed.dx,confirmed.dy,
                    confirmed.confidence,true),true,false);
        }
        confirmed=null;
        return new Frame(frame,false,false);
    }
}
