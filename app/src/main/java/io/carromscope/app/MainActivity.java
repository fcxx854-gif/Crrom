package io.carromscope.app;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.UserHandle;
import java.util.ArrayList;
import android.app.Activity;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.os.Handler;
import android.os.Looper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.graphics.drawable.GradientDrawable;

public final class MainActivity extends Activity {
    private static final int OVERLAY_REQUEST=401,CAPTURE_REQUEST=402;
    private final int bg=Color.rgb(16,25,30), card=Color.rgb(27,42,48), ink=Color.rgb(234,245,245), muted=Color.rgb(163,188,191), accent=Color.rgb(70,216,174);
    private LinearLayout root;
    private TextView state;
    private SharedPreferences prefs;
    private Boolean lastRunningState;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable refreshState=new Runnable(){
        @Override public void run(){if(state!=null)updateState();ui.postDelayed(this,500);}
    };
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        if(saved!=null){pendingProfile=saved.getParcelable("chosenProfile");launchDeadline=saved.getLong("deadline");}
        prefs=Prefs.get(this);getWindow().setStatusBarColor(bg);getWindow().setNavigationBarColor(bg);
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(bg);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(22),dp(24),dp(22),dp(24));root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);sc.addView(root);setContentView(sc);
        TextView name=txt("CarromScope",30,ink);name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);name.setGravity(Gravity.RIGHT);root.addView(name);
        root.addView(txt("توقع المسارات · 1.4.1 تجريبي",14,accent));space(18);
        state=txt("",14,muted);root.addView(state);space(10);
        LinearLayout launch=panel();
        button(launch,"اختيار اللعبة وبدء الرصد",true,v->chooseGame());
        launch.addView(txt("يعرض النسخ المثبّتة التي يتيحها أندرويد في الملف الحالي والملفات الإضافية. لا ينسخ اللعبة. قد يمنع ملف العمل التقاط الشاشة.",13,muted));
        button(launch,"تشغيل الطبقة العائمة",false,v->{pendingProfile=null;launchDeadline=0;startScope();});
        button(launch,"فتح Carrom المثبّتة",false,v->openGame());
        button(launch,"إعادة البحث التلقائي",false,v->command(ScopeService.RESCAN));
        button(launch,"إيقاف الالتقاط",false,v->{if(ScopeService.running)command(ScopeService.STOP);});
        space(14);
        LinearLayout help=panel();heading(help,"طريقة الاستخدام");
        help.addView(txt("١. اسمح بالظهور فوق التطبيقات والتقاط الشاشة كاملة.\n٢. افتح اللعبة ثم لوحة التدريب؛ يكتشف التطبيق حدود اللوحة والقطع تلقائيًا.\n٣. حرّك التصويب داخل اللعبة بالطريقة المعتادة. تظهر التوقعات عند قراءة دليل التصويب.\n٤. الحلقة الكاملة تحدد المضرب. إذا غاب المسار افتح الإشعار واختر «محاكاة» ثم أغلق لوحة الإشعارات. المس مركز المضرب واسحب نحو الهدف. تتجمّد مواقع القطع ويصبح اللمس للمحاكاة حتى تلمس خارج اللوحة أو تمر ٤٥ ثانية دون ضغطة جديدة.\n٥. إذا لم تظهر الحدود، اختر «إعادة البحث» من الإشعار.",15,muted));
        space(14);
        LinearLayout tune=panel();heading(tune,"ضبط التوقع");
        Switch marks=new Switch(this);
        marks.setText("علامات القطع قبل التصويب");marks.setTextColor(ink);
        marks.setChecked(prefs.getBoolean("markers",true));
        marks.setOnCheckedChangeListener((button,checked)->prefs.edit().putBoolean("markers",checked).apply());
        tune.addView(marks);
        slider(tune,"قوة الضربة", "power",1.0f,2.6f,1.65f,"%1.2f");
        slider(tune,"احتكاك اللوحة","drag",.35f,2.0f,1.10f,"%1.2f");
        slider(tune,"ارتداد الجدار","wall",.5f,.98f,.84f,"%1.2f");
        slider(tune,"ارتداد القطع","collision",.5f,.99f,.88f,"%1.2f");
        slider(tune,"نصف قطر القطعة","coin",.017f,.037f,.025f,"%1.3f");
        slider(tune,"نصف قطر المضرب","striker",.023f,.049f,.032f,"%1.3f");
        slider(tune,"حساسية تأكيد الدليل","confidence",.10f,.45f,.19f,"%1.2f");
        space(14);
        LinearLayout demo=panel();heading(demo,"تجربة محرك الفيزياء");
        demo.addView(txt("اسحب بإصبعك على اللوحة التجريبية لتغيير اتجاه التوقع دون التقاط الشاشة.",14,muted));
        DemoView board=new DemoView(this);demo.addView(board,new LinearLayout.LayoutParams(-1,dp(330)));space(14);
        root.addView(txt("خصوصية: يعمل محليًا ولا يرسل صور الشاشة. النسخة التجريبية تحتاج اختبارًا على لوحة لعب حقيقية. استخدمها في التدريب فقط وبما يوافق قواعد اللعبة.",13,muted));
        updateState();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        out.putParcelable("chosenProfile",pendingProfile);out.putLong("deadline",launchDeadline);
    }
    private static final String GAME="com.miniclip.carrom";
    private UserHandle pendingProfile;
    private long launchDeadline;
    private boolean foreground;
    private void chooseGame(){
        LauncherApps apps=getSystemService(LauncherApps.class);
        ArrayList<UserHandle> profiles=new ArrayList<>();
        ArrayList<String> labels=new ArrayList<>();
        UserHandle current=android.os.Process.myUserHandle();
        if(getPackageManager().getLaunchIntentForPackage(GAME)!=null){
            profiles.add(current);labels.add("Carrom · الملف الحالي");
        }
        if(apps!=null)try{
            for(UserHandle user:apps.getProfiles()){
                if(current.equals(user))continue;
                try{
                    if(findGame(apps,user)!=null){
                        profiles.add(user);
                        labels.add("Carrom · ملف إضافي "+(labels.size()+1));
                    }
                }catch(SecurityException|IllegalStateException ignored){/* inaccessible profile */}
            }
        }catch(SecurityException ignored){/* only the current user is visible */}
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setNegativeButton("إلغاء",null);
        if(profiles.isEmpty()){
            dialog.setTitle("لم تظهر نسخة متاحة").setMessage("ثبّت Carrom Pool أو فعّل الملف الذي توجد فيه اللعبة ثم أعد المحاولة. قد يخفي النظام بعض الملفات. لا ينشئ التطبيق نسخة جديدة.");
        }else{
            dialog.setTitle(ScopeService.running?"اختر اللعبة لفتحها":"اختر اللعبة لبدء الرصد وفتحها");
            dialog.setItems(labels.toArray(new String[0]),(d,i)->{
                pendingProfile=profiles.get(i);
                if(ScopeService.running)launchSelected();else startScope();
            });
        }
        dialog.show();
    }
    private android.content.ComponentName findGame(LauncherApps apps,UserHandle user){
        for(LauncherActivityInfo item:apps.getActivityList(GAME,user)){
            android.content.ComponentName name=item.getComponentName();
            if(GAME.equals(name.getPackageName())&&apps.isActivityEnabled(name,user))return name;
        }
        return null;
    }
    private void launchSelected(){
        UserHandle user=pendingProfile;pendingProfile=null;launchDeadline=0;
        if(user==null)return;
        if(android.os.Process.myUserHandle().equals(user)){openGame();return;}
        try{
            LauncherApps apps=getSystemService(LauncherApps.class);
            android.content.ComponentName name=apps==null?null:findGame(apps,user);
            if(name!=null){apps.startMainActivity(name,user,null,null);return;}
        }catch(RuntimeException ignored){/* profile disabled or removed during consent */}
        Toast.makeText(this,"تعذر فتح الملف المحدد. أوقف الالتقاط من الإشعار إذا انتهيت.",Toast.LENGTH_LONG).show();
    }
    private final Runnable waitForService=new Runnable(){
        @Override public void run(){
            if(!foreground||pendingProfile==null||launchDeadline==0)return;
            if(android.os.SystemClock.elapsedRealtime()>=launchDeadline){
                pendingProfile=null;launchDeadline=0;
                Toast.makeText(MainActivity.this,"تأخر بدء الرصد. تحقق من حالة الالتقاط ثم اختر اللعبة مجددًا.",Toast.LENGTH_LONG).show();
            }else if(ScopeService.running)launchSelected();
            else ui.postDelayed(this,100);
        }
    };
    @Override protected void onResume(){super.onResume();foreground=true;ui.post(waitForService);ui.removeCallbacks(refreshState);ui.post(refreshState);}
    @Override protected void onPause(){foreground=false;ui.removeCallbacks(waitForService);ui.removeCallbacks(refreshState);super.onPause();}
    private void openGame(){
        // Launch the user's separately installed game via the standard Android launcher.
        // This is intentionally not virtualization, injection, or installation.
        Intent game=getPackageManager().getLaunchIntentForPackage("com.miniclip.carrom");
        if(game==null){Toast.makeText(this,"لم نجد اللعبة المثبتة؛ افتحها بنفسك من شاشة التطبيقات.",Toast.LENGTH_LONG).show();return;}
        try{startActivity(game);}catch(ActivityNotFoundException e){Toast.makeText(this,"تعذر فتح اللعبة؛ افتحها من شاشة التطبيقات.",Toast.LENGTH_LONG).show();}
    }
    private void updateState(){
        boolean running=ScopeService.running;
        if(lastRunningState!=null&&lastRunningState==running)return;
        lastRunningState=running;
        state.setText(running?"● الالتقاط يعمل — تحكم من الإشعار":"○ الالتقاط متوقف");
        state.setTextColor(running?accent:muted);
    }
    private void startScope(){
        if(ScopeService.running){if(pendingProfile!=null){launchSelected();return;}Toast.makeText(this,"الخدمة تعمل بالفعل",Toast.LENGTH_SHORT).show();return;}
        if(!Settings.canDrawOverlays(this)){
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:"+getPackageName())),OVERLAY_REQUEST);return;
        }
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},403);
        else requestCapture();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] result){
        super.onRequestPermissionsResult(request,permissions,result);if(request==403)requestCapture();
    }
    private void requestCapture(){
        MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        // Android 14 offers single-app capture; request default display to keep the screen coordinates correct.
        Intent i;
        if(Build.VERSION.SDK_INT>=34)i=m.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay());
        else i=m.createScreenCaptureIntent();
        startActivityForResult(i,CAPTURE_REQUEST);
    }
    @Override protected void onActivityResult(int r,int code,Intent data){
        super.onActivityResult(r,code,data);
        if(r==OVERLAY_REQUEST){
            if(Settings.canDrawOverlays(this))startScope();else pendingProfile=null;
        }
        if(r==CAPTURE_REQUEST&&(code!=RESULT_OK||data==null))pendingProfile=null;
        if(r==CAPTURE_REQUEST&&code==RESULT_OK&&data!=null){
            Intent i=new Intent(this,ScopeService.class).setAction(ScopeService.START).putExtra("resultCode",code).putExtra("captureData",data);
            try{startForegroundService(i);}catch(RuntimeException e){pendingProfile=null;Toast.makeText(this,"تعذر تشغيل الخدمة؛ حاول مجددًا",Toast.LENGTH_LONG).show();return;}
            if(pendingProfile!=null){
                launchDeadline=android.os.SystemClock.elapsedRealtime()+6500;
                if(foreground)ui.post(waitForService);
                return;
            }
            Toast.makeText(this,"افتح لوحة التدريب؛ يبدأ البحث تلقائيًا",Toast.LENGTH_LONG).show();
        }
    }
    private void command(String action){
        if(!ScopeService.running){Toast.makeText(this,"شغّل الالتقاط أولًا",Toast.LENGTH_SHORT).show();return;}
        startService(new Intent(this,ScopeService.class).setAction(action));
    }
    private GradientDrawable shape(int color,float radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    private LinearLayout panel(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(15),dp(13),dp(15),dp(13));box.setBackground(shape(card,17));
        root.addView(box,new LinearLayout.LayoutParams(-1,-2));return box;
    }
    private void space(int n){View v=new View(this);root.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private TextView txt(String label,int size,int color){
        TextView t=new TextView(this);t.setText(label);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.RIGHT);t.setLineSpacing(dp(3),1f);return t;
    }
    private void heading(LinearLayout parent,String label){TextView t=txt(label,18,ink);t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);parent.addView(t);}
    private void button(LinearLayout parent,String title,boolean primary,View.OnClickListener listener){
        TextView b=txt(title,16,primary?bg:ink);b.setGravity(Gravity.CENTER);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setBackground(shape(primary?accent:0xff34484e,12));b.setPadding(dp(9),dp(12),dp(9),dp(12));b.setOnClickListener(listener);b.setFocusable(true);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(7);parent.addView(b,p);
    }
    private void slider(LinearLayout p,String label,String key,float min,float max,float initial,String fmt){
        TextView v=txt("",14,ink);p.addView(v);SeekBar bar=new SeekBar(this);bar.setMax(100);
        float value=prefs.getFloat(key,initial);bar.setProgress(Math.round((value-min)/(max-min)*100));v.setText(label+" — "+String.format(java.util.Locale.US,fmt,value));p.addView(bar);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
            public void onProgressChanged(SeekBar b,int progress,boolean fromUser){float f=min+(max-min)*progress/100f;v.setText(label+" — "+String.format(java.util.Locale.US,fmt,f));if(fromUser)prefs.edit().putFloat(key,f).apply();}
        });
    }
}
