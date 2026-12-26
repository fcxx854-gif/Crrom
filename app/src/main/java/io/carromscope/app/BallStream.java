package io.carromscope.app;

import java.util.Arrays;
import org.json.JSONException;
import org.json.JSONObject;

/** In-process input for a cooperating board. Full-display pixels, origin top left.
 * A producer owns the feed until detached. An empty frame means no active aim.
 * Producers run on the capture thread and must never block or access Views. */
public final class BallStream {
    private BallStream() {}
    public interface Source {
        Frame read(int width, int height, long elapsedMs);
    }
    private static volatile Source current;
    public static synchronized void attach(Source source) {
        if (source == null) throw new IllegalArgumentException("null source");
        current = source;
    }
    public static synchronized void detach(Source source) {
        if (current == source) current = null;
    }
    static Source source() { return current; }

    private static final String[] KEYS = {
        "A","B","B1","B2","B3","B4","B5","B6","B_0","B_1","B_2","B_3","B_4","B_5"
    };
    public static final class Frame {
        final float[] lines;
        final int width,height;
        final long time;
        private Frame(float[] lines,int w,int h,long now) {
            this.lines=lines; width=w; height=h; time=now;
        }
        boolean valid(int w,int h,long now) {
            return width==w && height==h && time>=0 && time<=now && now-time<=120;
        }
    }
    /** Input is copied. Reject incomplete, oversized and non-finite snapshots. */
    public static Frame segments(float[] data,int w,int h,long time) {
        if(w<=0 || h<=0 || data==null || data.length>4096 || data.length%4!=0) return null;
        float[] out=new float[data.length];
        int n=0;
        for(int i=0;i<data.length;i+=4) {
            for(int j=0;j<4;j++) {
                float v=data[i+j];
                if(!Float.isFinite(v) || v<0 || v>((j&1)==0?w:h)) return null;
            }
            if(data[i]==data[i+2] && data[i+1]==data[i+3]) continue;
            System.arraycopy(data,i,out,n,4);
            n+=4;
        }
        return n==0 ? null : new Frame(n==out.length?out:Arrays.copyOf(out,n),w,h,time);
    }
    private static float number(JSONObject obj,String key) throws JSONException {
        Object value=obj.get(key);
        if(!(value instanceof Number)) throw new JSONException("Expected number");
        return ((Number)value).floatValue();
    }
    /** Subset of the Ball envelope. Extern is metadata. Rebound gates visible
     * aim. Only accept resolved screen segments, never extrapolate missing rays. */
    public static Frame decode(String json,int w,int h,long time) {
        if(json==null || json.isEmpty() || json.length()>16384) return null;
        try {
            JSONObject ball=new JSONObject(json).getJSONObject("Ball");
            JSONObject aim=ball.getJSONObject("Rebound");
            float x=number(aim,"x1"), y=number(aim,"y1");
            float u=number(aim,"x2"), v=number(aim,"y2");
            if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(u)||!Float.isFinite(v)
                || (x==u && y==v)) return null;
            float[] data=new float[KEYS.length*4];
            int n=0;
            for(String key:KEYS) {
                if(!ball.has(key)) continue;
                JSONObject line=ball.getJSONObject(key);
                data[n++]=number(line,"x1"); data[n++]=number(line,"y1");
                data[n++]=number(line,"x2"); data[n++]=number(line,"y2");
            }
            return segments(data,w,h,time);
        } catch(JSONException malformed) { return null; }
    }
}
