package com.josywtf.aiscaler;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;

public final class OverlayService extends Service {
    static volatile boolean running=false;
    private WindowManager wm; private View window; private boolean expanded;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if("side".equals(k)||"position".equals(k))show(expanded);};
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){super.onCreate();wm=getSystemService(WindowManager.class);Ui.prefs(this).registerOnSharedPreferenceChangeListener(listener);}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i!=null&&"STOP".equals(i.getAction())){stopSelf();return START_NOT_STICKY;}
        if(!Settings.canDrawOverlays(this)){stopSelf();return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("overlay","AIScaler • панель",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,OverlayService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(12,new Notification.Builder(this,"overlay").setSmallIcon(R.drawable.ic_app).setContentTitle("AIScaler").setContentText("Боковая панель активна • без захвата игры").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Остановить",stop).build()).build());
        if(window==null)show(false);return START_NOT_STICKY;
    }
    private void remove(){if(window!=null){try{wm.removeViewImmediate(window);}catch(IllegalArgumentException ignored){}window=null;}}
    private void show(boolean open){
        if(!Settings.canDrawOverlays(this)){stopSelf();return;}
        remove();expanded=open;
        boolean left="left".equals(Ui.prefs(this).getString("side","right"));
        android.graphics.Rect bounds=Build.VERSION.SDK_INT>=30?wm.getCurrentWindowMetrics().getBounds():new android.graphics.Rect(0,0,getResources().getDisplayMetrics().widthPixels,getResources().getDisplayMetrics().heightPixels);
        int height=open?Math.min(Ui.dp(this,430),Math.max(Ui.dp(this,100),bounds.height()-Ui.dp(this,64))):Ui.dp(this,74);
        int width=open?Math.min(Ui.dp(this,320),Math.max(Ui.dp(this,100),bounds.width()-Ui.dp(this,28))):Ui.dp(this,22);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(width,height,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|(left?Gravity.LEFT:Gravity.RIGHT);lp.y=Math.max(0,(bounds.height()-height-Ui.dp(this,64))*Ui.prefs(this).getInt("position",50)/100);
        if(!open){
            FrameLayout hit=new FrameLayout(this);View strip=new View(this);strip.setBackground(Ui.bg(this,0xffa6d86b,6));FrameLayout.LayoutParams sl=new FrameLayout.LayoutParams(Ui.dp(this,5),Ui.dp(this,48),Gravity.CENTER_VERTICAL|(left?Gravity.LEFT:Gravity.RIGHT));hit.addView(strip,sl);
            hit.setContentDescription("Открыть AIScaler");hit.setOnClickListener(v->show(true));hit.setOnTouchListener(new View.OnTouchListener(){float x,y;public boolean onTouch(View v,android.view.MotionEvent e){switch(e.getActionMasked()){case MotionEvent.ACTION_DOWN:x=e.getRawX();y=e.getRawY();return true;case MotionEvent.ACTION_UP:float dx=e.getRawX()-x,dy=e.getRawY()-y;if(Math.abs(dx)<Ui.dp(OverlayService.this,12)&&Math.abs(dy)<Ui.dp(OverlayService.this,12)){v.performClick();}else if((left?dx:-dx)>Ui.dp(OverlayService.this,12)&&Math.abs(dx)>Math.abs(dy)){show(true);}return true;default:return true;}}});window=hit;
        }else{
            ScrollView scroll=new ScrollView(this);scroll.setBackground(Ui.bg(this,0xff202620,22));scroll.setClipToOutline(true);
            LinearLayout l=Ui.col(this);int pad=Ui.dp(this,16);l.setPadding(pad,pad,pad,pad);scroll.addView(l);
            l.addView(Ui.text(this,"AIS / LIVE CONTROL",11,Ui.ACCENT));Ui.space(l,6);l.addView(Ui.heading(this,"AIScaler",24));Ui.space(l,6);
            l.addView(Ui.text(this,"Демо • настройки сохраняются; обработка игр ещё не включена",12,Ui.MUTED));Ui.space(l,12);Ui.filters(l);
            Ui.space(l,8);l.addView(Ui.button(this,"Сбросить параметры",false,()->{Ui.prefs(this).edit().putInt("sharp",30).putInt("sat",100).putInt("contrast",100).apply();show(true);}));
            Ui.space(l,8);l.addView(Ui.button(this,"Свернуть",true,()->show(false)));window=scroll;
        }
        try{wm.addView(window,lp);running=true;if(open){window.setAlpha(0f);window.setTranslationX(left?-Ui.dp(this,24):Ui.dp(this,24));window.animate().alpha(1f).translationX(0).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();}}catch(RuntimeException e){window=null;running=false;stopSelf();}
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);if(window!=null)show(expanded);}
    @Override public void onDestroy(){running=false;Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(listener);remove();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
