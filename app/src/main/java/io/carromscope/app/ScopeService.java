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

public final class ScopeService extends Service {
    static final String SIM="io.carromscope.SIM", START="io.carromscope.START", STOP="io.carromscope.STOP", RESCAN="io.carromscope.RESCAN";
    static volatile boolean running;
    private static final String CHANNEL="capture";
    private static final int NOTIFICATION=1208,SIZE=432;
    private static final int PREVIEW=320;
    private final BoardLocator locator=new BoardLocator();
    private int[] preview=new int[0];
    private volatile boolean rescan=true;
    private volatile String status="بانتظار صورة الشاشة…";
    private long lastScan,lastBoardSeen;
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
    private Bounds pendingBoard;
    private volatile boolean markers=true;
    private volatile Output output;
    private final Vision vision=new Vision();
    private final SceneTracker tracker=new SceneTracker();
    private final int[] pixels=new int[SIZE*SIZE], xIndices=new int[SIZE], yIndices=new int[SIZE];
    private long lastFrame=0;
    private volatile long lastGoodFrame=0;
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            if(closed)return;
            long age=SystemClock.elapsedRealtime()-lastGoodFrame;
            if(age>6000&&output!=null){output=null;status="بانتظار تحديث الشاشة…";if(overlay!=null)overlay.invalidate();}
            main.postDelayed(this,250);
        }
    };
    private static final class Bounds{
        final float left,top,width,height;final double inset,pocketRadius;
        Bounds(float l,float t,float w,float h,double inset,double radius){left=l;top=t;width=w;height=h;this.inset=inset;this.pocketRadius=radius;}
    }
    private static final class Output{
        final Physics.Result result;final Vision.Scene scene;final Bounds board;
        Output(Physics.Result result,Vision.Scene scene,Bounds board){this.result=result;this.scene=scene;this.board=board;}
    }
    // Keep only normalized geometry. Opening the shade can obscure the camera,
    // so keep the last verified rack briefly while the action is selected.
    private volatile Output recent;
    private volatile long recentAt;
    private volatile boolean manual;
    private Output frozen,simulation;
    private boolean picked;
    private final Runnable exitSimulation=this::leaveSimulation;
    private void leaveSimulation(){
        if(!manual)return;
        main.removeCallbacks(exitSimulation);
        lp.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try{wm.updateViewLayout(overlay,lp);}catch(RuntimeException e){stopSelf();return;}
        frozen=simulation=recent=output=null;rescan=true;manual=false;
        status="جارٍ تحديث اللوحة…";overlay.invalidate();
    }
    private void enterSimulation(){
        Output snapshot=recent;
        if(snapshot==null||SystemClock.elapsedRealtime()-recentAt>10000){
            Toast.makeText(this,"انتظر ظهور عدد القطع فوق اللوحة ثم أعد المحاولة",Toast.LENGTH_SHORT).show();
            return;
        }
        manual=true;picked=false;frozen=snapshot;
        simulation=new Output(null,snapshot.scene,snapshot.board);
        lp.flags&=~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try{wm.updateViewLayout(overlay,lp);}catch(RuntimeException e){stopSelf();return;}
        overlay.invalidate();main.postDelayed(exitSimulation,45000);
    }
    private Physics.Result predict(Vision.Scene scene,Bounds board,double dx,double dy){
        Physics.Options options=Prefs.physics(this);
        options.pocketInset=Math.max(.028,Math.min(.065,board.inset));
        options.pocketRadius=Math.max(.028,Math.min(.062,board.pocketRadius));
        return Physics.simulate(scene.discs,scene.striker,dx,dy,Prefs.get(this).getFloat("power",1.65f),options);
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id){
        String action=i==null?null:i.getAction();
        if(STOP.equals(action)){stopSelf();return START_NOT_STICKY;}
        if(SIM.equals(action)){
            if(!running)stopSelf();else if(manual)leaveSimulation();else enterSimulation();
            return START_NOT_STICKY;
        }
        if(RESCAN.equals(action)){
            leaveSimulation();recent=null;
            if(running){rescan=true;output=null;status="جارٍ البحث عن اللوحة…";if(overlay!=null)overlay.invalidate();}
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
            float scale=Math.min(1f,1280f/Math.max(displayWidth,displayHeight));
            int w=Math.max(2,Math.round(displayWidth*scale)),h=Math.max(2,Math.round(displayHeight*scale));
            reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2);
            reader.setOnImageAvailableListener(this::frame,frames);
            display=projection.createVirtualDisplay("CarromScopeCapture",w,h,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,frames);
            if(display==null)throw new IllegalStateException("No virtual display");
            handler=frames;frames.post(poll);
            running=true;lastGoodFrame=SystemClock.elapsedRealtime();main.postDelayed(watchdog,250);
        }catch(RuntimeException e){
            Toast.makeText(this,"تعذر بدء الالتقاط: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();stopSelf();
        }
        return START_NOT_STICKY;
    }
    private void createOverlay(){
        overlay=new ScopeView(this);
        lp=new WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.START;lp.alpha=.68f;wm.addView(overlay,lp);
    }
    private void createChannel(){
        NotificationChannel ch=new NotificationChannel(CHANNEL,"CarromScope · التقاط الشاشة",NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("إيقاف الالتقاط وإعادة اكتشاف اللوحة");((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
    }
    private PendingIntent action(String a,int code){return PendingIntent.getService(this,code,new Intent(this,ScopeService.class).setAction(a),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private Notification notification(){
        String title="رصد تلقائي للوحة";
        PendingIntent open=PendingIntent.getActivity(this,50,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("CarromScope").setContentText(title).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open);
        n.addAction(android.R.drawable.ic_menu_compass,"محاكاة",action(SIM,52));
        n.addAction(android.R.drawable.ic_menu_search,"إعادة البحث",action(RESCAN,51));
        n.addAction(android.R.drawable.ic_menu_close_clear_cancel,"إيقاف",action(STOP,53));
        return n.build();
    }
    private static int pixel(ByteBuffer b,int pos){
        return 0xff000000|((b.get(pos)&255)<<16)|((b.get(pos+1)&255)<<8)|(b.get(pos+2)&255);
    }
    private void publish(Output o,String text){
        output=o;status=text;ScopeView view=overlay;if(view!=null)view.postInvalidateOnAnimation();
    }
    private static boolean similar(Bounds a,Bounds b){
        return Math.abs(a.left-b.left)<.008f*a.width&&Math.abs(a.top-b.top)<.008f*a.height
            &&Math.abs(a.width-b.width)<.012f*a.width;
    }
    // Only the capture handler changes feed ownership. No screen analysis
    // while the cooperating source is active, even on an empty aiming frame.
    private volatile BallStream.Source active;
    private volatile BallStream.Frame direct;
    private final Runnable poll = new Runnable(){
        @Override public void run(){
            if(closed)return;
            BallStream.Source next=manual?null:BallStream.source();
            if(next!=active){
                direct=null;
                recent=null;
                rescan=true;
                active=next;
                publish(null,next==null?"جارٍ تحديث اللوحة…":"بيانات مباشرة");
            }
            if(next!=null){
                long now=SystemClock.elapsedRealtime();
                lastGoodFrame=now;
                BallStream.Frame frame=null;
                try{ frame=next.read(displayWidth,displayHeight,now); }
                catch(RuntimeException brokenSource){ BallStream.detach(next); }
                if(closed)return;
                if(next!=BallStream.source() || manual || frame==null ||
                   !frame.valid(displayWidth,displayHeight,SystemClock.elapsedRealtime()))frame=null;
                if(direct!=frame){
                    direct=frame;
                    ScopeView v=overlay;
                    if(v!=null)v.postInvalidateOnAnimation();
                }
            }
            if(!closed)handler.postDelayed(this,next!=null?20:80);
        }
    };
    private Handler handler;
    private void frame(ImageReader source){
        try(Image im=source.acquireLatestImage()){
            if(im==null||closed||manual||active!=null)return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastFrame<(bounds==null?95:32))return;
            lastFrame=now;lastGoodFrame=now;
            int w=im.getWidth(),h=im.getHeight();Image.Plane[] planes=im.getPlanes();if(planes.length!=1)return;
            ByteBuffer buffer=planes[0].getBuffer();int stride=planes[0].getRowStride(),ps=planes[0].getPixelStride();if(ps<4)return;
            if(rescan){rescan=false;pendingBoard=null;bounds=null;lastScan=0;lastBoardSeen=0;tracker.reset();vision.reset();}
            if(now-lastScan>(bounds==null?420:900)){
                lastScan=now;
                float scale=Math.min(1f,PREVIEW/(float)Math.min(w,h));
                int pw=Math.round(w*scale),ph=Math.round(h*scale);
                if(preview.length!=pw*ph)preview=new int[pw*ph];
                long brightness=0;
                for(int y=0;y<ph;y++)for(int x=0;x<pw;x++){
                    int c=pixel(buffer,Math.min(h-1,(int)((y+.5)*h/ph))*stride+Math.min(w-1,(int)((x+.5)*w/pw))*ps);
                    preview[y*pw+x]=c;brightness+=(c>>16&255)+(c>>8&255)+(c&255);
                }
                if(brightness<preview.length*24L){
                    bounds=null;tracker.reset();vision.reset();publish(null,"الشاشة مظلمة أو الالتقاط غير متاح");return;
                }
                BoardLocator.Match match=locator.locate(preview,pw,ph);
                if(match!=null){
                    Bounds found=new Bounds((float)(match.left/pw),(float)(match.top/ph),(float)(match.span/pw),(float)(match.span/ph),match.pocketInset,match.pocketRadius);
                    Bounds old=bounds;
                    if(old==null){
                        bounds=found;pendingBoard=null;tracker.reset();vision.reset();
                    }else if(similar(old,found)){
                        pendingBoard=null;
                    }else if(pendingBoard!=null&&similar(pendingBoard,found)){
                        bounds=found;pendingBoard=null;tracker.reset();vision.reset();
                    }else{
                        pendingBoard=found;
                        lastScan=now-730;
                    }
                    lastBoardSeen=now;
                }else if(now-lastBoardSeen>1400){bounds=null;tracker.reset();vision.reset();}
            }
            Bounds board=bounds;
            if(board==null){publish(null,"جارٍ البحث عن حدود اللوحة…");return;}
            for(int k=0;k<SIZE;k++){
                xIndices[k]=Math.min(w-1,Math.max(0,(int)((board.left+board.width*(k+.5f)/SIZE)*w)));
                yIndices[k]=Math.min(h-1,Math.max(0,(int)((board.top+board.height*(k+.5f)/SIZE)*h)));
            }
            for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
                int pos=yIndices[y]*stride+xIndices[x]*ps;if(pos+2>=buffer.limit())return;
                pixels[y*SIZE+x]=pixel(buffer,pos);
            }
            markers=Prefs.get(this).getBoolean("markers",true);
            Vision.Scene raw=vision.analyze(pixels,SIZE,Prefs.vision(this));
            SceneTracker.Frame tracked=tracker.update(raw,now);Vision.Scene scene=tracked.scene;
            if(closed||rescan||manual)return;
            Physics.Result result=null;
            if(scene.striker>=0&&scene.hasAim){
                result=predict(scene,board,scene.dx,scene.dy);
                if(result.eventLimit&&result.tracks.stream().noneMatch(track->track.points.size()>1))result=null;
            }
            int coins=scene.discs.size()-(scene.striker>=0?1:0);
            String side=scene.striker<0?"":(scene.discs.get(scene.striker).y>.5?"أسفل":"أعلى");
            String message="قطع: "+coins+"  |  "+(tracked.moving?"انتظار استقرار القطع":scene.striker<0?"لم يُرصد المضرب · جرّب المحاكاة":result!=null?(result.eventLimit?"توقع جزئي · ":tracked.held?"توقع مستمر · ":"توقع · ")+side:"المضرب "+side+" · بانتظار اتجاه التصويب");
            Output current=new Output(result,scene,board);
            if(now-lastBoardSeen<400&&!tracked.moving&&!scene.discs.isEmpty()){
                recent=current;recentAt=now;
            }
            publish(current,message);
        }catch(IllegalStateException ignored){/* frame closed during teardown */}
        catch(RuntimeException e){publish(null,"تعذر تحليل الصورة؛ أعد البحث");}
    }
    @Override public void onDestroy(){
        closed=true;running=false;
        if(handler!=null)handler.removeCallbacks(poll);
        direct=null;active=null;main.removeCallbacks(exitSimulation);main.removeCallbacks(watchdog);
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
        private final int[] location=new int[2];
        private final DashPathEffect dash=new DashPathEffect(new float[]{12,7},0);
        ScopeView(Context c){super(c);setLayerType(View.LAYER_TYPE_HARDWARE,null);}
        float dp(float v){return v*getResources().getDisplayMetrics().density;}
        private RectF screenRect(Bounds b){
            getLocationOnScreen(location);
            return new RectF(b.left*displayWidth-location[0],b.top*displayHeight-location[1],
                    (b.left+b.width)*displayWidth-location[0],(b.top+b.height)*displayHeight-location[1]);
        }
        private boolean aiming;
        @Override public boolean onTouchEvent(MotionEvent e){
            if(!manual||simulation==null)return false;
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_CANCEL){aiming=false;return true;}
            RectF r=screenRect(frozen.board);
            double x=(e.getX()-r.left)/r.width(),y=(e.getY()-r.top)/r.height();
            if(action==MotionEvent.ACTION_DOWN){
                aiming=false;
                if(!r.contains(e.getX(),e.getY())){leaveSimulation();return true;}
                main.removeCallbacks(exitSimulation);main.postDelayed(exitSimulation,45000);
                if(!picked){
                    double rad=Prefs.vision(getContext()).strikerRadius*1.09;
                    if(x<rad||x>1-rad||y<rad||y>1-rad)return true;
                    Vision.Scene rack=Vision.placeStriker(frozen.scene.discs,x,y,rad);
                    simulation=new Output(null,rack,frozen.board);picked=true;invalidate();
                }
                aiming=true;
            }
            if(!aiming||!picked||e.getPointerCount()!=1)return true;
            Vision.Scene rack=simulation.scene;
            Physics.Disc st=rack.discs.get(rack.striker);
            double dx=x-st.x,dy=y-st.y;
            if(Math.hypot(dx,dy)>.04){
                simulation=new Output(predict(rack,frozen.board,dx,dy),rack,frozen.board);
                postInvalidateOnAnimation();
            }
            if(action==MotionEvent.ACTION_UP)aiming=false;
            return true;
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            BallStream.Source owner=active;
            if(!manual && owner!=null){
                BallStream.Frame data=direct;
                if(owner==BallStream.source() && data!=null &&
                   data.valid(displayWidth,displayHeight,SystemClock.elapsedRealtime())){
                    getLocationOnScreen(location);
                    c.save();
                    c.translate(-location[0],-location[1]);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setPathEffect(null);
                    paint.setStrokeWidth(dp(1.5f));
                    paint.setColor(0xffff28e6);
                    c.drawLines(data.lines,paint);
                    c.restore();
                    postInvalidateDelayed(Math.max(1L,122L-(SystemClock.elapsedRealtime()-data.time)));
                }
                banner(c,"بيانات مباشرة",null);
                return;
            }
            Output o=manual?simulation:output;
            if(manual)c.drawColor(0x4412202a);
            if(o!=null&&(manual||markers&&o.result==null)){
                RectF r=screenRect(o.board);
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(0xffff28e6);
                // Keep the playing rails and the majority of each rim unobstructed.
                paint.setStrokeWidth(dp(.85f));
                paint.setStrokeCap(Paint.Cap.BUTT);
                for(Physics.Disc d:o.scene.discs){
                    float x=r.left+(float)d.x*r.width(),y=r.top+(float)d.y*r.height();
                    float radius=Math.max(1,(float)d.r*r.width()-paint.getStrokeWidth()*.5f);
                    if(d.kind==Physics.STRIKER){
                        paint.setStrokeWidth(dp(1.6f));c.drawCircle(x,y,radius,paint);
                        paint.setStrokeWidth(dp(.85f));continue;
                    }
                    for(int a=0;a<360;a+=90)c.drawArc(x-radius,y-radius,x+radius,y+radius,a,32,false,paint);
                }
            }
            if(o!=null&&o.result!=null){
                RectF r=screenRect(o.board);c.save();c.clipRect(r);paint.setColor(0xffff28e6);paint.setStrokeCap(Paint.Cap.ROUND);
                for(Physics.Track tr:o.result.tracks){
                    if(tr.points.size()<2)continue;
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(tr.kind==Physics.STRIKER?1.5f:1.25f));
                    paint.setPathEffect(dash);
                    Path path=new Path();
                    for(int i=0;i<tr.points.size();i++){Physics.Point pt=tr.points.get(i);float x=r.left+(float)pt.x*r.width(),y=r.top+(float)pt.y*r.height();if(i==0){
                            if(tr.kind==Physics.STRIKER){Physics.Point next=tr.points.get(1);double dx=next.x-pt.x,dy=next.y-pt.y,len=Math.hypot(dx,dy);double offset=Math.min(len*.65,manual?o.scene.discs.get(o.scene.striker).r:.16);if(len>1e-6){x+=(float)(dx/len*offset*r.width());y+=(float)(dy/len*offset*r.height());}}
                            path.moveTo(x,y);
                        }else path.lineTo(x,y);}
                    c.drawPath(path,paint);paint.setPathEffect(null);
                    Physics.Point end=tr.points.get(tr.points.size()-1);
                    float x=r.left+(float)end.x*r.width(),y=r.top+(float)end.y*r.height();if(!o.result.eventLimit||tr.pocketed)c.drawCircle(x,y,dp(tr.pocketed?5:2.7f),paint);
                }
                c.restore();
            }
            banner(c,manual?(picked?"اسحب نحو الهدف · المس خارج اللوحة للخروج":"المس مركز المضرب · خارج اللوحة للخروج"):status,o==null?null:screenRect(o.board));
        }
        private void banner(Canvas c,String text,RectF board){
            paint.setPathEffect(null);paint.setStyle(Paint.Style.FILL);paint.setColor(0xee12232a);
            float top=dp(43);
            if(board!=null&&board.top<top+dp(30)&&board.bottom+dp(35)<getHeight())top=board.bottom+dp(4);
            paint.setTextSize(dp(12));paint.setTextAlign(Paint.Align.CENTER);
            float width=Math.min(getWidth()-dp(12),paint.measureText(text)+dp(22));
            c.drawRoundRect((getWidth()-width)/2,top,(getWidth()+width)/2,top+dp(27),dp(9),dp(9),paint);
            paint.setColor(Color.WHITE);c.drawText(text,getWidth()/2f,top+dp(18),paint);
        }
    }
}
