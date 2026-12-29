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
    private GLSurfaceView gl;private SurfaceView directView;private boolean directOutput;private int directBufferW,directBufferH;private GameRenderer renderer;private SessionLog sessionLog;private TextView hud,statsHud;private FrameLayout root;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private IGameDisplay remote;private Surface inputSurface;private Shizuku.UserServiceArgs args;private String component;
    private boolean bound,opening,opened,inputReady,closed,touchActive,exiting,failed,backToGame;
    private static GamePlayerActivity active;
    static boolean isActive(){return active!=null&&!active.closed;}
    static void stopActive(){if(active!=null)active.requestExit();}
    static int[] panelSize(){
        GamePlayerActivity a=active;
        if(a==null||a.closed||!a.opened||a.root==null||a.root.getWidth()<=0||a.root.getHeight()<=0)return null;
        return new int[]{a.sourceWidth,a.sourceHeight,a.presentationWidth>0?a.presentationWidth:a.outputWidth,a.presentationHeight>0?a.presentationHeight:a.outputHeight,a.resizing?1:0,a.directOutput?1:0,a.verifiedWidth,a.verifiedHeight,a.verified?1:0};
    }
    private float requestedSurfaceRate;
    private int lastReportedDisplayRate=-1,lastReportedModeId=-1;
    private long lastFrame,lastMove,lastRefreshCheck;private int fps,outputFps,generatedFps;private boolean seenFrame;
    private final Choreographer.FrameCallback pulse=new Choreographer.FrameCallback(){public void doFrame(long frameTime){if(!resumed||closed||exiting||failed||FrameGeneration.mode(Ui.prefs(GamePlayerActivity.this))==0)return;long now=System.nanoTime();if(now-lastRefreshCheck>=1_000_000_000L){lastRefreshCheck=now;updateDisplayCap();}if(renderer!=null&&renderer.needsPulse(frameTime))gl.requestRender();Choreographer.getInstance().postFrameCallback(this);}};
    private int outputWidth,outputHeight,presentationWidth,presentationHeight,displayShortEdge;private int sourceWidth,sourceHeight,sourceDensity,verifiedWidth,verifiedHeight;private boolean verified;private String cpuTemp="",gpuMetrics="";private long ramUsed=-1,ramTotal=-1;private int batteryTemp=Integer.MIN_VALUE,batteryPct=-1;private long lastThermal;private boolean thermalPending;
    private Surface attachedSurface;private boolean resizing,resumed,firstLayout,stopped;
    private final Runnable backgroundExit=()->{if(stopped&&!closed&&!exiting)requestExit();};
    private final Runnable startWhenStable=()->maybeOpen();
    private MotionEvent lastTouch;
    private final Runnable geometryChanged=()->syncGeometry();
    private final Runnable timeout=()->{if(!opened&&!closed)showError("Нет ответа Shizuku");};
    private final Runnable stats=new Runnable(){public void run(){if(closed)return;if(opened&&seenFrame&&(fps!=0||outputFps!=0||generatedFps!=0)&&SystemClock.elapsedRealtime()-lastFrame>2200){fps=outputFps=generatedFps=0;updateFpsText();}if(resumed&&opened&&!failed&&!exiting)refreshThermals();main.postDelayed(this,1000);}};
    private final Shizuku.OnBinderDeadListener dead=()->showError("Shizuku отключён");
    private final SharedPreferences.OnSharedPreferenceChangeListener settings=(p,k)->{if("fpsHud".equals(k)||StatsOptions.isMetric(k)){if("fpsHud".equals(k)&&renderer!=null)renderer.settingsChanged();updateFpsText();updateHud();if(p.getBoolean("fpsHud",false)){lastThermal=0;refreshThermals();}return;}if("diagnosticLog".equals(k)||DiagnosticLevel.KEY.equals(k)||GpuDiagnostics.TRACE_KEY.equals(k)){updateSessionLog();if(renderer!=null)renderer.settingsChanged();if(gl!=null)gl.requestRender();return;}if(UpscaleGeometry.CAPTURE_KEY.equals(k))return;if(renderer!=null)renderer.settingsChanged();if(gl!=null)gl.requestRender();if(FrameGeneration.timingKey(k)){updatePulse();if(seenFrame&&!failed&&!exiting)updateFpsText();}if("stretch".equals(k)){cancelTouch();immersive();}if(ImageQuality.qualityKey(k))updateFpsText();};
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){if(closed)return;remote=IGameDisplay.Stub.asInterface(b);scheduleStart();}
        @Override public void onServiceDisconnected(ComponentName n){if(!closed)showError("Служба игрового экрана отключена");}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);component=getIntent().getStringExtra("task");
        if(component==null||!MainActivity.authorized()){finish();return;}
        active=this;
        OverlayService.playerStarted();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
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
        displayShortEdge=Math.min(initialW,initialH);
        int capture=getIntent().getIntExtra(UpscaleGeometry.CAPTURE_KEY,Ui.prefs(this).getInt(UpscaleGeometry.CAPTURE_KEY,UpscaleGeometry.SOURCE_RESOLUTION));
        int[] output=UpscaleGeometry.outputSize(initialW,initialH,capture);
        outputWidth=output[0];outputHeight=output[1];
        int initialDpi=scaledDensity(getIntent().getIntExtra("initialDensity",physical.densityDpi),initialW,initialH);
        sourceWidth=outputWidth;sourceHeight=outputHeight;sourceDensity=initialDpi;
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
            public void frame(int source,int output,int generated){runOnUiThread(()->{if(closed||failed||exiting||hud==null)return;seenFrame=true;lastFrame=SystemClock.elapsedRealtime();fps=source;outputFps=output;generatedFps=generated;updateFpsText();updateHud();});}
            public void generationError(String msg){runOnUiThread(()->{if(closed||exiting||active!=GamePlayerActivity.this)return;SessionErrors.record(GamePlayerActivity.this,msg);Ui.prefs(GamePlayerActivity.this).edit().putInt("frameMode",0).apply();Toast.makeText(GamePlayerActivity.this,"Генерация отключена: "+msg,Toast.LENGTH_LONG).show();});}
            public void error(String msg){runOnUiThread(()->showError(msg));}
        });
        gl.setRenderer(renderer);gl.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder h){applySurfaceRate();}
            public void surfaceChanged(SurfaceHolder h,int format,int w,int height){applySurfaceRate();}
            public void surfaceDestroyed(SurfaceHolder h){}
        });renderer.windowSize(initialW,initialH);gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);updatePresentationSize();root.addView(gl,new FrameLayout.LayoutParams(-1,-1));gl.setOnTouchListener((v,e)->touch(e));
        }
        updateSessionLog();
        root.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            if(right>left&&bottom>top){
                firstLayout=true;
                if(renderer!=null&&(right-left!=oldRight-oldLeft||bottom-top!=oldBottom-oldTop))renderer.windowSize(right-left,bottom-top);
                // Only settle launch orientation here. Insets/layout changes during play cannot resize capture.
                if(!opened&&!opening){orientOutput(right-left>=bottom-top);scheduleStart();}
            }
        });
        hud=Ui.text(this,"Запуск игрового экрана…",12,Ui.TEXT);Ui.pad(hud,8);hud.setBackground(Ui.bg(this,0xc0202020,12));FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);hp.setMargins(Ui.dp(this,12),Ui.dp(this,8),0,0);root.addView(hud,hp);
        statsHud=Ui.text(this,"",12,Ui.TEXT);statsHud.setTypeface(android.graphics.Typeface.MONOSPACE,android.graphics.Typeface.BOLD);statsHud.setShadowLayer(Ui.dp(this,2),1,1,0xff000000);statsHud.setBackground(Ui.bg(this,0x66000000,0));Ui.pad(statsHud,6);statsHud.setVisibility(View.GONE);statsHud.setClickable(false);statsHud.setFocusable(false);FrameLayout.LayoutParams statPos=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);statPos.setMargins(Ui.dp(this,8),Ui.dp(this,8),0,0);root.addView(statsHud,statPos);
        statsHud.setOnApplyWindowInsetsListener((v,insets)->{DisplayCutout cutout=insets.getDisplayCutout();FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)v.getLayoutParams();int left=Ui.dp(this,8)+(cutout==null?0:cutout.getSafeInsetLeft()),top=Ui.dp(this,8)+(cutout==null?0:cutout.getSafeInsetTop());if(lp.leftMargin!=left||lp.topMargin!=top){lp.leftMargin=left;lp.topMargin=top;v.setLayoutParams(lp);}return insets;});
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){v.post(()->immersive());}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        immersive();
        Ui.prefs(this).registerOnSharedPreferenceChangeListener(settings);Shizuku.addBinderDeadListener(dead);
        args=new Shizuku.UserServiceArgs(new ComponentName(this,GameDisplayService.class)).processNameSuffix("game_display").daemon(false).debuggable(false).version(16);
        try{bound=true;Shizuku.bindUserService(args,connection);main.postDelayed(timeout,35000);main.post(stats);}catch(RuntimeException e){showError("Не удалось подключить Shizuku");}
    }
    private void updateSessionLog(){
        int level=SessionLog.level(Ui.prefs(this));
        if(sessionLog!=null&&sessionLog.level!=level){if(renderer!=null)renderer.sessionLog(null);sessionLog.close();sessionLog=null;}
        if(level!=DiagnosticLevel.OFF&&sessionLog==null){sessionLog=new SessionLog(this,level);if(renderer!=null)renderer.sessionLog(sessionLog);sessionLog.event("session start output="+(directOutput?"direct_surface":"gles")+" src="+sourceWidth+"x"+sourceHeight+" density="+sourceDensity);}
    }
    private void updateFpsText(){
        if(statsHud==null||failed||exiting||!seenFrame||!Ui.prefs(this).getBoolean("fpsHud",false))return;
        android.content.SharedPreferences p=Ui.prefs(this);
        android.text.SpannableStringBuilder text=new android.text.SpannableStringBuilder();
        final int green=0xff62de83,blue=0xff76baff,pink=0xffff9eaa,yellow=0xffe6ed79;
        if(p.getBoolean("stat_gpu_load",false))statRow(text,p,"stat_gpu_load","GPU",StatsOptions.gpuValue(gpuMetrics,"gpu_busy_pct"," %",1),green,yellow);
        if(p.getBoolean("stat_gpu_temp",false))statRow(text,p,"stat_gpu_temp","GPU °C",StatsOptions.gpuValue(gpuMetrics,"gpu_temp_c"," °C",1),green,yellow);
        if(p.getBoolean("stat_gpu_clock",false))statRow(text,p,"stat_gpu_clock","GPU MHz",StatsOptions.gpuValue(gpuMetrics,"gpu_freq_hz"," MHz",1000000),green,yellow);
        statRow(text,p,"stat_cpu","CPU",cpuTemp.isEmpty()?"—":cpuTemp+" °C",blue,yellow);
        statRow(text,p,"stat_ram","RAM",ramUsed<0?"—":ramUsed+" / "+ramTotal+" MB",blue,yellow);
        statRow(text,p,"stat_battery_temp","АКБ",batteryTemp==Integer.MIN_VALUE?"—":String.format(java.util.Locale.US,"%.1f °C",batteryTemp/10.0),blue,yellow);
        statRow(text,p,"stat_charge","Заряд",batteryPct<0?"—":batteryPct+" %",blue,yellow);
        statRow(text,p,"stat_source","Вход",fps+" FPS",pink,Ui.TEXT);
        statRow(text,p,"stat_generated","FG",generatedFps+" FPS",pink,Ui.TEXT);
        statRow(text,p,"stat_fps","Выход",outputFps+" FPS",pink,Ui.TEXT);
        statRow(text,p,"stat_ms","Кадр ≈",outputFps>0?String.format(java.util.Locale.US,"%.1f ms",1000.0/outputFps):"—",pink,Ui.TEXT);
        String size=sourceWidth+"×"+sourceHeight+(resizing||!verified?" …":verifiedWidth!=sourceWidth||verifiedHeight!=sourceHeight?" !":"");
        statRow(text,p,"stat_resolution","Захват",size,blue,Ui.TEXT);
        if(p.getBoolean("stat_quality",true))statRow(text,p,"stat_quality","Качество",ImageQuality.levelLabel(ImageQuality.effectiveQuality(p)),blue,Ui.TEXT);
        if(!text.toString().contentEquals(statsHud.getText()))statsHud.setText(text);
    }
    private static void statRow(android.text.SpannableStringBuilder text,android.content.SharedPreferences p,String key,String label,String value,int labelColor,int valueColor){
        if(!p.getBoolean(key,StatsOptions.defaultEnabled(key)))return;
        if(text.length()>0)text.append('\n');
        int start=text.length();text.append(String.format(java.util.Locale.US,"%-10s",label));
        text.setSpan(new android.text.style.ForegroundColorSpan(labelColor),start,text.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        start=text.length();text.append(value);text.setSpan(new android.text.style.ForegroundColorSpan(valueColor),start,text.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    private void refreshThermals(){
        android.content.SharedPreferences p=Ui.prefs(this);
        if(!resumed||!opened||closed||failed||exiting||(!p.getBoolean("fpsHud",false)&&sessionLog==null))return;
        boolean visible=p.getBoolean("fpsHud",false),wantCpu=visible&&p.getBoolean("stat_cpu",true),wantGpu=visible&&StatsOptions.gpuEnabled(p),wantBattery=visible&&(p.getBoolean("stat_battery_temp",true)||p.getBoolean("stat_charge",true)),wantRam=visible&&p.getBoolean("stat_ram",false);
        if(!wantCpu&&!wantGpu&&!wantBattery&&!wantRam)return;
        long now=SystemClock.elapsedRealtime();if(now-lastThermal<15000||thermalPending)return;lastThermal=now;
        Intent batt=wantBattery?registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED)):null;
        if(batt!=null){batteryTemp=batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);int l=batt.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),s=batt.getIntExtra(BatteryManager.EXTRA_SCALE,-1);batteryPct=l>=0&&s>0?Math.round(100f*l/s):-1;}
        if(wantRam){android.app.ActivityManager am=getSystemService(android.app.ActivityManager.class);if(am!=null){android.app.ActivityManager.MemoryInfo info=new android.app.ActivityManager.MemoryInfo();am.getMemoryInfo(info);ramUsed=(info.totalMem-info.availMem)/1048576;ramTotal=info.totalMem/1048576;}}
        if(!wantCpu&&!wantGpu){updateFpsText();return;}
        final IGameDisplay service=remote;if(service==null||worker.isShutdown()||resizing)return;
        thermalPending=true;worker.execute(()->{
            String[] sample=null;
            try{sample=wantCpu&&wantGpu?service.temperatures():wantCpu?new String[]{service.cpuTemperature()}:new String[]{null,service.gpuStats()};}catch(Exception ignored){}
            final String result=sample!=null&&sample.length>0&&sample[0]!=null?sample[0]:"";
            final String gpuStats=sample!=null&&sample.length>1&&sample[1]!=null?sample[1]:
                "gpu_temp_c=unavailable gpu_freq_hz=unavailable gpu_busy_pct=unavailable";
            main.post(()->{thermalPending=false;if(closed||failed||exiting)return;if(wantCpu)cpuTemp=result;if(wantGpu)gpuMetrics=gpuStats;if(sessionLog!=null)sessionLog.event("cpu_temp_c="+(cpuTemp.isEmpty()?"unavailable":cpuTemp)+" battery_pct="+batteryPct+" battery_temp_deci_c="+batteryTemp+" "+gpuStats);updateFpsText();});
        });
    }
    private void readVerifiedSize(String reply,int index){
        verified=false;verifiedWidth=verifiedHeight=0;
        try{String[] xy=reply.split("\\|")[index].split("x");verifiedWidth=Integer.parseInt(xy[0]);verifiedHeight=Integer.parseInt(xy[1]);verified=verifiedWidth>0&&verifiedHeight>0;}catch(RuntimeException ignored){}
        if(sessionLog!=null)sessionLog.event("virtual_display_verified="+verifiedWidth+"x"+verifiedHeight+" requested="+sourceWidth+"x"+sourceHeight+" match="+(verified&&verifiedWidth==sourceWidth&&verifiedHeight==sourceHeight));
    }
    private void updateHud(){boolean status=!seenFrame||failed||exiting;if(hud!=null)hud.setVisibility(status?View.VISIBLE:View.GONE);if(statsHud!=null)statsHud.setVisibility(!status&&Ui.prefs(this).getBoolean("fpsHud",false)&&StatsOptions.anyEnabled(Ui.prefs(this))?View.VISIBLE:View.GONE);}
    private void updateDisplayCap(){
        Display display=getWindowManager().getDefaultDisplay();
        int rate=Math.round(display.getRefreshRate());
        Display.Mode mode=display.getMode();
        if(renderer!=null)renderer.displayCap(rate);
        if(rate!=lastReportedDisplayRate||mode.getModeId()!=lastReportedModeId){
            lastReportedDisplayRate=rate;lastReportedModeId=mode.getModeId();
            if(sessionLog!=null)sessionLog.event("display_actual app_hz="+rate+" mode_hz="+mode.getRefreshRate()+" mode_id="+mode.getModeId()+" requested_hz="+requestedSurfaceRate);
        }
    }
    private void updatePulse(){
        Choreographer.getInstance().removeFrameCallback(pulse);
        int desired=directOutput?0:FrameGeneration.mode(Ui.prefs(this));
        float requested=0;int modeId=0;
        if(desired>0){
            Display screen=getWindowManager().getDefaultDisplay();Display.Mode current=screen.getMode();
            Display.Mode highest=current,best=null,even=null;
            for(Display.Mode supported:screen.getSupportedModes()){
                if(supported.getPhysicalWidth()!=current.getPhysicalWidth()||supported.getPhysicalHeight()!=current.getPhysicalHeight())continue;
                float rate=supported.getRefreshRate();
                if(rate>highest.getRefreshRate())highest=supported;
                if(rate>=desired-.5f&&(best==null||rate<best.getRefreshRate()))best=supported;
                if(FrameTiming.evenRefresh(rate,desired)&&(even==null||rate<even.getRefreshRate()))even=supported;
            }
            Display.Mode chosen=even!=null?even:best==null?highest:best;
            requested=chosen.getRefreshRate();modeId=chosen.getModeId();
        }
        WindowManager.LayoutParams lp=getWindow().getAttributes();
        lp.preferredRefreshRate=requested;lp.preferredDisplayModeId=modeId;getWindow().setAttributes(lp);
        // Match the physical mode request; prefer 60 Hz, then integer multiples.
        requestedSurfaceRate=desired>0?requested:0;
        if(sessionLog!=null)sessionLog.event("display_request target="+desired+" requested_hz="+requestedSurfaceRate+" mode_id="+modeId);
        applySurfaceRate();
        updateDisplayCap();
        if(resumed&&!closed&&!failed&&!exiting&&desired>0)Choreographer.getInstance().postFrameCallback(pulse);
    }
    private void applySurfaceRate(){
        if(Build.VERSION.SDK_INT<30||gl==null)return;
        Surface s=gl.getHolder().getSurface();
        if(s==null||!s.isValid())return;
        try{
            if(Build.VERSION.SDK_INT>=31)s.setFrameRate(requestedSurfaceRate,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                requestedSurfaceRate>0?Surface.CHANGE_FRAME_RATE_ALWAYS:Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
            else s.setFrameRate(requestedSurfaceRate,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }catch(RuntimeException e){if(sessionLog!=null)sessionLog.event("surface_frame_rate_rejected="+e);}
        if(Build.VERSION.SDK_INT>=35){
            try{
                float vote=requestedSurfaceRate>0?requestedSurfaceRate:View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE;
                gl.setRequestedFrameRate(vote);
                if(root!=null)root.setRequestedFrameRate(vote);
            }catch(RuntimeException|LinkageError e){if(sessionLog!=null)sessionLog.event("view_frame_rate_rejected="+e);}
        }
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
        // Use the launch geometry; orientation may swap axes but never recompute the aspect or DPI.
        int[] next={outputWidth,outputHeight,sourceDensity};
        if(renderer!=null&&(next[0]!=sourceWidth||next[1]!=sourceHeight)){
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
        return Math.max(72,Math.min(480,(int)Math.round(dpi*(double)Math.min(outputWidth,outputHeight)/Math.max(1,Math.min(width,height)))));
    }
    // Presentation size is independent of virtual-display/LSFG geometry.
    private void updatePresentationSize(){
        if(gl==null||outputWidth<=0||outputHeight<=0)return;
        int[] size={outputWidth,outputHeight};
        if(size[0]==presentationWidth&&size[1]==presentationHeight)return;
        presentationWidth=size[0];presentationHeight=size[1];
        cancelTouch();gl.getHolder().setFixedSize(presentationWidth,presentationHeight);
    }
    private boolean orientOutput(boolean landscape){
        if(outputWidth==outputHeight||(outputWidth>outputHeight)==landscape)return false;
        int[] size=UpscaleGeometry.orient(outputWidth,outputHeight,landscape);
        outputWidth=size[0];outputHeight=size[1];
        cancelTouch();
        updatePresentationSize();
        return true;
    }
    private void scheduleGeometry(){if(closed||exiting||failed)return;main.removeCallbacks(geometryChanged);main.postDelayed(geometryChanged,140);}
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);immersive();
        // A genuine OS orientation change is the only in-session geometry change.
        if((opened||opening)&&config.orientation!=Configuration.ORIENTATION_UNDEFINED
                &&orientOutput(config.orientation==Configuration.ORIENTATION_LANDSCAPE))scheduleGeometry();
        else if(!opened)scheduleStart();
    }
    private void cancelTouch(){
        if(lastTouch!=null){if(touchActive&&remote!=null){try{lastTouch.setAction(MotionEvent.ACTION_CANCEL);remote.touch(lastTouch);}catch(Exception ignored){}}lastTouch.recycle();lastTouch=null;}touchActive=false;
    }
    private void syncGeometry(){
        if(closed||exiting||failed||!resumed||!opened||resizing||remote==null||inputSurface==null)return;
        if(!inputSurface.isValid()){scheduleGeometry();return;}
        // Surface replacement/rotation reuses the already chosen session resolution and DPI.
        int[] next={outputWidth,outputHeight,sourceDensity};
        if(directOutput&&(directBufferW!=next[0]||directBufferH!=next[1])){directView.getHolder().setFixedSize(next[0],next[1]);return;}
        final Surface surface=inputSurface;final boolean replace=surface!=attachedSurface;
        boolean resizeCapture=renderer!=null&&(replace||next[0]!=sourceWidth||next[1]!=sourceHeight);
        if(!replace&&next[0]==sourceWidth&&next[1]==sourceHeight&&next[2]==sourceDensity)return;
        cancelTouch();resizing=true;final IGameDisplay service=remote;
        Runnable resizeWork=()->{
            final Surface resizedSurface;
            try{resizedSurface=resizeCapture?renderer.prepareResize(next[0],next[1]):surface;}catch(RuntimeException e){main.post(()->{resizing=false;showError("Изменение GPU-поверхности: "+e);});return;}
            main.post(()->{
                if(closed||exiting||failed||worker.isShutdown())return;
                if(inputSurface!=surface&&inputSurface!=resizedSurface){resizing=false;scheduleGeometry();return;}
                if(resizedSurface==null||!resizedSurface.isValid()){resizing=false;showError("Недоступная поверхность захвата");return;}
                inputSurface=resizedSurface;
                final boolean replaceTarget=replace||resizedSurface!=attachedSurface;
                worker.execute(()->{
                    String response;
                    try{response=service.reconfigure(replaceTarget?resizedSurface:null,next[0],next[1],next[2],replaceTarget);}catch(Exception e){response="ERROR|"+e.getClass().getSimpleName();}
                    final String result=response;
                    main.post(()->{
                        if(closed||exiting||failed)return;resizing=false;
                        if(result==null||!result.startsWith("OK|")){
                            if(inputSurface!=resizedSurface){scheduleGeometry();return;}
                            showError(result==null?"Пустой ответ":result.replace("ERROR|",""));return;
                        }
                        sourceWidth=next[0];sourceHeight=next[1];sourceDensity=next[2];attachedSurface=resizedSurface;readVerifiedSize(result,1);updateFpsText();
                        if(resizeCapture)gl.queueEvent(renderer::completeResize);if(sessionLog!=null)sessionLog.event("display resize "+sourceWidth+"x"+sourceHeight+" dpi="+sourceDensity);scheduleGeometry();
                    });
                });
            });
        };
        if(resizeCapture)gl.queueEvent(resizeWork);else resizeWork.run();
    }
    private boolean touch(MotionEvent original){
        IGameDisplay service=remote;if(!opened||!inputReady||resizing||service==null)return true;
        int action=original.getActionMasked();View outputView=directOutput?directView:gl;
        int viewW=outputView.getWidth(),viewH=outputView.getHeight();
        if(viewW<=0||viewH<=0)return true;
        Rect bufferRect=GameRenderer.fitPresentation(directOutput?viewW:presentationWidth,directOutput?viewH:presentationHeight,viewW,viewH,sourceWidth,sourceHeight,directOutput||Ui.prefs(this).getBoolean("stretch",true));
        float sx=directOutput?1f:viewW/(float)presentationWidth,sy=directOutput?1f:viewH/(float)presentationHeight;
        android.graphics.RectF r=new android.graphics.RectF(bufferRect.left*sx,bufferRect.top*sy,bufferRect.right*sx,bufferRect.bottom*sy);
        if(action==MotionEvent.ACTION_DOWN)touchActive=r.contains(original.getX(),original.getY());
        if(!touchActive||r.width()<=0||r.height()<=0)return true;
        long now=SystemClock.uptimeMillis();if(action==MotionEvent.ACTION_MOVE&&now-lastMove<8)return true;if(action==MotionEvent.ACTION_MOVE)lastMove=now;
        MotionEvent e=MotionEvent.obtainNoHistory(original);Matrix matrix=new Matrix();android.graphics.RectF c=!directOutput&&Ui.prefs(this).getBoolean("stretch",true)?GameRenderer.sourceCrop(sourceWidth,sourceHeight):new android.graphics.RectF(0,0,1,1);matrix.setRectToRect(new android.graphics.RectF(r),new android.graphics.RectF(c.left*sourceWidth,c.top*sourceHeight,c.right*sourceWidth,c.bottom*sourceHeight),Matrix.ScaleToFit.FILL);e.transform(matrix);
        try{service.touch(e);if(lastTouch!=null)lastTouch.recycle();lastTouch=MotionEvent.obtainNoHistory(e);}catch(Exception ignored){}finally{e.recycle();}
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){touchActive=false;if(lastTouch!=null){lastTouch.recycle();lastTouch=null;}}return true;
    }
    private boolean canForwardBack(){return opened&&inputReady&&!closed&&!failed&&!exiting&&remote!=null;}
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(e.getKeyCode()==KeyEvent.KEYCODE_BACK){
            // Preserve a physical Back press (including its source, down/up and cancellation).
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0)
                backToGame=PlayerPolicy.backTarget(OverlayService.playerPanelOpen(),canForwardBack(),opened)==PlayerPolicy.GAME;
            if(backToGame){
                if(e.getAction()==KeyEvent.ACTION_UP)backToGame=false;
                if(canForwardBack())try{remote.key(e);}catch(Exception ignored){}
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        if(opened&&inputReady&&!resizing&&remote!=null&&((e.getSource()&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD||(e.getSource()&InputDevice.SOURCE_DPAD)==InputDevice.SOURCE_DPAD)){try{remote.key(e);return true;}catch(Exception ignored){}}
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e){if(opened&&inputReady&&remote!=null&&(e.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK){try{remote.touch(e);return true;}catch(Exception ignored){}}return super.dispatchGenericMotionEvent(e);}
    private void showError(String message){if(closed||exiting||hud==null)return;SessionErrors.record(this,message);failed=true;hud.setText("Игровой режим: "+message);updateHud();Choreographer.getInstance().removeFrameCallback(pulse);inputReady=false;opened=false;opening=false;main.removeCallbacks(timeout);IGameDisplay s=remote;if(s!=null&&!worker.isShutdown())worker.execute(()->{try{s.close();}catch(Exception ignored){}});}
    @Override protected void onResume(){super.onResume();resumed=true;stopped=false;main.removeCallbacks(backgroundExit);if(gl!=null){gl.onResume();gl.queueEvent(renderer::resumeGeneration);}immersive();updatePulse();scheduleStart();scheduleGeometry();}
    @Override protected void onPause(){resumed=false;requestedSurfaceRate=0;applySurfaceRate();Choreographer.getInstance().removeFrameCallback(pulse);cancelTouch();main.removeCallbacks(startWhenStable);if(gl!=null){gl.queueEvent(renderer::pauseGeneration);gl.onPause();}super.onPause();}
    @Override public void onBackPressed(){
        if(closed||exiting||OverlayService.playerBack())return;
        int target=PlayerPolicy.backTarget(false,canForwardBack(),opened);
        if(target==PlayerPolicy.GAME){
            // Gesture Back has no KeyEvent. Inject a matched keyboard press to the game display.
            IGameDisplay service=remote;
            long down=SystemClock.uptimeMillis();
            try{
                service.key(new KeyEvent(down,down,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK,0,0,KeyCharacterMap.VIRTUAL_KEYBOARD,0,0,InputDevice.SOURCE_KEYBOARD));
                service.key(new KeyEvent(down,SystemClock.uptimeMillis(),KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK,0,0,KeyCharacterMap.VIRTUAL_KEYBOARD,0,0,InputDevice.SOURCE_KEYBOARD));
            }catch(Exception ignored){}
        }else if(target==PlayerPolicy.EXIT)requestExit();
    }
    private void requestExit(){
        if(closed||exiting)return;exiting=true;if(gl!=null&&renderer!=null)gl.queueEvent(renderer::pauseGeneration);Choreographer.getInstance().removeFrameCallback(pulse);updateHud();cancelTouch();inputReady=false;main.removeCallbacks(timeout);if(hud!=null)hud.setText("Закрытие игры…");
        final IGameDisplay s=remote;
        if(s==null||worker.isShutdown()){finish();return;}
        worker.execute(()->{String error=null;try{s.close();}catch(Exception e){error="Не удалось закрыть игру: "+e.getMessage();}final String result=error;runOnUiThread(()->{if(!closed){if(result==null&&remote==s)remote=null;if(result!=null){SessionErrors.record(this,result);Toast.makeText(this,result,Toast.LENGTH_LONG).show();}finish();}});});
    }
    @Override protected void onStop(){super.onStop();stopped=true;if(!isFinishing()){main.removeCallbacks(backgroundExit);main.postDelayed(backgroundExit,5000);}}
    @Override protected void onDestroy(){
        closed=true;if(sessionLog!=null){if(renderer!=null)renderer.sessionLog(null);sessionLog.close();sessionLog=null;}Choreographer.getInstance().removeFrameCallback(pulse);cancelTouch();if(active==this){active=null;OverlayService.playerFinished();}main.removeCallbacksAndMessages(null);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(settings);Shizuku.removeBinderDeadListener(dead);
        IGameDisplay s=remote;
        if(!worker.isShutdown())worker.execute(()->{if(s!=null)try{s.close();}catch(Exception ignored){}main.post(()->{if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}bound=false;});});worker.shutdown();
        if(renderer!=null&&gl!=null)gl.queueEvent(renderer::release);super.onDestroy();
    }
}
