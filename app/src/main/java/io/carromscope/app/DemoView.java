package io.carromscope.app;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

final class DemoView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Physics.Disc> discs=new ArrayList<>();
    private final RectF board=new RectF();
    private double dx=0,dy=-1;
    DemoView(Context c){super(c);setContentDescription("لوحة تجريبية؛ المس لتغيير اتجاه الضربة");
        discs.add(new Physics.Disc(.5,.84,.032,Physics.STRIKER));
        discs.add(new Physics.Disc(.5,.52,.025,Physics.QUEEN));
        discs.add(new Physics.Disc(.42,.45,.025,Physics.DARK));
        discs.add(new Physics.Disc(.58,.48,.025,Physics.LIGHT));
        discs.add(new Physics.Disc(.38,.61,.025,Physics.LIGHT));
        discs.add(new Physics.Disc(.65,.62,.025,Physics.DARK));
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);float size=Math.min(getWidth(),getHeight())-20;board.set((getWidth()-size)/2,(getHeight()-size)/2,(getWidth()+size)/2,(getHeight()+size)/2);
        paint.setColor(0xffba8951);paint.setStyle(Paint.Style.FILL);c.drawRoundRect(board,14,14,paint);
        paint.setColor(0xffedd8a3);RectF inner=new RectF(board);inner.inset(size*.025f,size*.025f);c.drawRoundRect(inner,10,10,paint);
        paint.setColor(0xff593f2c);
        for(int k=0;k<4;k++){float x=(float)(k%2==0?.04:.96),y=(float)(k<2?.04:.96);c.drawCircle(X(x),Y(y),size*.047f,paint);}
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2);paint.setColor(0xff90643e);c.drawCircle(X(.5),Y(.5),size*.13f,paint);c.drawLine(X(.17),Y(.84),X(.83),Y(.84),paint);c.drawLine(X(.17),Y(.16),X(.83),Y(.16),paint);
        paint.setStyle(Paint.Style.FILL);
        for(Physics.Disc d:discs){
            paint.setColor(d.kind==Physics.STRIKER?0xff116e91:d.kind==Physics.QUEEN?0xffc93d48:d.kind==Physics.LIGHT?0xfffaf1d7:0xff342d2b);
            c.drawCircle(X(d.x),Y(d.y),(float)(d.r*size),paint);
            paint.setStyle(Paint.Style.STROKE);paint.setColor(0xff755437);paint.setStrokeWidth(1.3f);c.drawCircle(X(d.x),Y(d.y),(float)(d.r*size*.78),paint);paint.setStyle(Paint.Style.FILL);
        }
        Physics.Result shot=Physics.simulate(discs,0,dx,dy,Prefs.get(getContext()).getFloat("power",1.65f),Prefs.physics(getContext()));
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3);paint.setStrokeCap(Paint.Cap.ROUND);
        for(Physics.Track tr:shot.tracks){paint.setColor(tr.kind==Physics.STRIKER?0xff106b92:tr.kind==Physics.QUEEN?0xffb72850:0xff157c68);for(int i=1;i<tr.points.size();i++){Physics.Point a=tr.points.get(i-1),b=tr.points.get(i);c.drawLine(X(a.x),Y(a.y),X(b.x),Y(b.y),paint);}}
    }
    private float X(double x){return board.left+(float)x*board.width();}
    private float Y(double y){return board.top+(float)y*board.height();}
    @Override public boolean onTouchEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN||e.getActionMasked()==MotionEvent.ACTION_MOVE){
            getParent().requestDisallowInterceptTouchEvent(true);dx=(e.getX()-X(.5))/board.width();dy=(e.getY()-Y(.84))/board.height();invalidate();return true;
        }if(e.getActionMasked()==MotionEvent.ACTION_UP){performClick();return true;}return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
