package com.josywtf.aiscaler;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.Collections;
import rikka.shizuku.Shizuku;

public final class OverlayService extends Service {
    static volatile boolean running, connecting;
    static volatile String error;
    private static OverlayService instance;
    // All window changes and player lifecycle callbacks run on the main thread.
    static void playerStarted(){OverlayService s=instance;if(s!=null&&s.running&&!s.destroyed)s.show(false);}
    static void playerFinished(){OverlayService s=instance;if(s!=null&&s.running&&!s.destroyed)s.show(false);}
    static boolean playerBack(){OverlayService s=instance;if(s==null||!s.running||s.destroyed)return false;
        if(s.expanded)s.collapse();else s.show(true);return !s.destroyed&&s.running;
    }
    private WindowManager wm; private View window; private View sheet; private boolean expanded,bound,closing,destroyed;
    private IEngineSession engine;private boolean activating;private final java.util.concurrent.ExecutorService taskWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private Shizuku.UserServiceArgs args; private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable timeout=()->fail("Нет ответа службы Shizuku");
    private final Shizuku.OnBinderDeadListener dead=()->fail("Shizuku отключён");
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(("side".equals(k)||"position".equals(k))&&running)show(expanded);};
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){if(destroyed)return;handler.removeCallbacks(timeout);try{engine=IEngineSession.Stub.asInterface(b);if(engine.uid()!=2000){fail("Неверный UID Shizuku");return;}connecting=false;show(false);}catch(Exception e){fail("Не удалось открыть сессию Shizuku");}}
        @Override public void onServiceDisconnected(ComponentName n){fail("Служба Shizuku отключена");}
    };
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){super.onCreate();instance=this;wm=getSystemService(WindowManager.class);Ui.prefs(this).registerOnSharedPreferenceChangeListener(listener);Shizuku.addBinderDeadListener(dead);}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i!=null&&"STOP".equals(i.getAction())){stopSelf();return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("overlay","AIScaler",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,OverlayService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(12,new Notification.Builder(this,"overlay").setSmallIcon(R.drawable.ic_app).setContentTitle("AIScaler").setContentText("Сессия боковой панели").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Остановить",stop).build()).build());
        if(!Settings.canDrawOverlays(this)||!MainActivity.authorized()){fail("Требуются разрешения");return START_NOT_STICKY;}
        if(bound)return START_NOT_STICKY;
        try{error=null;connecting=true;PanelTileService.refresh(this);args=new Shizuku.UserServiceArgs(new ComponentName(this,EngineSession.class)).processNameSuffix("engine_session").daemon(false).debuggable(false).version(5);bound=true;handler.postDelayed(timeout,12000);Shizuku.bindUserService(args,connection);}catch(RuntimeException e){fail("Ошибка подключения Shizuku");}
        return START_NOT_STICKY;
    }
    private void startProcessing(){
        if(GamePlayerActivity.isActive()||activating||engine==null||!MainActivity.authorized())return;
        activating=true;final IEngineSession session=engine;
        taskWorker.execute(()->{
            String result;try{result=session.foreground();}catch(Exception e){result="ERROR|"+e.getClass().getSimpleName();}
            final String answer=result;
            handler.post(()->{
                activating=false;if(destroyed||!running||!expanded)return;
                if(answer==null||!answer.startsWith("OK|")){Toast.makeText(this,answer==null?"Игра не найдена":answer.replace("ERROR|",""),Toast.LENGTH_LONG).show();return;}
                try{
                    String[] parts=answer.split("\\|",3);String token=parts[1];TaskTransfer.Task task=TaskTransfer.decode(token);
                    android.content.pm.PackageManager pm=getPackageManager();
                    Intent home=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                    for(android.content.pm.ResolveInfo info:pm.queryIntentActivities(home,0))if(info.activityInfo!=null&&task.pkg.equals(info.activityInfo.packageName))throw new IllegalStateException("Откройте игру, а не рабочий стол");
                    if(pm.getLaunchIntentForPackage(task.pkg)==null)throw new IllegalStateException("Откройте обычное игровое приложение");
                    int orientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                    if(parts.length==3)try{String cls=parts[2];if(cls.startsWith("."))cls=task.pkg+cls;
                        orientation=pm.getActivityInfo(new ComponentName(task.pkg,cls),0).screenOrientation;
                    }catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
                    android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();wm.getDefaultDisplay().getRealMetrics(metrics);
                    Intent player=new Intent(this,GamePlayerActivity.class).putExtra("task",token)
                        .putExtra("gameOrientation",orientation).putExtra("initialWidth",metrics.widthPixels)
                        .putExtra("initialHeight",metrics.heightPixels).putExtra("initialDensity",metrics.densityDpi).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
                    startActivity(player);collapse();
                }catch(RuntimeException e){Toast.makeText(this,"Не удалось включить: "+e.getMessage(),Toast.LENGTH_LONG).show();}
            });
        });
    }
    private void fail(String reason){if(destroyed)return;error=reason;connecting=false;running=false;PanelTileService.refresh(this);stopSelf();}
    private void remove(){if(window!=null){window.animate().cancel();if(sheet!=null)sheet.animate().cancel();try{wm.removeViewImmediate(window);}catch(RuntimeException ignored){}window=null;sheet=null;}closing=false;}
    private void collapse(){if(!expanded||closing)return;closing=true;View panel=sheet;if(panel==null){show(false);return;}boolean left="left".equals(Ui.prefs(this).getString("side","right"));if(window!=null)window.animate().alpha(0f).setDuration(190).setInterpolator(Ui.EASE).start();panel.animate().translationX(left?-panel.getWidth():panel.getWidth()).alpha(0f).setDuration(190).setInterpolator(Ui.EASE).withEndAction(()->{if(!destroyed&&sheet==panel)show(false);}).start();}
    private void show(boolean open){
        if(destroyed)return;
        if(!Settings.canDrawOverlays(this)||!MainActivity.authorized()){fail("Разрешение отозвано");return;}
        remove();expanded=open;
        if(!open&&GamePlayerActivity.isActive())return;
        boolean left="left".equals(Ui.prefs(this).getString("side","right"));
        Rect bounds=Build.VERSION.SDK_INT>=30?wm.getCurrentWindowMetrics().getBounds():new Rect(0,0,getResources().getDisplayMetrics().widthPixels,getResources().getDisplayMetrics().heightPixels);
        int height=Ui.dp(this,82),width=Ui.dp(this,24);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(open?-1:width,open?-1:height,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,(open?0:WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
        if(open){
            if(Build.VERSION.SDK_INT>=30)lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }else{
            lp.flags|=WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            if(Build.VERSION.SDK_INT>=30)lp.setFitInsetsTypes(0);
            if(Build.VERSION.SDK_INT>=28)lp.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            android.util.DisplayMetrics real=new android.util.DisplayMetrics();wm.getDefaultDisplay().getRealMetrics(real);
            bounds.set(0,0,real.widthPixels,real.heightPixels);
        }
        lp.gravity=Gravity.TOP|(left?Gravity.LEFT:Gravity.RIGHT);lp.y=open?0:Math.max(0,(bounds.height()-height)*Ui.prefs(this).getInt("position",50)/100);
        if(!open){
            FrameLayout hit=new FrameLayout(this);View strip=new View(this);strip.setBackground(Ui.glass(this,true,12));FrameLayout.LayoutParams sl=new FrameLayout.LayoutParams(Ui.dp(this,5),Ui.dp(this,54),Gravity.CENTER_VERTICAL|(left?Gravity.LEFT:Gravity.RIGHT));hit.addView(strip,sl);
            hit.setContentDescription("Открыть AIScaler свайпом к центру");hit.setOnClickListener(v->show(true));
            hit.addOnLayoutChangeListener((v,a,b,c,d,e,f,g,h)->v.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0,0,v.getWidth(),v.getHeight()))));
            hit.setOnTouchListener(new View.OnTouchListener(){float x,y;boolean fired;public boolean onTouch(View v,MotionEvent e){switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:x=e.getRawX();y=e.getRawY();fired=false;return true;
                case MotionEvent.ACTION_MOVE:float dx=e.getRawX()-x,dy=e.getRawY()-y;if(!fired&&(left?dx:-dx)>Ui.dp(OverlayService.this,12)&&Math.abs(dx)>Math.abs(dy)){fired=true;v.post(()->{if(window==v)show(true);});}return true;
                case MotionEvent.ACTION_UP:if(!fired&&Math.abs(e.getRawX()-x)<Ui.dp(OverlayService.this,8)&&Math.abs(e.getRawY()-y)<Ui.dp(OverlayService.this,8))v.performClick();return true;
                case MotionEvent.ACTION_CANCEL:return true;default:return true;}}});
            window=hit;
        }else{
            FrameLayout scrim=new FrameLayout(this){@Override public boolean dispatchKeyEvent(KeyEvent e){if(e.getKeyCode()==KeyEvent.KEYCODE_BACK){if(e.getAction()==KeyEvent.ACTION_UP)collapse();return true;}return super.dispatchKeyEvent(e);}};scrim.setFocusableInTouchMode(true);scrim.setBackgroundColor(0x50000000);scrim.setOnClickListener(v->collapse());scrim.setContentDescription("Закрыть панель");
            ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);scroll.setBackgroundColor(0xff000000);scroll.setClickable(true);scroll.setOnClickListener(v->{});
            LinearLayout content=Ui.col(this);Ui.pad(content,12);content.setClickable(true);scroll.addView(content);
            content.setOnApplyWindowInsetsListener((v,insets)->{int pad=Ui.dp(this,12);android.view.DisplayCutout cutout=insets.getDisplayCutout();
                v.setPadding(pad+(left&&cutout!=null?cutout.getSafeInsetLeft():0),pad+(cutout==null?0:cutout.getSafeInsetTop()),pad+(!left&&cutout!=null?cutout.getSafeInsetRight():0),pad+(cutout==null?0:cutout.getSafeInsetBottom()));return insets;});
            LinearLayout title=Ui.row(this);
            title.addView(Ui.heading(this,"AIScaler",20),new LinearLayout.LayoutParams(0,-2,1));
            boolean active=GamePlayerActivity.isActive();
            TextView launch=Ui.button(this,active?"Прекратить":"Перехватить",!active,()->{
                if(GamePlayerActivity.isActive()){GamePlayerActivity.stopActive();collapse();return;}
                startProcessing();
            });
            if(active)Ui.styleDanger(launch);
            launch.setTextSize(13);launch.setMinHeight(Ui.dp(this,40));launch.setPadding(Ui.dp(this,10),Ui.dp(this,7),Ui.dp(this,10),Ui.dp(this,7));launch.setContentDescription(active?"Прекратить и закрыть игру":"Перехватить игру");title.addView(launch);content.addView(title);
            Ui.space(content,6);Ui.line(content);
            Ui.space(content,6);TextView qualityTitle=Ui.heading(this,"НАСТРОЙКИ КАЧЕСТВА",11);qualityTitle.setTextColor(Ui.MUTED);content.addView(qualityTitle);
            Ui.upscaling(content);Ui.filters(content);Ui.generation(content);Ui.line(content);
            Ui.stretch(content);Ui.switchSetting(content,"Статистика FPS","fpsHud");
            int panelW=Math.min(Ui.dp(this,320),Math.max(Ui.dp(this,160),bounds.width()-Ui.dp(this,24)));
            FrameLayout.LayoutParams position=new FrameLayout.LayoutParams(panelW,-1,Gravity.TOP|(left?Gravity.LEFT:Gravity.RIGHT));scrim.addView(scroll,position);window=scrim;sheet=scroll;
        }
        try{wm.addView(window,lp);if(open){window.requestFocus();if(Build.VERSION.SDK_INT>=33&&window.findOnBackInvokedDispatcher()!=null)window.findOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,this::collapse);}running=true;PanelTileService.refresh(this);if(open&&sheet!=null){boolean animate=android.animation.ValueAnimator.areAnimatorsEnabled();window.setAlpha(animate?0f:1f);sheet.setAlpha(animate?0f:1f);sheet.setTranslationX(animate?(left?-Ui.dp(this,320):Ui.dp(this,320)):0);window.animate().alpha(1f).setDuration(220).setInterpolator(Ui.EASE).start();sheet.animate().alpha(1f).translationX(0).setDuration(290).setInterpolator(Ui.EASE).start();}}catch(RuntimeException e){remove();fail("Не удалось открыть панель");}
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);if(running)show(expanded);}
    @Override public void onDestroy(){destroyed=true;if(instance==this)instance=null;GamePlayerActivity.stopActive();taskWorker.shutdownNow();running=false;connecting=false;PanelTileService.refresh(this);handler.removeCallbacksAndMessages(null);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(listener);Shizuku.removeBinderDeadListener(dead);remove();if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}bound=false;stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
