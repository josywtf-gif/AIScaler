package com.josywtf.aiscaler;

import android.app.ActivityOptions;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.display.*;
import android.os.*;
import android.view.*;
import java.lang.reflect.Method;

// Separate Shizuku ADB UserService; never mirrors the physical display.
public final class GameDisplayService extends IGameDisplay.Stub {
    private final Context app;
    private final int owner;
    private VirtualDisplay display;
    private Surface target;
    private int displayId=-1;
    private Object input;
    private Method inject;
    private Method setDisplay;
    public GameDisplayService(Context context){app=context;owner=context.getApplicationInfo().uid;}
    private void check(){if(android.os.Process.myUid()!=2000||Binder.getCallingUid()!=owner)throw new SecurityException("Unauthorized game session");}
    @Override public synchronized String open(Surface surface,String flat,int width,int height,int density){
        check();long token=Binder.clearCallingIdentity();
        try{
            release();
            if(surface==null||!surface.isValid()||width<320||height<240||width>2560||height>1440||density<120||density>480)throw new IllegalArgumentException("Invalid surface");
            ComponentName component=ComponentName.unflattenFromString(flat);
            if(component==null||component.getPackageName().equals(app.getPackageName()))throw new IllegalArgumentException("Invalid game");
            Context shell=app.createPackageContext("com.android.shell",0);
            Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(component.getPackageName());
            boolean allowed=false;
            for(android.content.pm.ResolveInfo r:shell.getPackageManager().queryIntentActivities(query,0))
                if(r.activityInfo!=null&&r.activityInfo.exported&&component.equals(new ComponentName(r.activityInfo.packageName,r.activityInfo.name)))allowed=true;
            if(!allowed)throw new SecurityException("Not a launchable activity");
            DisplayManager dm=shell.getSystemService(DisplayManager.class);
            int flags=DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
            // System-supported shell permission only. No secure display, no permission bypass.
            if(shell.checkSelfPermission("android.permission.ADD_TRUSTED_DISPLAY")==PackageManager.PERMISSION_GRANTED)
                flags|=(1<<10)|(1<<6)|(1<<8);
            target=surface;
            try{display=dm.createVirtualDisplay("AIScaler Game",width,height,density,target,flags);}
            catch(SecurityException e){display=dm.createVirtualDisplay("AIScaler Game",width,height,density,target,DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY|DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);}
            if(display==null)throw new IllegalStateException("Virtual display unavailable");
            displayId=display.getDisplay().getDisplayId();
            if(displayId<=0)throw new IllegalStateException("Invalid virtual display");
            prepareInput();
            Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            ActivityOptions options=ActivityOptions.makeBasic();options.setLaunchDisplayId(displayId);
            shell.startActivity(launch,options.toBundle());
            return "OK|"+displayId+"|"+(inject!=null?"INPUT":"VIEW");
        }catch(Exception e){release();return "ERROR|"+e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());}
        finally{Binder.restoreCallingIdentity(token);}
    }
    private void prepareInput(){
        input=null;inject=null;setDisplay=null;
        try{
            Class<?> type;
            try{type=Class.forName("android.hardware.input.InputManagerGlobal");}
            catch(ClassNotFoundException e){type=Class.forName("android.hardware.input.InputManager");}
            input=type.getMethod("getInstance").invoke(null);
            Method method=type.getMethod("injectInputEvent",InputEvent.class,int.class);
            Method set=InputEvent.class.getMethod("setDisplayId",int.class);
            if(input!=null){setDisplay=set;inject=method;}
        }catch(Exception ignored){input=null;inject=null;setDisplay=null;}
    }
    private void send(InputEvent event){
        check();if(event==null||displayId<=0||inject==null||setDisplay==null)return;
        long token=Binder.clearCallingIdentity();
        try{setDisplay.invoke(event,displayId);inject.invoke(input,event,0);}catch(Exception ignored){}
        finally{Binder.restoreCallingIdentity(token);}
    }
    @Override public synchronized void touch(MotionEvent event){send(event);}
    @Override public synchronized void key(KeyEvent event){send(event);}
    @Override public synchronized void close(){check();long token=Binder.clearCallingIdentity();try{release();}finally{Binder.restoreCallingIdentity(token);}}
    private void release(){displayId=-1;input=null;inject=null;setDisplay=null;if(display!=null){try{display.release();}catch(RuntimeException ignored){}display=null;}if(target!=null){target.release();target=null;}}
    @Override public synchronized void destroy(){release();System.exit(0);}
}
