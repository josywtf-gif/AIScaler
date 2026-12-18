package com.josywtf.aiscaler;
import android.app.PendingIntent;
import android.content.*;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class PanelTileService extends TileService {
    private static PanelTileService listening;
    static void refresh(Context c){PanelTileService t=listening;if(t!=null)t.getMainExecutor().execute(()->{if(listening==t)t.sync();});}
    @Override public void onTileAdded(){super.onTileAdded();sync();}
    @Override public void onStartListening(){super.onStartListening();listening=this;sync();}
    @Override public void onStopListening(){if(listening==this)listening=null;super.onStopListening();}
    @Override public void onDestroy(){if(listening==this)listening=null;super.onDestroy();}
    private void sync(){Tile t=getQsTile();if(t==null)return;boolean active=OverlayService.running||OverlayService.connecting;t.setLabel("AIScaler");t.setState(active?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);t.setIcon(android.graphics.drawable.Icon.createWithResource(this,active?R.drawable.ic_panel_tile_active:R.drawable.ic_panel_tile));t.setSubtitle(OverlayService.connecting?"Подключение":active?"Панель включена":"Панель выключена");t.updateTile();}
    @Override public void onClick(){super.onClick();if(isLocked()){unlockAndRun(this::togglePanel);return;}togglePanel();}
    private void togglePanel(){
        Intent service=new Intent(this,OverlayService.class);
        if(OverlayService.running||OverlayService.connecting){stopService(service);sync();return;}
        if(Settings.canDrawOverlays(this)&&MainActivity.authorized()){
            try{startForegroundService(service);return;}catch(RuntimeException ignored){}
        }
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("startPanelFromTile",true);
        if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,41,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));else startActivityAndCollapse(open);
    }
}
