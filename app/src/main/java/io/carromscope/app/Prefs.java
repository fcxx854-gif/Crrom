package io.carromscope.app;
import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static SharedPreferences get(Context c){return c.getSharedPreferences("scope",Context.MODE_PRIVATE);}
    static Vision.Settings vision(Context c){
        SharedPreferences p=get(c);Vision.Settings s=new Vision.Settings();
        s.coinRadius=p.getFloat("coin",.025f);s.strikerRadius=p.getFloat("striker",.032f);
        s.bottom=p.getBoolean("bottom",true);s.minAimConfidence=p.getFloat("confidence",.19f);
        return s;
    }
    static Physics.Options physics(Context c){
        SharedPreferences p=get(c);Physics.Options o=new Physics.Options();
        o.drag=p.getFloat("drag",1.10f);o.wallRestitution=p.getFloat("wall",.84f);
        o.restitution=p.getFloat("collision",.88f);o.pocketRadius=p.getFloat("pocket",.047f);return o;
    }
}
