package io.carromscope.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class BallStreamTest {
    private static final String LINE="{\"x1\":10,\"y1\":20,\"x2\":90,\"y2\":180}";
    private static final String IDLE="{\"x1\":0,\"y1\":0,\"x2\":0,\"y2\":0}";
    private static String json(String aim,String line){
        return "{\"Ball\":{\"Rebound\":"+aim+",\"A\":"+line+",\"B1\":"+IDLE+
            ",\"B_5\":"+LINE+",\"Extern\":"+LINE+"}}";
    }
    @Test public void readsOnlyActiveSegments(){
        BallStream.Frame f=BallStream.decode(json(LINE,LINE),100,200,900);
        assertNotNull(f);
        assertArrayEquals(new float[]{10,20,90,180,10,20,90,180},f.lines,0);
        assertTrue(f.valid(100,200,1020));
        assertFalse(f.valid(100,200,1021));
        assertFalse(f.valid(200,100,920));
        assertFalse(f.valid(100,200,899));
    }
    @Test public void rejectsBadFrames(){
        for(String s:new String[]{null,"","{","{}",json(IDLE,LINE),json(LINE,"{}"),
                json(LINE,LINE.replace("90","101")),json(LINE,"null")})
            assertNull(BallStream.decode(s,100,200,0));
        assertNull(BallStream.segments(new float[]{1,2,3},100,200,0));
        assertNull(BallStream.segments(new float[]{1,2,3,Float.NaN},100,200,0));
        assertNull(BallStream.segments(new float[4100],100,200,0));
    }
    @Test public void sourceOwnershipAndIsolation(){
        float[] points={0,0,10,20};
        BallStream.Frame f=BallStream.segments(points,100,200,900);
        points[0]=7;
        assertEquals(0f,f.lines[0],0);
        BallStream.Source first=(w,h,t)->null,second=(w,h,t)->f;
        BallStream.attach(first);BallStream.attach(second);
        BallStream.detach(first);
        assertSame(second,BallStream.source());
        BallStream.detach(second);
        assertNull(BallStream.source());
    }
}
