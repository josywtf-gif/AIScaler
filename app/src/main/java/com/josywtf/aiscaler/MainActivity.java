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

public final class MainActivity extends Activity {
    private TextView status; private PreviewView preview; private ShizukuPanel shizukuPanel;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(preview!=null)preview.refresh();};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(Ui.BG);
        LinearLayout l=Ui.col(this);int pad=Ui.dp(this,20);l.setPadding(pad,pad,pad,pad);scroll.addView(l);setContentView(scroll);
        l.addView(Ui.text(this,"GPU / IMAGE LAB",12,Ui.ACCENT));Ui.space(l,8);
        l.addView(Ui.heading(this,"AIScaler",36));
        l.addView(Ui.text(this,"Улучшение изображения • локально",15,Ui.MUTED));Ui.space(l,22);
        shizukuPanel=new ShizukuPanel(this,l);Ui.space(l,22);
        status=Ui.text(this,"",14,Ui.MUTED);l.addView(status);Ui.space(l,8);
        l.addView(Ui.button(this,"Запустить боковую панель",true,this::startPanel));Ui.space(l,8);
        l.addView(Ui.button(this,"Остановить панель",false,()->{stopService(new Intent(this,OverlayService.class));status.setText("Панель остановлена");}));Ui.space(l,24);
        l.addView(Ui.heading(this,"Положение панели",20));Ui.space(l,8);
        LinearLayout sides=new LinearLayout(this);
        for(String side:new String[]{"left","right"}){TextView v=Ui.button(this,side.equals("left")?"Слева":"Справа",false,()->{Ui.prefs(this).edit().putString("side",side).apply();updateSide();});sides.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(sides);sideLabel=Ui.text(this,"",13,Ui.MUTED);l.addView(sideLabel);updateSide();Ui.slider(l,"Высота","position",50,100,"%");Ui.space(l,24);
        l.addView(Ui.heading(this,"Лаборатория изображения",20));Ui.space(l,6);
        l.addView(Ui.text(this,Build.VERSION.SDK_INT>=33?"GPU-демо: параметры меняют тестовое изображение, не игру.":"GPU-демо требует Android 13 или новее.",13,Ui.MUTED));Ui.space(l,8);
        preview=new PreviewView(this);l.addView(preview,new LinearLayout.LayoutParams(-1,Ui.dp(this,180)));Ui.space(l,12);Ui.filters(l);
        Ui.space(l,20);l.addView(Ui.heading(this,"Генерация кадров",20));
        l.addView(Ui.text(this,"В разработке • Shizuku вместо MediaProjection; интерполяция пока недоступна",14,Ui.MUTED));Ui.space(l,20);
        l.addView(Ui.button(this,"Обновления / GitHub",false,()->{Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/josywtf-gif/AIScaler/releases/latest"));try{startActivity(i);}catch(ActivityNotFoundException e){Toast.makeText(this,"Браузер недоступен",Toast.LENGTH_SHORT).show();}}));
        Ui.space(l,12);l.addView(Ui.text(this,"0.2.0 • Shizuku / Development",12,Ui.MUTED));
    }
    private TextView sideLabel;
    private void updateSide(){sideLabel.setText("Выбрано: "+("left".equals(Ui.prefs(this).getString("side","right"))?"слева":"справа"));}
    @Override protected void onResume(){super.onResume();if(shizukuPanel!=null)shizukuPanel.refresh();Ui.prefs(this).registerOnSharedPreferenceChangeListener(listener);preview.refresh();status.setText(!Settings.canDrawOverlays(this)?"Нужно разрешение поверх приложений":OverlayService.running?"Панель активна":"Панель готова к запуску");}
    @Override protected void onPause(){Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(listener);super.onPause();}
    @Override protected void onDestroy(){if(shizukuPanel!=null)shizukuPanel.close();super.onDestroy();}
    private void startPanel(){
        if(!Settings.canDrawOverlays(this)){try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}catch(ActivityNotFoundException e){Toast.makeText(this,"Откройте разрешение в настройках Android",Toast.LENGTH_LONG).show();}return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},42);}
        try{startForegroundService(new Intent(this,OverlayService.class));status.setText("Запуск панели");}catch(RuntimeException e){status.setText("Не удалось запустить панель");}
    }
}
