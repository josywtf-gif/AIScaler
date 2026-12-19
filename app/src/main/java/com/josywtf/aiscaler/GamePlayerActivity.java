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
    private GLSurfaceView gl;private SurfaceView directView;private boolean directOutput;private int directBufferW,directBufferH;private GameRenderer renderer;private SessionLog sessionLog;private TextView hud;private FrameLayout root;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private IGameDisplay remote;private Surface inputSurface;private Shizuku.UserServiceArgs args;private String component;
    private boolean bound,opening,opened,inputReady,closed,touchActive,exiting,failed;
    private static GamePlayerActivity active;
    static boolean isActive(){return active!=null&&!active.closed;}
    static void stopActive(){if(active!=null)active.requestExit();}
    static int[] panelSize(){
        GamePlayerActivity a=active;
        if(a==null||a.closed||!a.opened||a.root==null||a.root.getWidth()<=0||a.root.getHeight()<=0)return null;
        Rect picture=a.outputPicture();
        return new int[]{a.sourceWidth,a.sourceHeight,picture.width(),picture.height(),a.resizing?1:0,a.directOutput?1:0,a.verifiedWidth,a.verifiedHeight,a.verified?1:0,a.baselineWidth,a.baselineHeight};
    }
    private long lastFrame,lastMove,lastRefreshCheck;private int fps,outputFps;private boolean seenFrame;
    private final Choreographer.FrameCallback pulse=new Choreographer.FrameCallback(){public void doFrame(long frameTime){if(!resumed||closed||exiting||failed||FrameGeneration.mode(Ui.prefs(GamePlayerActivity.this))==0)return;long now=System.nanoTime();if(now-lastRefreshCheck>=1_000_000_000L){lastRefreshCheck=now;updateDisplayCap();}if(renderer!=null&&renderer.needsPulse(frameTime))gl.requestRender();Choreographer.getInstance().postFrameCallback(this);}};
    private int taskWidth,taskHeight,baselineWidth,baselineHeight,outputWidth,outputHeight;private int sourceWidth,sourceHeight,sourceDensity,verifiedWidth,verifiedHeight;private boolean verified;private String cpuTemp="";private int batteryTemp=Integer.MIN_VALUE,batteryPct=-1;private long lastThermal;private boolean thermalPending;
    private Surface attachedSurface;private boolean resizing,resumed,firstLayout,stopped;
    private final Runnable backgroundExit=()->{if(stopped&&!closed&&!exiting)requestExit();};
    private final Runnable startWhenStable=()->maybeOpen();
    private MotionEvent lastTouch;
    private final Runnable geometryChanged=()->syncGeometry();
    private final Runnable timeout=()->{if(!opened&&!closed)showError("Нет ответа Shizuku");};
    private final Runnable stats=new Runnable(){public void run(){if(closed)return;if(opened&&seenFrame&&SystemClock.elapsedRealtime()-lastFrame>2200){fps=outputFps=0;updateFpsText();}if(resumed&&opened&&!failed&&!exiting){refreshThermals();if(seenFrame&&Ui.prefs(GamePlayerActivity.this).getBoolean("fpsHud",false))updateFpsText();}main.postDelayed(this,1000);}};
    private final Shizuku.OnBinderDeadListener dead=()->showError("Shizuku отключён");
    private final SharedPreferences.OnSharedPreferenceChangeListener settings=(p,k)->{if(gl!=null)gl.requestRender();if("fpsHud".equals(k)){updateHud();refreshThermals();if(seenFrame&&!failed&&!exiting)updateFpsText();}if("diagnosticLog".equals(k))updateSessionLog();if("frameMode".equals(k)){updatePulse();if(seenFrame&&!failed&&!exiting)updateFpsText();}if("stretch".equals(k)){cancelTouch();layoutOutput();immersive();}if(AIRenderScale.ENABLED.equals(k)){cancelTouch();layoutOutput();}if(AIRenderScale.ENABLED.equals(k)||AIRenderScale.MODE.equals(k))scheduleGeometry();};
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
        directOutput=false;
        int initialW=getIntent().getIntExtra("initialWidth",physical.widthPixels),initialH=getIntent().getIntExtra("initialHeight",physical.heightPixels);
        taskWidth=Math.max(1,getIntent().getIntExtra("taskWidth",initialW));taskHeight=Math.max(1,getIntent().getIntExtra("taskHeight",initialH));
        setOutputGeometry(initialW>=initialH);
        int initialDpi=scaledDensity(getIntent().getIntExtra("initialDensity",physical.densityDpi),initialW,initialH);
        int[] initial=AIRenderScale.size(baselineWidth,baselineHeight,initialDpi,Ui.prefs(this),directOutput);
        sourceWidth=initial[0];sourceHeight=initial[1];sourceDensity=initial[2];
        root=new FrameLayout(this);root.setFitsSystemWindows(false);root.setPadding(0,0,0,0);root.setBackgroundColor(0xff000000);setContentView(root);
        if(directOutput){
            // Diagnostic output: the virtual display is the producer of this Surface.
            // No SurfaceTexture, EGL, shaders, readback or frame generation in this route.
            directView=new SurfaceView(this);
            SurfaceHolder holder=directView.getHolder();
            holder.setFormat(android.graphics.PixelFormat.RGBX_8888);
            holder.setFixedSize(sourceWidth,sourceHeight);
            holder.addCallback(new SurfaceHolder.Callback(){
                public void surfaceCreated(SurfaceHolder h){if(closed)return;inputSurface=h.getSurface();if(opened)scheduleGeometry();else scheduleStart();}
                public void surfaceChanged(SurfaceHolder h,int format,int w,int height){if(closed)return;directBufferW=w;directBufferH=height;inputSurface=h.getSurface();if(opened)scheduleGeometry();else scheduleStart();}
                public void surfaceDestroyed(SurfaceHolder h){inputSurface=null;attachedSurface=null;directBufferW=directBufferH=0;cancelTouch();}
            });
            root.addView(directView,new FrameLayout.LayoutParams(-1,-1));
            directView.setOnTouchListener((v,e)->touch(e));
        }else{
        gl=new GLSurfaceView(this);gl.getHolder().setFormat(android.graphics.PixelFormat.RGBX_8888);gl.setEGLContextClientVersion(((android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE)).getDeviceConfigurationInfo().reqGlEsVersion>=0x30000?3:2);gl.setEGLConfigChooser(8,8,8,0,0,0);gl.setPreserveEGLContextOnPause(true);
        renderer=new GameRenderer(gl,Ui.prefs(this),sourceWidth,sourceHeight,new GameRenderer.Listener(){
            public void surface(Surface s){runOnUiThread(()->{if(closed)return;inputSurface=s;if(opened)scheduleGeometry();else scheduleStart();});}
            public void frame(int source,int output,int generated){runOnUiThread(()->{if(closed||failed||exiting||hud==null)return;seenFrame=true;lastFrame=SystemClock.elapsedRealtime();fps=source;outputFps=output;updateFpsText();updateHud();});}
            public void generationError(String msg){runOnUiThread(()->{if(closed||exiting||active!=GamePlayerActivity.this)return;SessionErrors.record(GamePlayerActivity.this,msg);Ui.prefs(GamePlayerActivity.this).edit().putInt("frameMode",0).apply();Toast.makeText(GamePlayerActivity.this,"Генерация отключена: "+msg,Toast.LENGTH_LONG).show();});}
            public void upscaleError(String msg){runOnUiThread(()->{if(closed||exiting||active!=GamePlayerActivity.this)return;SessionErrors.record(GamePlayerActivity.this,msg);Ui.prefs(GamePlayerActivity.this).edit().putBoolean(AIRenderScale.ENABLED,false).apply();Toast.makeText(GamePlayerActivity.this,"FSR отключён: "+msg,Toast.LENGTH_LONG).show();});}
            public void error(String msg){runOnUiThread(()->showError(msg));}
        });
        gl.setRenderer(renderer);gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);gl.getHolder().setFixedSize(outputWidth,outputHeight);root.addView(gl,new FrameLayout.LayoutParams(-1,-1));gl.setOnTouchListener((v,e)->touch(e));
        }
        updateSessionLog();
        root.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{if(right>left&&bottom>top){firstLayout=true;configureOutput(right-left,bottom-top);layoutOutput();if(!opened)scheduleStart();}if(right-left!=oldRight-oldLeft||bottom-top!=oldBottom-oldTop)scheduleGeometry();});
        hud=Ui.text(this,"Запуск игрового экрана…",12,Ui.TEXT);Ui.pad(hud,8);hud.setBackground(Ui.bg(this,0xc0202020,12));FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);hp.setMargins(Ui.dp(this,12),Ui.dp(this,8),0,0);root.addView(hud,hp);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){v.post(()->immersive());}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        immersive();
        Ui.prefs(this).registerOnSharedPreferenceChangeListener(settings);Shizuku.addBinderDeadListener(dead);
        args=new Shizuku.UserServiceArgs(new ComponentName(this,GameDisplayService.class)).processNameSuffix("game_display").daemon(false).debuggable(false).version(12);
        try{bound=true;Shizuku.bindUserService(args,connection);main.postDelayed(timeout,35000);main.post(stats);}catch(RuntimeException e){showError("Не удалось подключить Shizuku");}
    }
    private void updateSessionLog(){
        if(Ui.prefs(this).getBoolean("diagnosticLog",false)){if(sessionLog==null){sessionLog=new SessionLog(this);if(renderer!=null)renderer.sessionLog(sessionLog);sessionLog.event("session start output="+(directOutput?"direct_surface":"gles")+" src="+sourceWidth+"x"+sourceHeight+" density="+sourceDensity);}}
        else if(sessionLog!=null){if(renderer!=null)renderer.sessionLog(null);sessionLog.close();sessionLog=null;}
    }
    private void updateFpsText(){
        if(hud==null||failed||exiting||!seenFrame||!Ui.prefs(this).getBoolean("fpsHud",false))return;
        android.content.SharedPreferences p=Ui.prefs(this);
        StringBuilder text=new StringBuilder();
        if(AIRenderScale.enabled(p)){
            Rect picture=outputPicture();int ow=picture.width(),oh=picture.height();
            text.append("FSR ").append(sourceWidth).append("×").append(sourceHeight).append(" → ").append(ow).append("×").append(oh);
            if(resizing||!verified)text.append(" …");
            else if(verifiedWidth!=sourceWidth||verifiedHeight!=sourceHeight)text.append(" !");
            text.append('\n');
        }
        if(FrameGeneration.mode(p)>0)text.append("FG ").append(fps).append(" → ").append(outputFps).append(" FPS");
        else text.append(outputFps).append(" FPS");
        if(outputFps>0)text.append(String.format(java.util.Locale.US," • %.1f ms",1000.0/outputFps));
        text.append("\nCPU ").append(cpuTemp.isEmpty()?"—":cpuTemp+" °C");
        text.append("\nАКБ ").append(batteryTemp==Integer.MIN_VALUE?"—":String.format(java.util.Locale.US,"%.1f °C",batteryTemp/10.0));
        text.append("\nЗаряд ").append(batteryPct<0?"—":batteryPct+"%");
        String value=text.toString();if(!value.contentEquals(hud.getText()))hud.setText(value);
    }
    private void refreshThermals(){
        android.content.SharedPreferences p=Ui.prefs(this);
        if(!resumed||!opened||closed||failed||exiting||(!p.getBoolean("fpsHud",false)&&sessionLog==null))return;
        long now=SystemClock.elapsedRealtime();if(now-lastThermal<3000||thermalPending)return;lastThermal=now;
        Intent batt=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if(batt!=null){batteryTemp=batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);int l=batt.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),s=batt.getIntExtra(BatteryManager.EXTRA_SCALE,-1);batteryPct=l>=0&&s>0?Math.round(100f*l/s):-1;}
        final IGameDisplay service=remote;if(service==null||worker.isShutdown()||resizing)return;
        final boolean logGpu=sessionLog!=null;
        thermalPending=true;worker.execute(()->{
            String value;try{value=service.cpuTemperature();}catch(Exception e){value="";}
            final String result=value==null?"":value;
            String gpu="gpu_temp_c=unavailable gpu_freq_hz=unavailable gpu_busy_pct=unavailable";if(logGpu)try{String stats=service.gpuStats();if(stats!=null&&!stats.isEmpty())gpu=stats;}catch(Exception ignored){}
            final String gpuStats=gpu;
            main.post(()->{thermalPending=false;if(closed||failed||exiting)return;cpuTemp=result;if(sessionLog!=null)sessionLog.event("cpu_temp_c="+(cpuTemp.isEmpty()?"unavailable":cpuTemp)+" battery_pct="+batteryPct+" battery_temp_deci_c="+batteryTemp+" "+gpuStats);updateFpsText();});
        });
    }
    private void readVerifiedSize(String reply,int index){
        verified=false;verifiedWidth=verifiedHeight=0;
        try{String[] xy=reply.split("\\|")[index].split("x");verifiedWidth=Integer.parseInt(xy[0]);verifiedHeight=Integer.parseInt(xy[1]);verified=verifiedWidth>0&&verifiedHeight>0;}catch(RuntimeException ignored){}
        if(sessionLog!=null)sessionLog.event("virtual_display_verified="+verifiedWidth+"x"+verifiedHeight+" requested="+sourceWidth+"x"+sourceHeight+" match="+(verified&&verifiedWidth==sourceWidth&&verifiedHeight==sourceHeight));
    }
    private void updateHud(){if(hud!=null)hud.setVisibility(!seenFrame||failed||exiting||Ui.prefs(this).getBoolean("fpsHud",false)?View.VISIBLE:View.GONE);}
    private void updateDisplayCap(){if(renderer!=null)renderer.displayCap(Math.round(getWindowManager().getDefaultDisplay().getRefreshRate()));}
    private void updatePulse(){
        Choreographer.getInstance().removeFrameCallback(pulse);
        int mode=directOutput?0:FrameGeneration.mode(Ui.prefs(this));
        float requested=0;
        if(FrameGeneration.fixed(mode))requested=mode;
        else if(mode>0){Display screen=getWindowManager().getDefaultDisplay();requested=screen.getRefreshRate();for(Display.Mode supported:screen.getSupportedModes()){if(supported.getPhysicalWidth()==screen.getMode().getPhysicalWidth()&&supported.getPhysicalHeight()==screen.getMode().getPhysicalHeight())requested=Math.max(requested,supported.getRefreshRate());}}
        WindowManager.LayoutParams lp=getWindow().getAttributes();lp.preferredRefreshRate=requested;getWindow().setAttributes(lp);
        updateDisplayCap();
        if(resumed&&!closed&&!failed&&!exiting&&mode>0)Choreographer.getInstance().postFrameCallback(pulse);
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
        if(closed||exiting||failed||opening||opened||resizing||!resumed||!firstLayout||remote==null||inputSurface==null)return;
        if(!inputSurface.isValid()||(directOutput&&(directBufferW!=sourceWidth||directBufferH!=sourceHeight))){scheduleStart();return;}
        // Match the final laid-out orientation and density before launching the game.
        // Otherwise Android may start it on the earlier portrait/landscape buffer.
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        int[] next=AIRenderScale.size(baselineWidth,baselineHeight,scaledDensity(metrics.densityDpi,metrics.widthPixels,metrics.heightPixels),Ui.prefs(this),directOutput);
        if(renderer!=null&&(next[0]!=sourceWidth||next[1]!=sourceHeight||next[2]!=sourceDensity)){
            resizing=true;final Surface previous=inputSurface;
            gl.queueEvent(()->{
                try{
                    Surface prepared=renderer.prepareResize(next[0],next[1]);
                    renderer.completeResize();
                    main.post(()->{
                        if(closed||exiting||failed)return;
                        if(inputSurface==previous)inputSurface=prepared;
                        sourceWidth=next[0];sourceHeight=next[1];sourceDensity=next[2];
                        resizing=false;scheduleStart();
                    });
                }catch(RuntimeException e){main.post(()->{resizing=false;showError("Подготовка игрового дисплея: "+e);});}
            });
            return;
        }
        opening=true;final IGameDisplay service=remote;final Surface surface=inputSurface;final String name=component;final int w=sourceWidth,h=sourceHeight,d=sourceDensity;
        worker.execute(()->{
            String result;
            try{result=service.open(surface,name,w,h,d);}catch(Exception e){result="ERROR|"+e.getClass().getSimpleName();}
            final String output=result;
            runOnUiThread(()->{if(closed||exiting||failed)return;opening=false;main.removeCallbacks(timeout);if(output==null||!output.startsWith("OK|")){showError(output==null?"Пустой ответ":output.replace("ERROR|",""));return;}opened=true;attachedSurface=surface;readVerifiedSize(output,3);inputReady=output.endsWith("|INPUT");hud.setText("Ожидание кадра • "+sourceWidth+"×"+sourceHeight+(inputReady?"":" • ввод недоступен"));if(directOutput){seenFrame=true;lastFrame=SystemClock.elapsedRealtime();updateFpsText();updateHud();}if(sessionLog!=null)sessionLog.event("display opened "+output+" size="+sourceWidth+"x"+sourceHeight+" dpi="+sourceDensity);scheduleGeometry();});
        });
    }
    private int scaledDensity(int dpi,int width,int height){
        return Math.max(72,Math.min(480,(int)Math.round(dpi*(double)Math.min(baselineWidth,baselineHeight)/Math.max(1,Math.min(width,height)))));
    }
    private Rect outputPicture(){
        boolean fsr=!directOutput&&AIRenderScale.enabled(Ui.prefs(this));
        if(!fsr||renderer==null)return new Rect(0,0,outputWidth,outputHeight);
        return GameRenderer.pictureRect(outputWidth,outputHeight,sourceWidth,sourceHeight,renderer.sourceCrop(),false,true);
    }
    private void setOutputGeometry(boolean landscape){
        int[] size=AIUpscaleConfig.targetSize(landscape);
        outputWidth=size[0];outputHeight=size[1];
        int[] baseline=AIUpscaleConfig.sourceBaseline(taskWidth,taskHeight,landscape);
        baselineWidth=baseline[0];baselineHeight=baseline[1];
    }
    private void configureOutput(int width,int height){
        if((width>=height)==(outputWidth>=outputHeight))return;
        setOutputGeometry(width>=height);
        cancelTouch();
        if(gl!=null)gl.getHolder().setFixedSize(outputWidth,outputHeight);
    }
    // Keep the 1080-class FSR canvas centered, without stretching to the phone aspect.
    private void layoutOutput(){
        if(gl==null||root==null||root.getWidth()<=0||root.getHeight()<=0)return;
        int w=-1,h=-1;
        if(AIRenderScale.enabled(Ui.prefs(this))||!Ui.prefs(this).getBoolean("stretch",true)){
            float scale=Math.min(root.getWidth()/(float)outputWidth,root.getHeight()/(float)outputHeight);
            if(AIRenderScale.enabled(Ui.prefs(this)))scale=Math.min(1f,scale);
            w=Math.max(1,Math.round(outputWidth*scale));h=Math.max(1,Math.round(outputHeight*scale));
        }
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)gl.getLayoutParams();
        if(lp.width!=w||lp.height!=h||lp.gravity!=Gravity.CENTER){
            lp.width=w;lp.height=h;lp.gravity=Gravity.CENTER;gl.setLayoutParams(lp);
        }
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
        int[] next=AIRenderScale.size(baselineWidth,baselineHeight,scaledDensity(metrics.densityDpi,metrics.widthPixels,metrics.heightPixels),Ui.prefs(this),directOutput);
        if(directOutput&&(directBufferW!=next[0]||directBufferH!=next[1])){directView.getHolder().setFixedSize(next[0],next[1]);return;}
        final Surface surface=inputSurface;final boolean replace=surface!=attachedSurface;
        if(!replace&&next[0]==sourceWidth&&next[1]==sourceHeight&&next[2]==sourceDensity)return;
        cancelTouch();resizing=true;final IGameDisplay service=remote;
        Runnable resizeWork=()->{
            final Surface resizedSurface;
            try{resizedSurface=renderer!=null?renderer.prepareResize(next[0],next[1]):surface;}catch(RuntimeException e){main.post(()->{resizing=false;showError("Изменение GPU-поверхности: "+e);});return;}
            main.post(()->{
                if(closed||exiting||failed||worker.isShutdown())return;
                if(inputSurface!=surface&&inputSurface!=resizedSurface){resizing=false;scheduleGeometry();return;}
                if(resizedSurface==null||!resizedSurface.isValid()){resizing=false;showError("Недоступная поверхность захвата");return;}
                inputSurface=resizedSurface;
                final boolean replaceTarget=replace||resizedSurface!=attachedSurface;
                worker.execute(()->{
                    String response;
                    try{response=service.reconfigure(resizedSurface,next[0],next[1],next[2],replaceTarget);}catch(Exception e){response="ERROR|"+e.getClass().getSimpleName();}
                    final String result=response;
                    main.post(()->{
                        if(closed||exiting||failed)return;resizing=false;
                        if(result==null||!result.startsWith("OK|")){
                            if(inputSurface!=resizedSurface){scheduleGeometry();return;}
                            showError(result==null?"Пустой ответ":result.replace("ERROR|",""));return;
                        }
                        sourceWidth=next[0];sourceHeight=next[1];sourceDensity=next[2];attachedSurface=resizedSurface;readVerifiedSize(result,1);updateFpsText();
                        if(renderer!=null)gl.queueEvent(renderer::completeResize);if(sessionLog!=null)sessionLog.event("display resize "+sourceWidth+"x"+sourceHeight+" dpi="+sourceDensity);scheduleGeometry();
                    });
                });
            });
        };
        if(gl!=null)gl.queueEvent(resizeWork);else resizeWork.run();
    }
    private boolean touch(MotionEvent original){
        IGameDisplay service=remote;if(!opened||!inputReady||resizing||service==null)return true;
        int action=original.getActionMasked();View outputView=directOutput?directView:gl;
        int viewW=outputView.getWidth(),viewH=outputView.getHeight();
        if(viewW<=0||viewH<=0)return true;
        boolean fsr=!directOutput&&AIRenderScale.enabled(Ui.prefs(this)),stretch=Ui.prefs(this).getBoolean("stretch",true);
        android.graphics.RectF c=!directOutput&&(stretch||fsr)?renderer.sourceCrop():new android.graphics.RectF(0,0,1,1);
        Rect bufferRect=GameRenderer.pictureRect(directOutput?viewW:outputWidth,directOutput?viewH:outputHeight,sourceWidth,sourceHeight,c,directOutput||stretch,fsr);
        float sx=directOutput?1f:viewW/(float)outputWidth,sy=directOutput?1f:viewH/(float)outputHeight;
        android.graphics.RectF r=new android.graphics.RectF(bufferRect.left*sx,bufferRect.top*sy,bufferRect.right*sx,bufferRect.bottom*sy);
        if(action==MotionEvent.ACTION_DOWN)touchActive=r.contains(original.getX(),original.getY());
        if(!touchActive||r.width()<=0||r.height()<=0)return true;
        long now=SystemClock.uptimeMillis();if(action==MotionEvent.ACTION_MOVE&&now-lastMove<8)return true;if(action==MotionEvent.ACTION_MOVE)lastMove=now;
        MotionEvent e=MotionEvent.obtainNoHistory(original);Matrix matrix=new Matrix();matrix.setRectToRect(new android.graphics.RectF(r),new android.graphics.RectF(c.left*sourceWidth,c.top*sourceHeight,c.right*sourceWidth,c.bottom*sourceHeight),Matrix.ScaleToFit.FILL);e.transform(matrix);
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
        if(closed||exiting)return;exiting=true;if(gl!=null&&renderer!=null)gl.queueEvent(renderer::pauseGeneration);Choreographer.getInstance().removeFrameCallback(pulse);updateHud();cancelTouch();inputReady=false;main.removeCallbacks(timeout);if(hud!=null)hud.setText("Закрытие игры…");
        final IGameDisplay s=remote;
        if(s==null||worker.isShutdown()){finish();return;}
        worker.execute(()->{String error=null;try{s.close();}catch(Exception e){error="Не удалось закрыть игру: "+e.getMessage();}final String result=error;runOnUiThread(()->{if(!closed){if(result!=null){SessionErrors.record(this,result);Toast.makeText(this,result,Toast.LENGTH_LONG).show();}finish();}});});
    }
    @Override protected void onStop(){super.onStop();stopped=true;if(!isFinishing()){main.removeCallbacks(backgroundExit);main.postDelayed(backgroundExit,5000);}}
    @Override protected void onDestroy(){
        closed=true;if(sessionLog!=null){if(renderer!=null)renderer.sessionLog(null);sessionLog.close();sessionLog=null;}Choreographer.getInstance().removeFrameCallback(pulse);cancelTouch();if(active==this)active=null;main.removeCallbacksAndMessages(null);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(settings);Shizuku.removeBinderDeadListener(dead);
        IGameDisplay s=remote;
        if(!worker.isShutdown())worker.execute(()->{if(s!=null)try{s.close();}catch(Exception ignored){}main.post(()->{if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}bound=false;});});worker.shutdown();
        if(renderer!=null&&gl!=null)gl.queueEvent(renderer::release);super.onDestroy();
    }
}
