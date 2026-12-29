package com.josywtf.aiscaler;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int SHIZUKU=100, OVERLAY=101, NOTIFY=102, LOSSLESS=103;
    private void chooseDiagnostic(){
        SharedPreferences p=Ui.prefs(this);
        new AlertDialog.Builder(this).setTitle("Уровень диагностики")
            .setSingleChoiceItems(DiagnosticLevel.LABELS,SessionLog.level(p),(dialog,which)->{
                p.edit().putInt(DiagnosticLevel.KEY,which).putBoolean("diagnosticLog",which!=DiagnosticLevel.OFF).apply();
                dialog.dismiss();
            }).setNegativeButton("Отмена",null).show();
    }
    private TextView status, start, left, right;
    private LinearLayout homePage,settingsPage;private LinearLayout shell,headerOverlay,bottomOverlay;
    private TextView homeTab,settingsTab;private LiquidSegments navigation,sideSegments;private int selectedTab=-1;
    private AppUpdater updater;
    private boolean pendingStart, waitingOverlay, waitingShizuku, resumed;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){if(resumed){refresh();main.postDelayed(this,450);}}};
    private final Shizuku.OnBinderReceivedListener received=()->refresh();
    private final Shizuku.OnBinderDeadListener dead=()->{pendingStart=false;waitingShizuku=false;refresh();};
    private final Shizuku.OnRequestPermissionResultListener permission=(code,grant)->{if(code==SHIZUKU){waitingShizuku=false;if(grant==PackageManager.PERMISSION_GRANTED&&pendingStart){if(resumed)advance();}else{pendingStart=false;refresh();}}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        Window window=getWindow();
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        window.setStatusBarColor(android.graphics.Color.TRANSPARENT);window.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        window.setStatusBarContrastEnforced(false);window.setNavigationBarContrastEnforced(false);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Ui.BG);root.setClipChildren(false);setContentView(root);
        shell=Ui.col(this);shell.setPadding(Ui.dp(this,18),0,Ui.dp(this,18),0);root.addView(shell,new FrameLayout.LayoutParams(-1,-1));
        headerOverlay=Ui.col(this);
        headerOverlay.setBackgroundColor(Ui.BG);headerOverlay.setPadding(Ui.dp(this,18),Ui.dp(this,14),Ui.dp(this,18),Ui.dp(this,24));
        LinearLayout header=Ui.row(this);TextView mark=Ui.heading(this,"A",22);mark.setGravity(Gravity.CENTER);mark.setTextColor(Ui.ACTIVE_TEXT);mark.setBackground(Ui.glass(this,true,22));header.addView(mark,new LinearLayout.LayoutParams(Ui.dp(this,44),Ui.dp(this,44)));Ui.horizontalSpace(header,12);
        LinearLayout names=Ui.col(this);names.addView(Ui.heading(this,"AIScaler",26));names.addView(Ui.text(this,"Игровая графика",12,Ui.MUTED));header.addView(names,new LinearLayout.LayoutParams(0,-2,1));header.addView(Ui.text(this,"v"+BuildConfig.VERSION_NAME,12,Ui.MUTED));headerOverlay.addView(header);
        FrameLayout pages=new FrameLayout(this);shell.addView(pages,new LinearLayout.LayoutParams(-1,0,1));
        homePage=page(pages);settingsPage=page(pages);((ScrollView)homePage.getParent()).setFillViewport(true);homePage.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hero=Ui.card(homePage,22);
        LinearLayout heroHeader=Ui.row(this);
        TextView glyph=Ui.heading(this,"⏻",32);glyph.setGravity(Gravity.CENTER);glyph.setTextColor(Ui.ACCENT);
        glyph.setBackground(Ui.bg(this,Ui.INNER,0));
        heroHeader.addView(glyph,new LinearLayout.LayoutParams(Ui.dp(this,68),Ui.dp(this,68)));Ui.horizontalSpace(heroHeader,14);
        LinearLayout heroLabels=Ui.col(this);heroLabels.addView(Ui.heading(this,"Игровая панель",22));Ui.space(heroLabels,7);
        status=Ui.text(this,"",13,Ui.MUTED);heroLabels.addView(status);
        heroHeader.addView(heroLabels,new LinearLayout.LayoutParams(0,-2,1));hero.addView(heroHeader);Ui.space(hero,22);
        start=Ui.button(this,"Запустить AIScaler",true,this::toggle);hero.addView(start);Ui.space(hero,12);
        TextView hint=Ui.text(this,"Откройте игру и включите обработку свайпом от боковой ручки.",13,Ui.MUTED);hint.setGravity(Gravity.CENTER);hero.addView(hint);
        Ui.section(settingsPage,"Режим захвата");LinearLayout captureMode=Ui.card(settingsPage,16);
        Ui.switchSetting(captureMode,"Новый режим",DirectLayerCapture.ENABLED);
        captureMode.addView(Ui.text(this,"Выкл. — Legacy · Вкл. — тест захвата слоя",12,Ui.MUTED));
        Ui.space(captureMode,6);
        TextView captureReport=Ui.text(this,"",12,Ui.MUTED);captureReport.setTextIsSelectable(true);captureMode.addView(captureReport);
        Runnable showCaptureReport=()->{String value=Ui.prefs(this).getString(DirectLayerCapture.REPORT,"");captureReport.setText(value.isEmpty()?"Откройте игру и нажмите «Перехватить».":value);};
        Ui.observe(captureReport,Ui.prefs(this),showCaptureReport,DirectLayerCapture.REPORT);Ui.space(settingsPage,20);
        Ui.section(settingsPage,"Боковая панель");LinearLayout position=Ui.card(settingsPage,16);
        position.addView(Ui.heading(this,"Сторона экрана",15));Ui.space(position,10);
        LiquidSegments sides=new LiquidSegments(this);sideSegments=sides;
        left=Ui.button(this,"Слева",false,()->setSide("left"));right=Ui.button(this,"Справа",false,()->setSide("right"));left.setMinHeight(Ui.dp(this,40));right.setMinHeight(Ui.dp(this,40));
        sides.addView(left,new LinearLayout.LayoutParams(0,-2,1));Ui.horizontalSpace(sides,4);sides.addView(right,new LinearLayout.LayoutParams(0,-2,1));position.addView(sides);updateSide();Ui.space(position,16);Ui.slider(position,"Высота ручки","position",50,100,"%");Ui.space(settingsPage,20);
        Ui.section(settingsPage,"Генерация кадров (LSFG)");LinearLayout lsfg=Ui.card(settingsPage,16);
        TextView dllStatus=Ui.text(this,"",14,Ui.TEXT);lsfg.addView(dllStatus);Ui.space(lsfg,8);
        ProgressBar dllProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);dllProgress.setMax(100);lsfg.addView(dllProgress,new LinearLayout.LayoutParams(-1,Ui.dp(this,8)));
        TextView dllPick=Ui.button(this,"Выбрать Lossless.dll",false,()->{Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT);pick.addCategory(Intent.CATEGORY_OPENABLE);pick.setType("*/*");try{startActivityForResult(pick,LOSSLESS);}catch(ActivityNotFoundException ex){Toast.makeText(this,"Нет файлового менеджера",Toast.LENGTH_LONG).show();}});
        Ui.space(lsfg,8);lsfg.addView(dllPick);
        Runnable dllRefresh=()->{SharedPreferences p=Ui.prefs(this);boolean busy=LosslessFile.busy();boolean ready=LosslessFile.ready(p);dllStatus.setText(LosslessFile.label(p));dllProgress.setVisibility(busy?View.VISIBLE:View.GONE);dllProgress.setProgress(LosslessFile.progress());dllPick.setEnabled(!busy);dllPick.setAlpha(busy?.5f:1f);dllPick.setText(ready?"Заменить Lossless.dll":"Выбрать Lossless.dll");};
        Ui.observe(dllStatus,Ui.prefs(this),dllRefresh,LosslessFile.STATUS_KEY);Ui.live(dllStatus,dllRefresh);
        Ui.space(lsfg,8);lsfg.addView(Ui.text(this,"Eden · GPLv3+\nlsfg-vk · MIT\nDLL не исполняется",12,Ui.MUTED));Ui.space(settingsPage,20);
        Ui.section(settingsPage,"Логирование");LinearLayout logs=Ui.card(settingsPage,16);TextView diagnostic=Ui.button(this,"",false,this::chooseDiagnostic);logs.addView(diagnostic);
        SharedPreferences diagnosticPrefs=Ui.prefs(this);
        Runnable diagnosticLabel=()->diagnostic.setText("Диагностика: "+DiagnosticLevel.LABELS[SessionLog.level(diagnosticPrefs)]);
        Ui.observe(diagnostic,diagnosticPrefs,diagnosticLabel,"diagnosticLog",DiagnosticLevel.KEY,GpuDiagnostics.TRACE_KEY);
        logs.addView(Ui.text(this,"Глубокая снижает FPS",12,Ui.MUTED));
        logs.addView(Ui.text(this,"Глубокая: кадры игры\nЗагрузки/AIScaler · TXT",12,Ui.MUTED));Ui.space(settingsPage,20);
        Ui.section(settingsPage,"Приложение");LinearLayout updates=Ui.card(settingsPage,16);
        LinearLayout updateHeader=Ui.row(this);LinearLayout version=Ui.col(this);version.addView(Ui.heading(this,"Обновления",17));Ui.space(version,4);version.addView(Ui.text(this,"Версия "+BuildConfig.VERSION_NAME+" • сборка "+BuildConfig.VERSION_CODE,12,Ui.MUTED));updateHeader.addView(version,new LinearLayout.LayoutParams(0,-2,1));updates.addView(updateHeader);Ui.space(updates,14);updater=new AppUpdater(this,updates);
        String lastError=SessionErrors.last(this);if(!lastError.isEmpty()){Ui.space(settingsPage,20);Ui.section(settingsPage,"Диагностика");LinearLayout report=Ui.card(settingsPage,16);TextView details=Ui.text(this,lastError,12,Ui.MUTED);details.setTextIsSelectable(true);report.addView(details);Ui.space(report,10);report.addView(Ui.button(this,"Скопировать ошибку",false,()->{android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);if(clipboard!=null){clipboard.setPrimaryClip(ClipData.newPlainText("AIScaler",lastError));Toast.makeText(this,"Скопировано",Toast.LENGTH_SHORT).show();}}));Ui.space(report,8);report.addView(Ui.button(this,"Очистить",false,()->{SessionErrors.clear(this);report.setVisibility(View.GONE);}));}
        bottomOverlay=Ui.col(this);
        bottomOverlay.setBackgroundColor(Ui.BG);bottomOverlay.setPadding(Ui.dp(this,18),Ui.dp(this,24),Ui.dp(this,18),Ui.dp(this,12));
        LiquidSegments tabs=new LiquidSegments(this);navigation=tabs;
        homeTab=Ui.button(this,"Главная",false,()->selectTab(0));settingsTab=Ui.button(this,"Настройки",false,()->selectTab(1));homeTab.setMinHeight(Ui.dp(this,44));settingsTab.setMinHeight(Ui.dp(this,44));tabs.addView(homeTab,new LinearLayout.LayoutParams(0,-2,1));Ui.horizontalSpace(tabs,5);tabs.addView(settingsTab,new LinearLayout.LayoutParams(0,-2,1));bottomOverlay.addView(tabs,new LinearLayout.LayoutParams(-1,-2));
        root.addView(bottomOverlay,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        root.addView(headerOverlay,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        headerOverlay.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->{if(bt-t!=ob-ot)updateScrollInsets();});
        bottomOverlay.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->{if(bt-t!=ob-ot)updateScrollInsets();});
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int top,bottom,leftInset,rightInset;
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());top=a.top;bottom=a.bottom;leftInset=a.left;rightInset=a.right;}
            else{top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();leftInset=insets.getSystemWindowInsetLeft();rightInset=insets.getSystemWindowInsetRight();}
            headerOverlay.setPadding(leftInset+Ui.dp(this,18),top+Ui.dp(this,14),rightInset+Ui.dp(this,18),Ui.dp(this,24));
            shell.setPadding(leftInset+Ui.dp(this,18),0,rightInset+Ui.dp(this,18),0);
            bottomOverlay.setPadding(leftInset+Ui.dp(this,18),Ui.dp(this,24),rightInset+Ui.dp(this,18),bottom+Ui.dp(this,12));
            return WindowInsets.CONSUMED;
        });root.requestApplyInsets();
        if(b!=null){pendingStart=b.getBoolean("pendingStart");waitingOverlay=b.getBoolean("waitingOverlay");waitingShizuku=b.getBoolean("waitingShizuku");updater.restore(b);}
        selectTab(b==null?0:b.getInt("tab",0));
        Shizuku.addBinderReceivedListenerSticky(received);Shizuku.addBinderDeadListener(dead);Shizuku.addRequestPermissionResultListener(permission);refresh();
    }
    private LinearLayout page(FrameLayout parent){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);scroll.setClipToPadding(false);scroll.setVerticalScrollBarEnabled(false);LinearLayout content=Ui.col(this);content.setPadding(Ui.dp(this,2),Ui.dp(this,2),Ui.dp(this,2),Ui.dp(this,10));scroll.addView(content);parent.addView(scroll,new FrameLayout.LayoutParams(-1,-1));return content;}
    private void updateScrollInsets(){
        if(homePage==null||settingsPage==null||headerOverlay==null||bottomOverlay==null)return;
        int top=Math.max(0,headerOverlay.getHeight()-Ui.dp(this,4));
        int bottom=Math.max(0,bottomOverlay.getHeight()-Ui.dp(this,4));
        for(LinearLayout page:new LinearLayout[]{homePage,settingsPage}){View scroll=(View)page.getParent();if(scroll.getPaddingTop()!=top||scroll.getPaddingBottom()!=bottom)scroll.setPadding(0,top,0,bottom);}
    }
    private void selectTab(int tab){
        int next=tab==1?1:0,old=selectedTab;if(old==next)return;selectedTab=next;
        View incoming=(View)(next==0?homePage:settingsPage).getParent();
        View outgoing=(View)(next==0?settingsPage:homePage).getParent();
        outgoing.animate().cancel();outgoing.setVisibility(View.GONE);outgoing.setAlpha(1f);outgoing.setTranslationX(0f);
        incoming.animate().cancel();incoming.setVisibility(View.VISIBLE);
        boolean animate=android.animation.ValueAnimator.areAnimatorsEnabled();
        incoming.setAlpha(animate?0f:1f);incoming.setTranslationX(animate&&old>=0?Ui.dp(this,next>old?18:-18):0f);
        incoming.animate().alpha(1f).translationX(0f).setDuration(240).setInterpolator(Ui.EASE).start();
        Ui.segmentLabel(homeTab,next==0);Ui.segmentLabel(settingsTab,next==1);navigation.select(next==0?homeTab:settingsTab,old>=0);
    }
    @Override public void onBackPressed(){if(selectedTab==1)selectTab(0);else super.onBackPressed();}
    private void setSide(String side){Ui.prefs(this).edit().putString("side",side).apply();updateSide();}
    private void updateSide(){boolean isLeft="left".equals(Ui.prefs(this).getString("side","right"));Ui.segmentLabel(left,isLeft);Ui.segmentLabel(right,!isLeft);sideSegments.select(isLeft?left:right,true);}
    static boolean authorized(){try{return Shizuku.pingBinder()&&!Shizuku.isPreV11()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED&&Shizuku.getUid()==2000;}catch(RuntimeException e){return false;}}
    private void refresh(){
        if(status==null)return;
        String s;
        try{if(!Shizuku.pingBinder())s="Shizuku не запущен";else if(Shizuku.isPreV11())s="Обновите Shizuku";else if(Shizuku.getUid()!=2000)s="Нужен режим ADB";else if(!authorized())s="Требуется разрешение Shizuku";else s="Shizuku подключён • ADB";}catch(RuntimeException e){s="Shizuku недоступен";}
        if(OverlayService.running)s+="\nПанель активна"+(GamePlayerActivity.isActive()?" • обработка включена":"");
        else if(OverlayService.connecting)s+="\nПодключение…";
        else if(OverlayService.error!=null)s+="\n"+OverlayService.error;
        status.setText(s);
        String label=OverlayService.running||OverlayService.connecting?"Остановить AIScaler":pendingStart?"Подключение…":"Запустить AIScaler";
        if(!label.contentEquals(start.getText()))start.setText(label);
    }
    private void toggle(){
        if(OverlayService.running||OverlayService.connecting){pendingStart=false;stopService(new Intent(this,OverlayService.class));refresh();return;}
        if(waitingOverlay||waitingShizuku)return;
        pendingStart=true;OverlayService.error=null;advance();
    }
    private void advance(){
        if(!pendingStart||!resumed||waitingOverlay||waitingShizuku)return;
        try{
            if(!Shizuku.pingBinder()||Shizuku.isPreV11()){pendingStart=false;Toast.makeText(this,"Запустите актуальный Shizuku через беспроводную отладку",Toast.LENGTH_LONG).show();refresh();return;}
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){waitingShizuku=true;Shizuku.requestPermission(SHIZUKU);return;}
            if(Shizuku.getUid()!=2000){pendingStart=false;refresh();return;}
            if(!Settings.canDrawOverlays(this)){waitingOverlay=true;startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())),OVERLAY);return;}
            pendingStart=false;startForegroundService(new Intent(this,OverlayService.class));
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
        }catch(RuntimeException e){pendingStart=false;waitingOverlay=false;waitingShizuku=false;Toast.makeText(this,"Не удалось запустить AIScaler",Toast.LENGTH_LONG).show();}
        refresh();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==LOSSLESS){if(result==RESULT_OK&&data!=null&&data.getData()!=null)LosslessFile.install(this,data.getData());return;}if(request==OVERLAY){waitingOverlay=false;if(!Settings.canDrawOverlays(this))pendingStart=false;if(resumed)advance();refresh();}else if(updater!=null)updater.onResult(request,result);}
    private void consumeTileIntent(){Intent i=getIntent();if(i!=null&&i.getBooleanExtra("startPanelFromTile",false)){i.removeExtra("startPanelFromTile");if(!OverlayService.running&&!OverlayService.connecting){pendingStart=true;OverlayService.error=null;}}}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);consumeTileIntent();if(resumed)advance();}
    @Override protected void onResume(){super.onResume();resumed=true;consumeTileIntent();refresh();main.removeCallbacks(tick);main.post(tick);if(pendingStart&&!waitingShizuku&&!waitingOverlay)advance();if(updater!=null)updater.resume();}
    @Override protected void onPause(){resumed=false;main.removeCallbacks(tick);super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("tab",selectedTab);b.putBoolean("pendingStart",pendingStart);b.putBoolean("waitingOverlay",waitingOverlay);b.putBoolean("waitingShizuku",waitingShizuku);if(updater!=null)updater.save(b);}
    @Override protected void onDestroy(){Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(dead);Shizuku.removeRequestPermissionResultListener(permission);if(updater!=null)updater.close();super.onDestroy();}
}
