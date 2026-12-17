package com.josywtf.aiscaler;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import rikka.shizuku.Shizuku;

final class ShizukuPanel {
    private static final int REQUEST=100;
    private final Activity activity;
    private final TextView status, result, probeButton;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Shizuku.UserServiceArgs args;
    private boolean bound,closed,running;
    private ICaptureProbe service;
    private final Shizuku.OnBinderReceivedListener received=()->refresh();
    private final Shizuku.OnBinderDeadListener dead=()->{service=null;bound=false;running=false;refresh();};
    private final Shizuku.OnRequestPermissionResultListener permission=(code,grant)->{if(code==REQUEST)refresh();};
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){if(closed)return;service=ICaptureProbe.Stub.asInterface(b);refresh();}
        @Override public void onServiceDisconnected(ComponentName n){service=null;bound=false;refresh();}
    };
    ShizukuPanel(Activity a,LinearLayout l){
        activity=a;
        args=new Shizuku.UserServiceArgs(new ComponentName(a,CaptureProbeService.class)).processNameSuffix("capture_probe").daemon(false).debuggable(false).version(1);
        l.addView(Ui.heading(a,"Shizuku • графический доступ",20));Ui.space(l,6);
        status=Ui.text(a,"",14,Ui.MUTED);l.addView(status);Ui.space(l,8);
        l.addView(Ui.button(a,"Подключить Shizuku",true,this::connect));Ui.space(l,8);
        probeButton=Ui.button(a,"Проверить захват экрана",false,this::probe);l.addView(probeButton);Ui.space(l,8);
        result=Ui.text(a,"Только по нажатию: один кадр, без сохранения. Запустите UDP-RDP отдельно для проверки совместимости.",13,Ui.MUTED);l.addView(result);
        Shizuku.addBinderReceivedListenerSticky(received);
        Shizuku.addBinderDeadListener(dead);
        Shizuku.addRequestPermissionResultListener(permission);
        refresh();
    }
    private boolean authorized(){try{return Shizuku.pingBinder()&&!Shizuku.isPreV11()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED;}catch(RuntimeException e){return false;}}
    void refresh(){
        if(closed)return;
        try{
            if(!Shizuku.pingBinder())status.setText("Shizuku не запущен. Запустите через беспроводную отладку.");
            else if(Shizuku.isPreV11())status.setText("Обновите Shizuku.");
            else if(!authorized())status.setText("Требуется разрешение Shizuku.");
            else if(Shizuku.getUid()!=2000)status.setText("Требуется режим ADB (UID 2000), не root.");
            else status.setText(service==null?(bound?"Подключение к службе…":"Разрешение получено • ADB"):"Подключено • ADB / UID 2000");
        }catch(RuntimeException e){status.setText("Shizuku недоступен");}
        probeButton.setEnabled(service!=null&&!running&&authorized());
        probeButton.setAlpha(probeButton.isEnabled()?1f:0.45f);
    }
    private void connect(){
        try{
            if(!Shizuku.pingBinder()||Shizuku.isPreV11()){refresh();return;}
            if(!authorized()){Shizuku.requestPermission(REQUEST);return;}
            if(Shizuku.getUid()!=2000){refresh();return;}
            if(!bound){bound=true;Shizuku.bindUserService(args,connection);}
            refresh();
        }catch(RuntimeException e){bound=false;status.setText("Не удалось подключиться: "+e.getClass().getSimpleName());}
    }
    private void probe(){
        ICaptureProbe s=service;if(s==null||running||!authorized())return;
        running=true;result.setText("Выполняется один системный снимок…");refresh();
        worker.execute(()->{
            String report;
            try{report=s.probe();}catch(Exception e){report="Служба недоступна: "+e.getClass().getSimpleName();}
            final String output=report;
            activity.runOnUiThread(()->{if(!closed){running=false;result.setText(output);refresh();}});
        });
    }
    void close(){
        closed=true;Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(dead);Shizuku.removeRequestPermissionResultListener(permission);
        if(bound)try{Shizuku.unbindUserService(args,connection,true);}catch(RuntimeException ignored){}
        service=null;worker.shutdownNow();
    }
}
