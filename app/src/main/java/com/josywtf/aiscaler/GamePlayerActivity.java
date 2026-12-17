package com.josywtf.aiscaler;

import android.app.Activity;
import android.content.*;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.opengl.GLSurfaceView;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

public final class GamePlayerActivity extends Activity {
    private GLSurfaceView gl;private GameRenderer renderer;private TextView hud;private FrameLayout root;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private IGameDisplay remote;private Surface inputSurface;private Shizuku.UserServiceArgs args;private String component;
    private boolean bound,opening,opened,inputReady,closed,touchActive,exiting,failed;
    private static GamePlayerActivity active;
    static boolean isActive(){return active!=null&&!active.closed;}
    static void stopActive(){if(active!=null)active.requestExit();}
    private long lastFrame,lastMove;private int fps;
    private int sourceWidth,sourceHeight,sourceDensity;
    private final Runnable timeout=()->{if(!opened&&!closed)showError("Нет ответа Shizuku");};
    private final Runnable stats=new Runnable(){public void run(){if(closed)return;if(opened&&lastFrame>0&&SystemClock.elapsedRealtime()-lastFrame>2200)hud.setText("Кадры: 0/с"+(inputReady?"":" • ввод недоступен"));main.postDelayed(this,1000);}};
    private final Shizuku.OnBinderDeadListener dead=()->showError("Shizuku отключён");
    private final SharedPreferences.OnSharedPreferenceChangeListener settings=(p,k)->{if(gl!=null)gl.requestRender();};
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){if(closed)return;remote=IGameDisplay.Stub.asInterface(b);maybeOpen();}
        @Override public void onServiceDisconnected(ComponentName n){if(!closed)showError("Служба игрового экрана отключена");}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);component=getIntent().getStringExtra("task");
        if(component==null||!MainActivity.authorized()){finish();return;}
        active=this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams windowParams=getWindow().getAttributes();
        windowParams.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(windowParams);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        immersive();
        android.util.DisplayMetrics physical=new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(physical);
        int displayW=Math.max(physical.widthPixels,physical.heightPixels);
        int displayH=Math.max(1,Math.min(physical.widthPixels,physical.heightPixels));
        // Keep the physical aspect and logical dp dimensions. Scale only the pixel budget.
        double scale=Math.min(1.0,Math.min(720.0/displayH,2560.0/displayW));
        sourceWidth=Math.max(320,2*(int)Math.round(displayW*scale/2.0));
        sourceHeight=Math.max(240,2*(int)Math.round(displayH*scale/2.0));
        sourceDensity=Math.max(72,Math.min(480,(int)Math.round(physical.densityDpi*scale)));
        root=new FrameLayout(this);root.setFitsSystemWindows(false);root.setPadding(0,0,0,0);root.setBackgroundColor(0xff000000);setContentView(root);
        gl=new GLSurfaceView(this);gl.setEGLContextClientVersion(2);gl.setPreserveEGLContextOnPause(true);
        renderer=new GameRenderer(gl,Ui.prefs(this),sourceWidth,sourceHeight,new GameRenderer.Listener(){
            public void surface(Surface s){runOnUiThread(()->{if(closed)return;if(inputSurface!=null&&inputSurface!=s){showError("Поверхность изменилась. Перезапустите игру.");return;}inputSurface=s;maybeOpen();});}
            public void frame(int count){runOnUiThread(()->{if(closed)return;lastFrame=SystemClock.elapsedRealtime();fps=count;hud.setText("Кадры: "+(count==0?"—":count+"/с")+(inputReady?"":" • ввод недоступен"));});}
            public void error(String msg){runOnUiThread(()->showError(msg));}
        });
        gl.setRenderer(renderer);gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);root.addView(gl,new FrameLayout.LayoutParams(-1,-1));gl.setOnTouchListener((v,e)->touch(e));
        hud=Ui.text(this,"Запуск игрового экрана…",12,Ui.TEXT);Ui.pad(hud,8);hud.setBackground(Ui.bg(this,0xc0201a20,12));FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);hp.setMargins(Ui.dp(this,12),Ui.dp(this,8),0,0);root.addView(hud,hp);
        TextView exit=Ui.button(this,"Выход",false,this::requestExit);exit.setTextSize(12);exit.setMinHeight(Ui.dp(this,36));FrameLayout.LayoutParams ep=new FrameLayout.LayoutParams(Ui.dp(this,76),Ui.dp(this,36),Gravity.TOP|Gravity.RIGHT);ep.setMargins(0,Ui.dp(this,8),Ui.dp(this,12),0);root.addView(exit,ep);
        Ui.prefs(this).registerOnSharedPreferenceChangeListener(settings);Shizuku.addBinderDeadListener(dead);
        args=new Shizuku.UserServiceArgs(new ComponentName(this,GameDisplayService.class)).processNameSuffix("game_display").daemon(false).debuggable(false).version(3);
        try{bound=true;Shizuku.bindUserService(args,connection);main.postDelayed(timeout,35000);main.post(stats);}catch(RuntimeException e){showError("Не удалось подключить Shizuku");}
    }
    private void immersive(){if(Build.VERSION.SDK_INT>=30){WindowInsetsController c=getWindow().getInsetsController();if(c!=null){c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);c.hide(WindowInsets.Type.systemBars());}}getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)immersive();}
    private void maybeOpen(){
        if(closed||exiting||failed||opening||opened||remote==null||inputSurface==null)return;
        opening=true;final IGameDisplay service=remote;final Surface surface=inputSurface;final String name=component;
        worker.execute(()->{
            String result;
            try{result=service.open(surface,name,sourceWidth,sourceHeight,sourceDensity);}catch(Exception e){result="ERROR|"+e.getClass().getSimpleName();}
            final String output=result;
            runOnUiThread(()->{if(closed||exiting||failed)return;opening=false;main.removeCallbacks(timeout);if(output==null||!output.startsWith("OK|")){showError(output==null?"Пустой ответ":output.replace("ERROR|",""));return;}opened=true;inputReady=output.endsWith("|INPUT");hud.setText("Ожидание кадра • "+sourceWidth+"×"+sourceHeight+(inputReady?"":" • ввод недоступен"));});
        });
    }
    private boolean touch(MotionEvent original){
        IGameDisplay service=remote;if(!opened||!inputReady||service==null)return true;
        int action=original.getActionMasked();Rect r=GameRenderer.fit(gl.getWidth(),gl.getHeight(),sourceWidth,sourceHeight,Ui.prefs(this).getBoolean("stretch",false));
        if(action==MotionEvent.ACTION_DOWN)touchActive=r.contains((int)original.getX(),(int)original.getY());
        if(!touchActive||r.width()<=0||r.height()<=0)return true;
        long now=SystemClock.uptimeMillis();if(action==MotionEvent.ACTION_MOVE&&now-lastMove<8)return true;if(action==MotionEvent.ACTION_MOVE)lastMove=now;
        MotionEvent e=MotionEvent.obtainNoHistory(original);Matrix matrix=new Matrix();matrix.setRectToRect(new android.graphics.RectF(r),new android.graphics.RectF(0,0,sourceWidth,sourceHeight),Matrix.ScaleToFit.FILL);e.transform(matrix);
        try{service.touch(e);}catch(Exception ignored){}finally{e.recycle();}
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)touchActive=false;return true;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(e.getKeyCode()==KeyEvent.KEYCODE_BACK)return super.dispatchKeyEvent(e);
        if(opened&&inputReady&&remote!=null&&((e.getSource()&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD||(e.getSource()&InputDevice.SOURCE_DPAD)==InputDevice.SOURCE_DPAD)){try{remote.key(e);return true;}catch(Exception ignored){}}
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e){if(opened&&inputReady&&remote!=null&&(e.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){try{remote.touch(e);return true;}catch(Exception ignored){}}return super.dispatchGenericMotionEvent(e);}
    private void showError(String message){if(closed||exiting||hud==null)return;failed=true;hud.setText("Игровой режим: "+message);inputReady=false;opened=false;opening=false;main.removeCallbacks(timeout);IGameDisplay s=remote;if(s!=null&&!worker.isShutdown())worker.execute(()->{try{s.close();}catch(Exception ignored){}});}
    @Override protected void onResume(){super.onResume();if(gl!=null)gl.onResume();}
    @Override protected void onPause(){super.onPause();if(gl!=null)gl.onPause();}
    @Override public void onBackPressed(){requestExit();}
    private void requestExit(){
        if(closed||exiting)return;exiting=true;inputReady=false;main.removeCallbacks(timeout);if(hud!=null)hud.setText("Возврат игры на основной экран…");
        final IGameDisplay s=remote;
        if(s==null||worker.isShutdown()){finish();return;}
        worker.execute(()->{try{s.close();}catch(Exception ignored){}runOnUiThread(()->{if(!closed)finish();});});
    }
    @Override protected void onStop(){super.onStop();if(!isFinishing())requestExit();}
    @Override protected void onDestroy(){
        closed=true;if(active==this)active=null;main.removeCallbacksAndMessages(null);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(settings);Shizuku.removeBinderDeadListener(dead);
        IGameDisplay s=remote;
        if(!worker.isShutdown())worker.execute(()->{if(s!=null)try{s.close();}catch(Exception ignored){}main.post(()->{if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}bound=false;});});worker.shutdown();
        if(renderer!=null&&gl!=null)gl.queueEvent(renderer::release);super.onDestroy();
    }
}
