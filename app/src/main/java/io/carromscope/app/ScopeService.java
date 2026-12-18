package io.carromscope.app;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.Toast;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public final class ScopeService extends Service {
    static final String START="io.carromscope.START", STOP="io.carromscope.STOP", CALIBRATE="io.carromscope.CALIBRATE", MANUAL="io.carromscope.MANUAL", AUTO="io.carromscope.AUTO";
    static volatile boolean running;
    private static final String CHANNEL="capture";
    private static final int NOTIFICATION=1208,SIZE=360;
    private static final int MODE_AUTO=0,MODE_CALIBRATE=1,MODE_MANUAL=2;
    private volatile int mode=MODE_AUTO;
    private volatile boolean closed;
    private final Handler main=new Handler(Looper.getMainLooper());
    private HandlerThread captureThread;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private WindowManager wm;
    private ScopeView overlay;
    private WindowManager.LayoutParams lp;
    private int displayWidth,displayHeight;
    private volatile Bounds bounds;
    private volatile Output output;
    private volatile Vision.Scene lastScene;
    private final Vision vision=new Vision();
    private final int[] pixels=new int[SIZE*SIZE], xIndices=new int[SIZE], yIndices=new int[SIZE];
    private long lastFrame=0;
    private volatile long lastGoodFrame=0;
    private volatile boolean calibrated;
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            if(closed)return;
            long age=SystemClock.elapsedRealtime()-lastGoodFrame;
            if(mode==MODE_AUTO&&age>650&&output!=null){output=null;if(overlay!=null)overlay.invalidate();}
            main.postDelayed(this,250);
        }
    };
    private static final class Bounds{
        final float left,top,width,height;
        Bounds(float l,float t,float w,float h){left=l;top=t;width=w;height=h;}
    }
    private static final class Output{
        final Physics.Result result;final Vision.Scene scene;final Bounds board;
        Output(Physics.Result result,Vision.Scene scene,Bounds board){this.result=result;this.scene=scene;this.board=board;}
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id){
        String action=i==null?null:i.getAction();
        if(STOP.equals(action)){stopSelf();return START_NOT_STICKY;}
        if(CALIBRATE.equals(action)||MANUAL.equals(action)||AUTO.equals(action)){
            if(running)setMode(CALIBRATE.equals(action)?MODE_CALIBRATE:MANUAL.equals(action)?MODE_MANUAL:MODE_AUTO);
            else stopSelf();
            return START_NOT_STICKY;
        }
        if(!START.equals(action)||running){if(!running)stopSelf();return START_NOT_STICKY;}
        try{
            Intent consent=Build.VERSION.SDK_INT>=33?i.getParcelableExtra("captureData",Intent.class):i.getParcelableExtra("captureData");
            if(consent==null){stopSelf();return START_NOT_STICKY;}
            createChannel();
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(NOTIFICATION,notification());
            wm=(WindowManager)getSystemService(WINDOW_SERVICE);
            DisplayMetrics dm=new DisplayMetrics();
            // Full-display metrics, including areas outside the activity's content.
            wm.getDefaultDisplay().getRealMetrics(dm);displayWidth=dm.widthPixels;displayHeight=dm.heightPixels;
            loadBounds();
            createOverlay();
            captureThread=new HandlerThread("scope-capture",android.os.Process.THREAD_PRIORITY_DISPLAY);captureThread.start();
            Handler frames=new Handler(captureThread.getLooper());
            projection=((MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE)).getMediaProjection(i.getIntExtra("resultCode",Activity.RESULT_CANCELED),consent);
            if(projection==null)throw new IllegalStateException("No projection");
            projection.registerCallback(new MediaProjection.Callback(){
                @Override public void onStop(){if(!closed)stopSelf();}
                @Override public void onCapturedContentResize(int width,int height){
                    // Coordinate mapping is valid only for the full display and current orientation.
                    if(width<=0||height<=0)return;
                    if(Math.abs((double)width/height-(double)displayWidth/displayHeight)>.08){
                        Toast.makeText(ScopeService.this,"غيّر وضع الشاشة ثم شغّل الالتقاط من جديد",Toast.LENGTH_LONG).show();stopSelf();
                    }
                }
            },main);
            float scale=Math.min(1f,960f/Math.max(displayWidth,displayHeight));
            int w=Math.max(2,Math.round(displayWidth*scale)),h=Math.max(2,Math.round(displayHeight*scale));
            reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2);
            reader.setOnImageAvailableListener(this::frame,frames);
            display=projection.createVirtualDisplay("CarromScopeCapture",w,h,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,frames);
            if(display==null)throw new IllegalStateException("No virtual display");
            running=true;main.postDelayed(watchdog,250);
        }catch(RuntimeException e){
            Toast.makeText(this,"تعذر بدء الالتقاط: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();stopSelf();
        }
        return START_NOT_STICKY;
    }
    private void loadBounds(){
        android.content.SharedPreferences p=Prefs.get(this);
        calibrated=p.getBoolean("calibrated",false)&&p.getInt("screenW",0)==displayWidth&&p.getInt("screenH",0)==displayHeight;
        if(calibrated){
            bounds=new Bounds(p.getFloat("left",.03f),p.getFloat("top",.22f),p.getFloat("width",.94f),p.getFloat("height",.45f));
        }else{
            float side=Math.min(displayWidth,displayHeight)*.93f;
            bounds=new Bounds((displayWidth-side)/2/displayWidth,(displayHeight-side)/2/displayHeight,side/displayWidth,side/displayHeight);
        }
    }
    private void createOverlay(){
        overlay=new ScopeView(this);
        lp=new WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.START;lp.alpha=.68f;wm.addView(overlay,lp);
    }
    private void setMode(int next){
        if(overlay==null||closed)return;
        mode=next;output=null;overlay.resetCalibration();
        lp.flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if(next==MODE_AUTO){lp.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;lp.alpha=.68f;}
        else lp.alpha=.92f;
        wm.updateViewLayout(overlay,lp);overlay.invalidate();
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION,notification());
    }
    private void createChannel(){
        NotificationChannel ch=new NotificationChannel(CHANNEL,"CarromScope · التقاط الشاشة",NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("إيقاف الالتقاط ومعايرة حدود اللوحة");((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
    }
    private PendingIntent action(String a,int code){return PendingIntent.getService(this,code,new Intent(this,ScopeService.class).setAction(a),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private Notification notification(){
        String title=mode==MODE_CALIBRATE?"معايرة حدود اللوحة":mode==MODE_MANUAL?"التصويب اليدوي":"رصد تلقائي للوحة";
        PendingIntent open=PendingIntent.getActivity(this,50,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("CarromScope").setContentText(title).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open);
        n.addAction(android.R.drawable.ic_menu_crop,"معايرة",action(CALIBRATE,51));
        n.addAction(android.R.drawable.ic_menu_view,mode==MODE_AUTO?"لمس يدوي":"تلقائي",action(mode==MODE_AUTO?MANUAL:AUTO,52));
        n.addAction(android.R.drawable.ic_menu_close_clear_cancel,"إيقاف",action(STOP,53));
        return n.build();
    }
    private void frame(ImageReader source){
        // Always acquire the newest image, never allow a queue of stale frames.
        try(Image im=source.acquireLatestImage()){
            if(im==null||closed||mode==MODE_CALIBRATE||!calibrated)return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastFrame<45)return;
            lastFrame=now;
            Bounds board=bounds;
            int w=im.getWidth(),h=im.getHeight();Image.Plane[] planes=im.getPlanes();if(planes.length!=1)return;
            ByteBuffer buffer=planes[0].getBuffer();int stride=planes[0].getRowStride(),ps=planes[0].getPixelStride();if(ps<4)return;
            for(int i=0;i<SIZE;i++){
                xIndices[i]=Math.min(w-1,Math.max(0,(int)((board.left+board.width*(i+.5f)/SIZE)*w)));
                yIndices[i]=Math.min(h-1,Math.max(0,(int)((board.top+board.height*(i+.5f)/SIZE)*h)));
            }
            for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
                int pos=yIndices[y]*stride+xIndices[x]*ps;
                if(pos+2>=buffer.limit())return;
                int r=buffer.get(pos)&255,g=buffer.get(pos+1)&255,b=buffer.get(pos+2)&255;
                pixels[y*SIZE+x]=0xff000000|r<<16|g<<8|b;
            }
            Vision.Scene scene=vision.analyze(pixels,SIZE,Prefs.vision(this));
            if(board!=bounds||mode==MODE_CALIBRATE||closed)return;
            lastScene=scene;lastGoodFrame=SystemClock.elapsedRealtime();
            if(mode==MODE_AUTO){
                Physics.Result result=null;
                if(scene.striker>=0&&scene.hasAim){
                    result=Physics.simulate(scene.discs,scene.striker,scene.dx,scene.dy,Prefs.get(this).getFloat("power",1.65f),Prefs.physics(this));
                    if(result.eventLimit)result=null;
                }
                if(mode==MODE_AUTO&&board==bounds){output=new Output(result,scene,board);ScopeView view=overlay;if(view!=null)view.postInvalidateOnAnimation();}
            }
        }catch(IllegalStateException ignored){/* frame was closed during teardown */}
        catch(RuntimeException e){output=null;ScopeView view=overlay;if(view!=null)view.postInvalidate();}
    }
    private void saveBounds(float x1,float y1,float x2,float y2){
        float width=Math.abs(x2-x1),height=Math.abs(y2-y1),side=Math.min(width,height);
        if(side<Math.min(displayWidth,displayHeight)*.35f||Math.abs(width-height)>side*.17f){
            Toast.makeText(this,"اختر زاويتين متقابلتين للوحة مربعة",Toast.LENGTH_SHORT).show();
            overlay.resetCalibration();overlay.invalidate();return;
        }
        float l=Math.min(x1,x2)+(width-side)/2,t=Math.min(y1,y2)+(height-side)/2;
        l=Math.max(0,Math.min(displayWidth-side,l));t=Math.max(0,Math.min(displayHeight-side,t));
        Bounds b=new Bounds(l/displayWidth,t/displayHeight,side/displayWidth,side/displayHeight);bounds=b;lastScene=null;calibrated=true;
        Prefs.get(this).edit().putBoolean("calibrated",true).putInt("screenW",displayWidth).putInt("screenH",displayHeight).putFloat("left",b.left).putFloat("top",b.top).putFloat("width",b.width).putFloat("height",b.height).apply();
        setMode(MODE_AUTO);Toast.makeText(this,"تم ضبط حدود اللوحة",Toast.LENGTH_SHORT).show();
    }
    @Override public void onDestroy(){
        closed=true;running=false;main.removeCallbacks(watchdog);
        if(reader!=null){reader.setOnImageAvailableListener(null,null);}
        if(display!=null){display.release();display=null;}
        if(reader!=null){reader.close();reader=null;}
        if(projection!=null){projection.stop();projection=null;}
        if(captureThread!=null){captureThread.quitSafely();captureThread=null;}
        if(overlay!=null&&wm!=null){try{wm.removeViewImmediate(overlay);}catch(IllegalArgumentException ignored){}overlay=null;}
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    private final class ScopeView extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean first;private float x1,y1,previewX,previewY;
        private Physics.Disc manualStriker;
        private final int[] location=new int[2];
        private final DashPathEffect dash=new DashPathEffect(new float[]{12,7},0);
        ScopeView(Context c){super(c);setLayerType(View.LAYER_TYPE_HARDWARE,null);}
        void resetCalibration(){first=false;manualStriker=null;}
        float dp(float v){return v*getResources().getDisplayMetrics().density;}
        private RectF screenRect(Bounds b){
            getLocationOnScreen(location);
            return new RectF(b.left*displayWidth-location[0],b.top*displayHeight-location[1],
                    (b.left+b.width)*displayWidth-location[0],(b.top+b.height)*displayHeight-location[1]);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);int currentMode=mode;
            if(currentMode==MODE_CALIBRATE){
                paint.setStyle(Paint.Style.FILL);paint.setColor(0x55000000);c.drawRect(0,0,getWidth(),getHeight(),paint);
                RectF r=screenRect(bounds);if(first){
                    r.set(Math.min(x1,previewX)-location[0],Math.min(y1,previewY)-location[1],Math.max(x1,previewX)-location[0],Math.max(y1,previewY)-location[1]);
                }
                paint.setStyle(Paint.Style.STROKE);paint.setColor(0xff3ee5a9);paint.setStrokeWidth(dp(2));c.drawRect(r,paint);
                paint.setStyle(Paint.Style.FILL);banner(c,first?"المس الزاوية المقابلة":"المس الزاوية الأولى للحد الداخلي");
                return;
            }
            Output o=output;
            if(o!=null&&o.result!=null){
                RectF r=screenRect(o.board);c.save();c.clipRect(r);paint.setColor(0xffff28e6);paint.setStrokeCap(Paint.Cap.ROUND);
                for(Physics.Track tr:o.result.tracks){
                    if(tr.points.size()<2)continue;
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(tr.kind==Physics.STRIKER?2.0f:1.5f));
                    paint.setPathEffect(tr.kind==Physics.STRIKER?null:dash);
                    Path path=new Path();
                    for(int i=0;i<tr.points.size();i++){Physics.Point pt=tr.points.get(i);float x=r.left+(float)pt.x*r.width(),y=r.top+(float)pt.y*r.height();if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}
                    c.drawPath(path,paint);paint.setPathEffect(null);
                    Physics.Point end=tr.points.get(tr.points.size()-1);
                    float x=r.left+(float)end.x*r.width(),y=r.top+(float)end.y*r.height();c.drawCircle(x,y,dp(tr.pocketed?5:2.7f),paint);
                }
                c.restore();
            }
            if(currentMode==MODE_MANUAL){
                Vision.Scene s=lastScene;
                banner(c,!calibrated?"عاير اللوحة أولًا · المس هنا للخروج":(s==null||s.striker<0)&&manualStriker==null
                        ?"المس مركز المضرب أولًا · المس هنا للخروج":"حرّك إصبعك للتوقع · هنا للخروج");
            }
        }
        private void banner(Canvas c,String text){
            paint.setPathEffect(null);paint.setStyle(Paint.Style.FILL);paint.setColor(0xee12232a);float top=dp(48);c.drawRoundRect(dp(12),top,getWidth()-dp(12),top+dp(50),dp(12),dp(12),paint);
            paint.setColor(Color.WHITE);paint.setTextSize(dp(15));paint.setTextAlign(Paint.Align.CENTER);c.drawText(text,getWidth()/2f,top+dp(31),paint);
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            int m=mode;if(m==MODE_AUTO)return false;
            getLocationOnScreen(location);float sx=e.getX()+location[0],sy=e.getY()+location[1];
            if(m==MODE_CALIBRATE){
                if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&first){previewX=sx;previewY=sy;invalidate();}
                if(e.getActionMasked()==MotionEvent.ACTION_UP){
                    if(!first){first=true;x1=previewX=sx;y1=previewY=sy;invalidate();}
                    else saveBounds(x1,y1,sx,sy);
                }return true;
            }
            if(e.getActionMasked()==MotionEvent.ACTION_UP&&e.getY()>=dp(48)&&e.getY()<=dp(98)){setMode(MODE_AUTO);return true;}
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN||e.getActionMasked()==MotionEvent.ACTION_MOVE){
                if(!calibrated)return true;
                Vision.Scene scene=lastScene;Bounds b=bounds;
                double x=(sx/displayWidth-b.left)/b.width,y=(sy/displayHeight-b.top)/b.height;
                if(x<0||x>1||y<0||y>1)return true;
                List<Physics.Disc> discs;
                int si;
                if(scene!=null&&scene.striker>=0){discs=scene.discs;si=scene.striker;manualStriker=null;}
                else{
                    if(manualStriker==null){
                        if(e.getActionMasked()!=MotionEvent.ACTION_DOWN)return true;
                        double radius=Prefs.vision(ScopeService.this).strikerRadius;
                        manualStriker=new Physics.Disc(x,y,radius,Physics.STRIKER);
                        invalidate();return true;
                    }
                    discs=new ArrayList<>();if(scene!=null)for(Physics.Disc d:scene.discs){
                        if(Math.hypot(d.x-manualStriker.x,d.y-manualStriker.y)>d.r+manualStriker.r)discs.add(d);
                    }
                    si=discs.size();discs.add(manualStriker);
                }
                Physics.Disc st=discs.get(si);
                Physics.Result r=Physics.simulate(discs,si,x-st.x,y-st.y,Prefs.get(ScopeService.this).getFloat("power",1.65f),Prefs.physics(ScopeService.this));
                output=new Output(r.eventLimit?null:r,scene,b);invalidate();
            }
            return true;
        }
    }
}
