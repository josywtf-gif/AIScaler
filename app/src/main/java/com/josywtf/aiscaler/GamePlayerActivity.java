package com.josywtf.aiscaler;

import android.app.Activity;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.opengl.GLSurfaceView;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

public final class GamePlayerActivity extends Activity {
    private GLSurfaceView gl;private GameRenderer renderer;private SessionLog sessionLog;private TextView hud;private FrameLayout root;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private IGameDisplay remote;private Surface inputSurface;private Shizuku.UserServiceArgs args;private String component;
    private boolean bound,opening,opened,inputReady,closed,touchActive,exiting,failed,modelPrompt;
    private java.util.concurrent.atomic.AtomicBoolean modelCancel;
    private android.app.Dialog modelDialog;
    private static GamePlayerActivity active;
    static boolean isActive(){return active!=null&&!active.closed;}
    static void stopActive(){if(active!=null)active.requestExit();}
    private long lastFrame,lastMove,lastRefreshCheck;private int fps,outputFps;private boolean seenFrame;
    private final Choreographer.FrameCallback pulse=new Choreographer.FrameCallback(){public void doFrame(long frameTime){if(!resumed||closed||exiting||failed||FrameGeneration.mode(Ui.prefs(GamePlayerActivity.this))==0)return;long now=System.nanoTime();if(now-lastRefreshCheck>=1_000_000_000L){lastRefreshCheck=now;updateDisplayCap();}if(renderer!=null&&renderer.needsPulse(frameTime))gl.requestRender();Choreographer.getInstance().postFrameCallback(this);}};
    private int sourceWidth,sourceHeight,sourceDensity;
    private Surface attachedSurface;private boolean resizing,resumed,firstLayout,stopped;
    private final Runnable backgroundExit=()->{if(stopped&&!closed&&!exiting)requestExit();};
    private final Runnable startWhenStable=()->maybeOpen();
    private MotionEvent lastTouch;
    private final Runnable geometryChanged=()->syncGeometry();
    private final Runnable timeout=()->{if(!opened&&!closed)showError("Нет ответа Shizuku");};
    private final Runnable stats=new Runnable(){public void run(){if(closed)return;if(opened&&seenFrame&&SystemClock.elapsedRealtime()-lastFrame>2200){fps=outputFps=0;updateFpsText();}main.postDelayed(this,1000);}};
    private final Shizuku.OnBinderDeadListener dead=()->showError("Shizuku отключён");
    private final SharedPreferences.OnSharedPreferenceChangeListener settings=(p,k)->{if(gl!=null)gl.requestRender();if("fpsHud".equals(k))updateHud();if("diagnosticLog".equals(k))updateSessionLog();if("frameMode".equals(k)){updatePulse();if(seenFrame&&!failed&&!exiting)updateFpsText();}if("stretch".equals(k)){cancelTouch();immersive();}};
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){if(closed)return;remote=IGameDisplay.Stub.asInterface(b);scheduleStart();}
        @Override public void onServiceDisconnected(ComponentName n){if(!closed)showError("Служба игрового экрана отключена");}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);component=getIntent().getStringExtra("task");
        if(component==null||!MainActivity.authorized()){finish();return;}
        active=this;
        int orientation=getIntent().getIntExtra("gameOrientation",ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if(orientation==ActivityInfo.SCREEN_ORIENTATION_BEHIND||orientation<ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED||orientation>ActivityInfo.SCREEN_ORIENTATION_LOCKED)orientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        // Unspecified lets Android apply its normal rotation policy. Fixed/sensor modes follow the game.
        if(orientation!=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)try{setRequestedOrientation(orientation);}catch(RuntimeException e){SessionErrors.record(this,"Ориентация: "+e);}
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams windowParams=getWindow().getAttributes();
        windowParams.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(windowParams);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        android.util.DisplayMetrics physical=new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(physical);
        int[] initial=scaled(getIntent().getIntExtra("initialWidth",physical.widthPixels),getIntent().getIntExtra("initialHeight",physical.heightPixels),getIntent().getIntExtra("initialDensity",physical.densityDpi));
        sourceWidth=initial[0];sourceHeight=initial[1];sourceDensity=initial[2];
        root=new FrameLayout(this);root.setFitsSystemWindows(false);root.setPadding(0,0,0,0);root.setBackgroundColor(0xff000000);setContentView(root);
        gl=new GLSurfaceView(this);gl.setEGLContextClientVersion(2);gl.setPreserveEGLContextOnPause(true);
        renderer=new GameRenderer(gl,Ui.prefs(this),sourceWidth,sourceHeight,new GameRenderer.Listener(){
            public void surface(Surface s){runOnUiThread(()->{if(closed)return;inputSurface=s;if(opened)scheduleGeometry();else scheduleStart();});}
            public void frame(int source,int output,int generated){runOnUiThread(()->{if(closed||failed||exiting||hud==null)return;seenFrame=true;lastFrame=SystemClock.elapsedRealtime();fps=source;outputFps=output;updateFpsText();updateHud();});}
            public void generationError(String msg){runOnUiThread(()->{if(closed||exiting||active!=GamePlayerActivity.this)return;SessionErrors.record(GamePlayerActivity.this,msg);Ui.prefs(GamePlayerActivity.this).edit().putInt("frameMode",0).apply();Toast.makeText(GamePlayerActivity.this,"Генерация отключена: "+msg,Toast.LENGTH_LONG).show();});}
            public void error(String msg){runOnUiThread(()->showError(msg));}
        });
        updateSessionLog();gl.setRenderer(renderer);gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);root.addView(gl,new FrameLayout.LayoutParams(-1,-1));root.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{if(right>left&&bottom>top){firstLayout=true;if(!opened)scheduleStart();}if(right-left!=oldRight-oldLeft||bottom-top!=oldBottom-oldTop)scheduleGeometry();});gl.setOnTouchListener((v,e)->touch(e));
        hud=Ui.text(this,"Запуск игрового экрана…",12,Ui.TEXT);Ui.pad(hud,8);hud.setBackground(Ui.bg(this,0xc0202020,12));FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);hp.setMargins(Ui.dp(this,12),Ui.dp(this,8),0,0);root.addView(hud,hp);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){v.post(()->immersive());}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        immersive();
        Ui.prefs(this).registerOnSharedPreferenceChangeListener(settings);Shizuku.addBinderDeadListener(dead);
        args=new Shizuku.UserServiceArgs(new ComponentName(this,GameDisplayService.class)).processNameSuffix("game_display").daemon(false).debuggable(false).version(4);
        try{bound=true;Shizuku.bindUserService(args,connection);main.postDelayed(timeout,35000);main.post(stats);}catch(RuntimeException e){showError("Не удалось подключить Shizuku");}
    }
    private void updateSessionLog(){
        if(renderer==null)return;
        if(Ui.prefs(this).getBoolean("diagnosticLog",false)){if(sessionLog==null){sessionLog=new SessionLog(this);renderer.sessionLog(sessionLog);sessionLog.event("session start");}}
        else if(sessionLog!=null){renderer.sessionLog(null);sessionLog.close();sessionLog=null;}
    }
    private void updateFpsText(){if(hud!=null)hud.setText(FrameGeneration.mode(Ui.prefs(this))>0?fps+" → "+outputFps+" FPS":outputFps+" FPS");}
    private void updateHud(){if(hud!=null)hud.setVisibility(!seenFrame||failed||exiting||Ui.prefs(this).getBoolean("fpsHud",false)?View.VISIBLE:View.GONE);}
    private void updateDisplayCap(){if(renderer!=null)renderer.displayCap(Math.round(getWindowManager().getDefaultDisplay().getRefreshRate()));}
    private void updatePulse(){
        Choreographer.getInstance().removeFrameCallback(pulse);
        int mode=FrameGeneration.mode(Ui.prefs(this));
        if(mode>0&&resumed&&NpuFrameGen.supported()&&!ModelStore.installed(this)){
            requestModel(mode);return;
        }
        float requested=0;
        if(FrameGeneration.fixed(mode))requested=mode;
        else if(mode>0){Display screen=getWindowManager().getDefaultDisplay();requested=screen.getRefreshRate();for(Display.Mode supported:screen.getSupportedModes()){if(supported.getPhysicalWidth()==screen.getMode().getPhysicalWidth()&&supported.getPhysicalHeight()==screen.getMode().getPhysicalHeight())requested=Math.max(requested,supported.getRefreshRate());}}
        WindowManager.LayoutParams lp=getWindow().getAttributes();lp.preferredRefreshRate=requested;getWindow().setAttributes(lp);
        updateDisplayCap();
        if(resumed&&!closed&&!failed&&!exiting&&mode>0)Choreographer.getInstance().postFrameCallback(pulse);
    }
    private void requestModel(int wanted){
        if(modelPrompt||closed||exiting)return;
        modelPrompt=true;
        Ui.prefs(this).edit().putInt("frameMode",0).apply();
        try{
            ModelStore.Spec spec=ModelStore.spec(this);
            String mb=String.format(java.util.Locale.US,"%.1f",spec.size/1048576.0);
            android.app.AlertDialog d=new android.app.AlertDialog.Builder(this)
                .setTitle("Установка генератора IFRNet-S")
                .setMessage("Для генерации на NPU Snapdragon нужно один раз скачать модель ("+mb+" МБ) из GitHub AIScaler. После установки интернет не требуется.")
                .setNegativeButton("Отмена",(dialog,which)->modelPrompt=false)
                .setPositiveButton("Скачать",(dialog,which)->downloadModel(wanted)).create();
            d.setOnCancelListener(dialog->modelPrompt=false);modelDialog=d;d.show();
        }catch(Exception e){modelPrompt=false;Toast.makeText(this,"Модель недоступна: "+e.getMessage(),Toast.LENGTH_LONG).show();}
    }
    private void downloadModel(int wanted){
        android.app.ProgressDialog d=new android.app.ProgressDialog(this);
        d.setTitle("IFRNet-S");d.setMessage("Скачивание из GitHub AIScaler…");d.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);d.setMax(100);
        java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();modelCancel=cancel;
        d.setCancelable(true);d.setCanceledOnTouchOutside(false);d.setOnCancelListener(dialog->cancel.set(true));modelDialog=d;d.show();
        Context app=getApplicationContext();
        new Thread(()->{
            String error=null;
            try{ModelStore.download(app,p->main.post(()->{if(!closed&&d.isShowing())d.setProgress(p);}),cancel::get);}
            catch(Exception e){error=e.getMessage();}
            final String result=error;
            main.post(()->{
                modelPrompt=false;modelCancel=null;
                if(closed||exiting||isFinishing())return;
                if(d.isShowing())d.dismiss();modelDialog=null;
                if(cancel.get())return;
                if(result!=null){Toast.makeText(this,"Не удалось скачать IFRNet-S: "+result,Toast.LENGTH_LONG).show();return;}
                Toast.makeText(this,"IFRNet-S установлен",Toast.LENGTH_SHORT).show();
                Ui.prefs(this).edit().putInt("frameMode",wanted).apply();
            });
        },"AIScaler-model-download").start();
    }
    private void immersive(){
        if(closed||isFinishing()||isDestroyed())return;
        // PhoneWindow.getInsetsController() can dereference a null DecorView
        // before setContentView() on HyperOS. Never call it at that point.
        View decor=getWindow().peekDecorView();
        if(decor==null)return;
        if(Build.VERSION.SDK_INT>=30){
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            if(!decor.isAttachedToWindow())return;
            WindowInsetsController controller=decor.getWindowInsetsController();
            if(controller!=null){
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
                return;
            }
        }
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)immersive();}
    private void scheduleStart(){if(closed||exiting||failed||opening||opened)return;main.removeCallbacks(startWhenStable);main.postDelayed(startWhenStable,350);}
    private void maybeOpen(){
        if(closed||exiting||failed||opening||opened||!resumed||!firstLayout||remote==null||inputSurface==null)return;
        if(!inputSurface.isValid()){scheduleStart();return;}
        opening=true;final IGameDisplay service=remote;final Surface surface=inputSurface;final String name=component;final int w=sourceWidth,h=sourceHeight,d=sourceDensity;
        worker.execute(()->{
            String result;
            try{result=service.open(surface,name,w,h,d);}catch(Exception e){result="ERROR|"+e.getClass().getSimpleName();}
            final String output=result;
            runOnUiThread(()->{if(closed||exiting||failed)return;opening=false;main.removeCallbacks(timeout);if(output==null||!output.startsWith("OK|")){showError(output==null?"Пустой ответ":output.replace("ERROR|",""));return;}opened=true;attachedSurface=surface;inputReady=output.endsWith("|INPUT");hud.setText("Ожидание кадра • "+sourceWidth+"×"+sourceHeight+(inputReady?"":" • ввод недоступен"));scheduleGeometry();});
        });
    }
    private static int[] scaled(int width,int height,int density){
        width=Math.max(1,width);height=Math.max(1,height);
        double scale=Math.min(1.0,Math.min(720.0/Math.min(width,height),2560.0/Math.max(width,height)));
        int w=Math.max(240,2*(int)Math.round(width*scale/2.0)),h=Math.max(240,2*(int)Math.round(height*scale/2.0));
        return new int[]{w,h,Math.max(72,Math.min(480,(int)Math.round(density*scale)))};
    }
    private void scheduleGeometry(){if(closed||exiting||failed)return;main.removeCallbacks(geometryChanged);main.postDelayed(geometryChanged,140);}
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);immersive();scheduleGeometry();}
    private void cancelTouch(){
        if(lastTouch!=null){if(touchActive&&remote!=null){try{lastTouch.setAction(MotionEvent.ACTION_CANCEL);remote.touch(lastTouch);}catch(Exception ignored){}}lastTouch.recycle();lastTouch=null;}touchActive=false;
    }
    private void syncGeometry(){
        if(closed||exiting||failed||!resumed||!opened||resizing||remote==null||inputSurface==null)return;
        if(!inputSurface.isValid()){scheduleGeometry();return;}
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        int[] next=scaled(root.getWidth()>0?root.getWidth():metrics.widthPixels,root.getHeight()>0?root.getHeight():metrics.heightPixels,metrics.densityDpi);
        final Surface surface=inputSurface;final boolean replace=surface!=attachedSurface;
        if(!replace&&next[0]==sourceWidth&&next[1]==sourceHeight&&next[2]==sourceDensity)return;
        cancelTouch();resizing=true;final IGameDisplay service=remote;
        gl.queueEvent(()->{
            try{renderer.prepareResize(next[0],next[1]);}catch(RuntimeException e){main.post(()->{resizing=false;showError("Изменение GPU-поверхности: "+e);});return;}
            main.post(()->{
                if(closed||exiting||failed||worker.isShutdown())return;
                worker.execute(()->{
                    String response;
                    try{response=service.reconfigure(surface,next[0],next[1],next[2],replace);}catch(Exception e){response="ERROR|"+e.getClass().getSimpleName();}
                    final String result=response;
                    main.post(()->{
                        if(closed||exiting||failed)return;resizing=false;
                        if(!"OK".equals(result)){
                            if(inputSurface!=surface){scheduleGeometry();return;}
                            showError(result==null?"Пустой ответ":result.replace("ERROR|",""));return;
                        }
                        sourceWidth=next[0];sourceHeight=next[1];sourceDensity=next[2];attachedSurface=surface;
                        gl.queueEvent(renderer::completeResize);scheduleGeometry();
                    });
                });
            });
        });
    }
    private boolean touch(MotionEvent original){
        IGameDisplay service=remote;if(!opened||!inputReady||resizing||service==null)return true;
        int action=original.getActionMasked();Rect r=GameRenderer.fit(gl.getWidth(),gl.getHeight(),sourceWidth,sourceHeight,Ui.prefs(this).getBoolean("stretch",true));
        if(action==MotionEvent.ACTION_DOWN)touchActive=r.contains((int)original.getX(),(int)original.getY());
        if(!touchActive||r.width()<=0||r.height()<=0)return true;
        long now=SystemClock.uptimeMillis();if(action==MotionEvent.ACTION_MOVE&&now-lastMove<8)return true;if(action==MotionEvent.ACTION_MOVE)lastMove=now;
        MotionEvent e=MotionEvent.obtainNoHistory(original);Matrix matrix=new Matrix();android.graphics.RectF c=Ui.prefs(this).getBoolean("stretch",true)?renderer.sourceCrop():new android.graphics.RectF(0,0,1,1);matrix.setRectToRect(new android.graphics.RectF(r),new android.graphics.RectF(c.left*sourceWidth,c.top*sourceHeight,c.right*sourceWidth,c.bottom*sourceHeight),Matrix.ScaleToFit.FILL);e.transform(matrix);
        try{service.touch(e);if(lastTouch!=null)lastTouch.recycle();lastTouch=MotionEvent.obtainNoHistory(e);}catch(Exception ignored){}finally{e.recycle();}
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){touchActive=false;if(lastTouch!=null){lastTouch.recycle();lastTouch=null;}}return true;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(e.getKeyCode()==KeyEvent.KEYCODE_BACK)return super.dispatchKeyEvent(e);
        if(opened&&inputReady&&!resizing&&remote!=null&&((e.getSource()&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD||(e.getSource()&InputDevice.SOURCE_DPAD)==InputDevice.SOURCE_DPAD)){try{remote.key(e);return true;}catch(Exception ignored){}}
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e){if(opened&&inputReady&&remote!=null&&(e.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){try{remote.touch(e);return true;}catch(Exception ignored){}}return super.dispatchGenericMotionEvent(e);}
    private void showError(String message){if(closed||exiting||hud==null)return;SessionErrors.record(this,message);failed=true;hud.setText("Игровой режим: "+message);updateHud();Choreographer.getInstance().removeFrameCallback(pulse);inputReady=false;opened=false;opening=false;main.removeCallbacks(timeout);IGameDisplay s=remote;if(s!=null&&!worker.isShutdown())worker.execute(()->{try{s.close();}catch(Exception ignored){}});}
    @Override protected void onResume(){super.onResume();resumed=true;stopped=false;main.removeCallbacks(backgroundExit);if(gl!=null){gl.onResume();gl.queueEvent(renderer::resumeGeneration);}immersive();updatePulse();scheduleStart();scheduleGeometry();}
    @Override protected void onPause(){resumed=false;Choreographer.getInstance().removeFrameCallback(pulse);cancelTouch();main.removeCallbacks(startWhenStable);if(gl!=null){gl.queueEvent(renderer::pauseGeneration);gl.onPause();}super.onPause();}
    @Override public void onBackPressed(){requestExit();}
    private void requestExit(){
        if(closed||exiting)return;exiting=true;if(gl!=null&&renderer!=null)gl.queueEvent(renderer::pauseGeneration);Choreographer.getInstance().removeFrameCallback(pulse);updateHud();cancelTouch();inputReady=false;main.removeCallbacks(timeout);if(hud!=null)hud.setText("Возврат игры на основной экран…");
        final IGameDisplay s=remote;
        if(s==null||worker.isShutdown()){finish();return;}
        worker.execute(()->{try{s.close();}catch(Exception ignored){}runOnUiThread(()->{if(!closed)finish();});});
    }
    @Override protected void onStop(){super.onStop();stopped=true;if(!isFinishing()){main.removeCallbacks(backgroundExit);main.postDelayed(backgroundExit,5000);}}
    @Override protected void onDestroy(){
        closed=true;if(modelCancel!=null)modelCancel.set(true);if(modelDialog!=null&&modelDialog.isShowing())modelDialog.dismiss();if(sessionLog!=null){if(renderer!=null)renderer.sessionLog(null);sessionLog.close();sessionLog=null;}Choreographer.getInstance().removeFrameCallback(pulse);cancelTouch();if(active==this)active=null;main.removeCallbacksAndMessages(null);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(settings);Shizuku.removeBinderDeadListener(dead);
        IGameDisplay s=remote;
        if(!worker.isShutdown())worker.execute(()->{if(s!=null)try{s.close();}catch(Exception ignored){}main.post(()->{if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}bound=false;});});worker.shutdown();
        if(renderer!=null&&gl!=null)gl.queueEvent(renderer::release);super.onDestroy();
    }
}
