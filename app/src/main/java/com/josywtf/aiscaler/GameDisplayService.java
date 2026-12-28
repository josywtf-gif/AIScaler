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
    private TaskTransfer.Task captured;
    private int displayId=-1,configuredWidth,configuredHeight,configuredDensity;
    private Object input;
    private Method inject;
    private Method setDisplay;
    public GameDisplayService(Context context){app=context;owner=context.getApplicationInfo().uid;}
    private void check(){if(android.os.Process.myUid()!=2000||Binder.getCallingUid()!=owner)throw new SecurityException("Unauthorized game session");}
    @Override public synchronized String open(Surface surface,String flat,int width,int height,int density,boolean generation){
        check();long token=Binder.clearCallingIdentity();
        try{
            String previousError=release();
            if(previousError!=null)throw new IllegalStateException(previousError);
            if(surface==null||!surface.isValid()||!validSize(width,height,density))throw new IllegalArgumentException("Invalid surface");
            TaskTransfer.Task task=TaskTransfer.decode(flat);
            if(task.user!=owner/100000||task.pkg.equals(app.getPackageName())||!TaskTransfer.at(task,0))throw new SecurityException("Активная задача изменилась");
            Context shell=app.createPackageContext("com.android.shell",0);
            if(shell.getApplicationInfo().uid!=2000)throw new SecurityException("Shell UID mismatch");
            // Use the real shell package context, not a DisplayManager cached under AIScaler.
            Context shellContext=new ContextWrapper(shell){
                @Override public Context getApplicationContext(){return this;}
                @Override public String getPackageName(){return "com.android.shell";}
                @Override public String getOpPackageName(){return "com.android.shell";}
            };
            DisplayManager dm;
            try{
                java.lang.reflect.Constructor<DisplayManager> ctor=DisplayManager.class.getDeclaredConstructor(Context.class);
                ctor.setAccessible(true);dm=ctor.newInstance(shellContext);
            }catch(ReflectiveOperationException e){dm=shell.getSystemService(DisplayManager.class);}
            int base=DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
            int flags=base;
            if(shell.checkSelfPermission("android.permission.ADD_TRUSTED_DISPLAY")==PackageManager.PERMISSION_GRANTED)flags|=(1<<10);
            target=surface;
            int sourceRate=FrameTiming.sourceRefresh(Build.VERSION.SDK_INT,generation);
            boolean rateRequested=false;
            if(sourceRate>0){
                try{display=createGameDisplay(dm,width,height,density,target,flags,sourceRate);}
                catch(SecurityException e){if(flags!=base)try{display=createGameDisplay(dm,width,height,density,target,base,sourceRate);}catch(RuntimeException|LinkageError rejected){android.util.Log.w("AIScaler","30Hz virtual display rejected",rejected);}}
                catch(RuntimeException|LinkageError e){android.util.Log.w("AIScaler","30Hz virtual display unavailable",e);}
                rateRequested=display!=null;
            }
            // Preserve the established launch path on older or incompatible OEM builds.
            if(display==null){
                try{display=dm.createVirtualDisplay("AIScaler Game",width,height,density,target,flags);}
                catch(SecurityException e){if(flags==base)throw e;display=dm.createVirtualDisplay("AIScaler Game",width,height,density,target,base);}
            }
            if(display==null)throw new IllegalStateException("Virtual display unavailable");
            displayId=display.getDisplay().getDisplayId();
            if(displayId<=0)throw new IllegalStateException("Invalid virtual display");
            String actual=verifiedSize(width,height);
            if(!actual.equals(width+"x"+height))throw new IllegalStateException("Геометрия игрового дисплея: "+actual+", ожидалось "+width+"x"+height);
            configuredWidth=width;configuredHeight=height;configuredDensity=density;
            prepareInput();
            if(inject==null)throw new IllegalStateException("Перенаправление управления недоступно");
            Intent launcher=shell.getPackageManager().getLaunchIntentForPackage(task.pkg);
            if(launcher==null||launcher.getComponent()==null||!task.pkg.equals(launcher.getComponent().getPackageName()))throw new IllegalStateException("Не найдена точка запуска игры");
            if(!TaskTransfer.at(task,0))throw new SecurityException("Активная задача изменилась");
            captured=task;
            TaskTransfer.stop(task);
            TaskTransfer.launch(task,launcher.getComponent().flattenToString(),displayId);
            return "OK|"+displayId+"|"+display.getDisplay().getRefreshRate()+"Hz|"+verifiedSize(width,height)+"|source_requested_hz="+sourceRate+"|source_rate_configured="+rateRequested+"|"+(inject!=null?"INPUT":"VIEW");
        }catch(Exception e){if(surface!=null&&target!=surface)surface.release();release();return "ERROR|"+e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());}
        finally{Binder.restoreCallingIdentity(token);}
    }
    // API 34+ only. Keep the physical display and app-global settings untouched.
    private static VirtualDisplay createGameDisplay(DisplayManager dm,int width,int height,int density,Surface surface,int flags,int hz){
        return dm.createVirtualDisplay(new VirtualDisplayConfig.Builder("AIScaler Game",width,height,density)
            .setSurface(surface).setFlags(flags).setRequestedRefreshRate(hz).build());
    }
    private static boolean validSize(int width,int height,int density){
        return Math.min(width,height)>=240&&Math.max(width,height)>=320&&Math.max(width,height)<=2560&&Math.min(width,height)<=1440&&density>=72&&density<=480;
    }
    @Override public synchronized String reconfigure(Surface surface,int width,int height,int density,boolean replaceSurface){
        check();long token=Binder.clearCallingIdentity();boolean retained=false;
        try{
            if(display==null||displayId<=0||!validSize(width,height,density)||target==null||(replaceSurface?(surface==null||!surface.isValid()):!target.isValid()))throw new IllegalStateException("Нет действующего игрового экрана");
            // Keep the display active on its previous consumer until the new logical geometry is published.
            // Switching to a differently sized ImageReader before resize can strand the producer.
            if(width!=configuredWidth||height!=configuredHeight||density!=configuredDensity){
                display.resize(width,height,density);
                configuredWidth=width;configuredHeight=height;configuredDensity=density;
            }
            String actual=verifiedSize(width,height);
            if(!actual.equals(width+"x"+height))throw new IllegalStateException("Геометрия игрового дисплея: "+actual+", ожидалось "+width+"x"+height);
            if(replaceSurface){display.setSurface(surface);Surface old=target;target=surface;retained=true;if(old!=null)old.release();}
            return "OK|"+actual;
        }catch(Exception e){return "ERROR|"+e.getClass().getSimpleName()+": "+e.getMessage();}
        finally{if(!retained&&surface!=null)surface.release();Binder.restoreCallingIdentity(token);}
    }
    // Android logical virtual-display geometry; not the game's internal 3D framebuffer.
    private String verifiedSize(int expectedW,int expectedH){
        android.graphics.Point size=new android.graphics.Point();
        for(int i=0;i<8;i++){
            display.getDisplay().getRealSize(size);
            if(size.x==expectedW&&size.y==expectedH)break;
            if(i<7)SystemClock.sleep(40);
        }
        return size.x+"x"+size.y;
    }
    @Override public String cpuTemperature(){check();long token=Binder.clearCallingIdentity();try{return DeviceThermals.cpu();}finally{Binder.restoreCallingIdentity(token);}}
    @Override public String gpuStats(){check();long token=Binder.clearCallingIdentity();try{return DeviceThermals.gpu();}finally{Binder.restoreCallingIdentity(token);}}
    @Override public String[] temperatures(){
        check();long token=Binder.clearCallingIdentity();
        try{return new String[]{DeviceThermals.cpu(),DeviceThermals.gpu()};}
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
    @Override public synchronized void close(){check();long token=Binder.clearCallingIdentity();try{String error=release();if(error!=null)throw new IllegalStateException(error);}finally{Binder.restoreCallingIdentity(token);}}
    private String release(){
        String error=null;
        if(captured!=null){
            try{TaskTransfer.stop(captured);}catch(Exception e){error="Не удалось закрыть игру: "+e.getMessage();android.util.Log.w("AIScaler",error,e);}
            captured=null;
        }
        displayId=-1;input=null;inject=null;setDisplay=null;
        if(display!=null){try{display.release();}catch(RuntimeException ignored){}display=null;}
        if(target!=null){target.release();target=null;}
        return error;
    }
    @Override public synchronized void destroy(){release();System.exit(0);}
}
