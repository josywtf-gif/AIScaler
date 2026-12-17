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
    private static final int SHIZUKU=100, OVERLAY=101, NOTIFY=102;
    private TextView status, start, left, right;
    private PreviewView preview;
    private AppUpdater updater;
    private boolean pendingStart, waitingOverlay, waitingShizuku, resumed;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){if(resumed){refresh();main.postDelayed(this,450);}}};
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(preview!=null && ("sharp".equals(k)||"sat".equals(k)||"contrast".equals(k)))preview.refresh();};
    private final Shizuku.OnBinderReceivedListener received=()->refresh();
    private final Shizuku.OnBinderDeadListener dead=()->{pendingStart=false;waitingShizuku=false;refresh();};
    private final Shizuku.OnRequestPermissionResultListener permission=(code,grant)->{if(code==SHIZUKU){waitingShizuku=false;if(grant==PackageManager.PERMISSION_GRANTED&&pendingStart){if(resumed)advance();}else{pendingStart=false;refresh();}}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);scroll.setBackgroundColor(Ui.BG);
        LinearLayout l=Ui.col(this);Ui.pad(l,20);scroll.addView(l);setContentView(scroll);
        LinearLayout header=Ui.row(this);TextView mark=Ui.heading(this,"A",23);mark.setGravity(Gravity.CENTER);mark.setBackground(Ui.bg(this,Ui.PRIMARY,18));header.addView(mark,new LinearLayout.LayoutParams(Ui.dp(this,48),Ui.dp(this,48)));Ui.horizontalSpace(header,12);
        LinearLayout names=Ui.col(this);names.addView(Ui.heading(this,"AIScaler",27));names.addView(Ui.text(this,"Графика • Shizuku",12,Ui.MUTED));header.addView(names,new LinearLayout.LayoutParams(0,-2,1));header.addView(Ui.text(this,BuildConfig.VERSION_NAME,12,Ui.ACCENT));l.addView(header);Ui.space(l,24);
        LinearLayout hero=Ui.card(l,20);hero.setBackground(Ui.gradient(this,30));hero.addView(Ui.text(this,"УПРАВЛЕНИЕ",11,Ui.ACCENT));Ui.space(hero,9);hero.addView(Ui.heading(this,"Игровая панель",25));Ui.space(hero,8);
        status=Ui.text(this,"",14,Ui.MUTED);hero.addView(status);Ui.space(hero,18);
        start=Ui.button(this,"Запустить AIScaler",true,this::toggle);hero.addView(start);Ui.space(hero,9);hero.addView(Ui.button(this,"Выбрать и запустить игру",false,this::chooseGame));Ui.space(l,22);
        Ui.section(l,"Боковая панель");LinearLayout position=Ui.card(l,16);
        position.addView(Ui.heading(this,"Расположение",17));Ui.space(position,5);position.addView(Ui.text(this,"Свайп от ручки к центру",13,Ui.MUTED));Ui.space(position,12);
        LinearLayout sides=Ui.row(this);left=Ui.button(this,"Слева",false,()->setSide("left"));right=Ui.button(this,"Справа",false,()->setSide("right"));sides.addView(left,new LinearLayout.LayoutParams(0,-2,1));Ui.horizontalSpace(sides,8);sides.addView(right,new LinearLayout.LayoutParams(0,-2,1));position.addView(sides);updateSide();Ui.space(position,16);Ui.slider(position,"Высота","position",50,100,"%");Ui.space(l,22);
        Ui.section(l,"Изображение");LinearLayout image=Ui.card(l,16);image.addView(Ui.heading(this,"Настройки обработки",17));Ui.space(image,5);image.addView(Ui.text(this,"Применяется в игровом режиме AIScaler",12,Ui.MUTED));Ui.space(image,12);
        if(Build.VERSION.SDK_INT>=33){preview=new PreviewView(this);image.addView(preview,new LinearLayout.LayoutParams(-1,Ui.dp(this,116)));Ui.space(image,15);}
        Ui.scaling(image);Ui.filters(image);image.addView(Ui.button(this,"По умолчанию",false,()->Ui.reset(this)));Ui.space(l,22);
        Ui.section(l,"Приложение");LinearLayout updates=Ui.card(l,16);LinearLayout updateHeader=Ui.row(this);updateHeader.addView(Ui.heading(this,"Обновления",17),new LinearLayout.LayoutParams(0,-2,1));updateHeader.addView(Ui.text(this,"Сборка "+BuildConfig.VERSION_CODE,12,Ui.MUTED));updates.addView(updateHeader);Ui.space(updates,12);
        updater=new AppUpdater(this,updates);Ui.space(l,16);
        TextView foot=Ui.text(this,"AIScaler  •  Development",11,Ui.MUTED);foot.setGravity(Gravity.CENTER);l.addView(foot);
        if(b!=null){pendingStart=b.getBoolean("pendingStart");waitingOverlay=b.getBoolean("waitingOverlay");waitingShizuku=b.getBoolean("waitingShizuku");updater.restore(b);}
        Shizuku.addBinderReceivedListenerSticky(received);Shizuku.addBinderDeadListener(dead);Shizuku.addRequestPermissionResultListener(permission);refresh();
    }
    private void chooseGame(){
        if(!authorized()){Toast.makeText(this,"Сначала подключите Shizuku кнопкой запуска",Toast.LENGTH_LONG).show();return;}
        Intent intent=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> apps=getPackageManager().queryIntentActivities(intent,0);
        apps.removeIf(r->r.activityInfo==null||!r.activityInfo.exported||r.activityInfo.packageName.equals(getPackageName()));
        apps.sort((x,y)->x.loadLabel(getPackageManager()).toString().compareToIgnoreCase(y.loadLabel(getPackageManager()).toString()));
        if(apps.isEmpty()){Toast.makeText(this,"Нет доступных приложений",Toast.LENGTH_SHORT).show();return;}
        String[] names=new String[apps.size()];for(int j=0;j<names.length;j++)names[j]=apps.get(j).loadLabel(getPackageManager()).toString();
        new AlertDialog.Builder(this).setTitle("Игра или приложение").setItems(names,(dialog,which)->{
            android.content.pm.ActivityInfo info=apps.get(which).activityInfo;
            Intent player=new Intent(this,GamePlayerActivity.class).putExtra("component",new ComponentName(info.packageName,info.name).flattenToString());startActivity(player);
        }).setNegativeButton("Отмена",null).show();
    }
    private void setSide(String side){Ui.prefs(this).edit().putString("side",side).apply();updateSide();}
    private void updateSide(){boolean isLeft="left".equals(Ui.prefs(this).getString("side","right"));Ui.styleButton(left,isLeft);Ui.styleButton(right,!isLeft);}
    static boolean authorized(){try{return Shizuku.pingBinder()&&!Shizuku.isPreV11()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED&&Shizuku.getUid()==2000;}catch(RuntimeException e){return false;}}
    private void refresh(){
        if(status==null)return;
        String s;
        try{if(!Shizuku.pingBinder())s="Shizuku не запущен";else if(Shizuku.isPreV11())s="Обновите Shizuku";else if(Shizuku.getUid()!=2000)s="Нужен режим ADB";else if(!authorized())s="Требуется разрешение Shizuku";else s="Shizuku подключён • ADB";}catch(RuntimeException e){s="Shizuku недоступен";}
        if(OverlayService.running)s+="\nПанель активна";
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
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==OVERLAY){waitingOverlay=false;if(!Settings.canDrawOverlays(this))pendingStart=false;if(resumed)advance();refresh();}else if(updater!=null)updater.onResult(request,result);}
    @Override protected void onResume(){super.onResume();resumed=true;Ui.prefs(this).registerOnSharedPreferenceChangeListener(listener);if(preview!=null)preview.refresh();refresh();main.removeCallbacks(tick);main.post(tick);if(pendingStart&&!waitingShizuku&&!waitingOverlay)advance();if(updater!=null)updater.resume();}
    @Override protected void onPause(){resumed=false;main.removeCallbacks(tick);Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(listener);super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putBoolean("pendingStart",pendingStart);b.putBoolean("waitingOverlay",waitingOverlay);b.putBoolean("waitingShizuku",waitingShizuku);if(updater!=null)updater.save(b);}
    @Override protected void onDestroy(){Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(dead);Shizuku.removeRequestPermissionResultListener(permission);if(updater!=null)updater.close();super.onDestroy();}
}
