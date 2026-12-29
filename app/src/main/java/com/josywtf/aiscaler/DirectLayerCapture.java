package com.josywtf.aiscaler;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Phase 1: bounded, UID-filtered real capture, not a continuous rendering backend.
// All privileged calls run in the existing authenticated Shizuku shell service.
final class DirectLayerCapture {
    static final String ENABLED="direct_layer_capture";
    static final String REPORT="direct_layer_report";
    private static final int SAMPLES=4;
    private HardwareBuffer retained;

    Bundle probe(Context app,int owner,String requested) throws Exception {
        release();
        if(Build.VERSION.SDK_INT<34)throw new UnsupportedOperationException("Требуется Android 14+");
        TaskTransfer.Task task=TaskTransfer.current(owner/100000,app.getPackageName());
        if(!task.token().equals(requested))throw new SecurityException("Активная игра изменилась");
        PackageManager pm=app.getPackageManager();
        int uid=pm.getPackageUid(task.pkg,0);
        if(uid<10000||uid==owner||uid/100000!=task.user)throw new SecurityException("Недопустимый UID");
        String[] packages=pm.getPackagesForUid(uid);
        if(packages==null||packages.length!=1||!task.pkg.equals(packages[0]))
            throw new SecurityException("UID не принадлежит только выбранному приложению");
        for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0))
            if(info.activityInfo!=null&&task.pkg.equals(info.activityInfo.packageName))
                throw new SecurityException("Рабочий стол не является игрой");
        if(pm.getLaunchIntentForPackage(task.pkg)==null)throw new SecurityException("Приложение нельзя запустить");
        String pids=processIds(app,uid);
        Class<?> wmClass=Class.forName("android.view.IWindowManager");
        // Android 16 QPR2/17 moved the internal capture types. Resolve the
        // actual WindowManager signature before any capture is requested.
        String api="android.window.ScreenCaptureInternal";
        Method capture;
        try{
            capture=wmClass.getMethod("captureDisplay",int.class,
                    Class.forName(api+"$CaptureArgs"),Class.forName(api+"$ScreenCaptureListener"));
        }catch(ClassNotFoundException|NoSuchMethodException unavailable){
            api="android.window.ScreenCapture";
            capture=wmClass.getMethod("captureDisplay",int.class,
                    Class.forName(api+"$CaptureArgs"),Class.forName(api+"$ScreenCaptureListener"));
        }
        Class<?> sc=Class.forName(api);
        Class<?> builderClass=Class.forName(api+"$CaptureArgs$Builder");
        Class<?> syncClass=Class.forName(api+"$SynchronousScreenCaptureListener");
        Class<?> resultClass=Class.forName(api+"$ScreenshotHardwareBuffer");
        Object builder=builderClass.getConstructor().newInstance();
        builderClass.getMethod("setUid",long.class).invoke(builder,(long)uid);
        // Both policies must explicitly redact protected content. Older
        // implementations expose boolean setters instead of integer policies.
        Method securePolicy=null,protectedPolicy=null;
        try{
            securePolicy=builderClass.getMethod("setSecureContentPolicy",int.class);
            protectedPolicy=builderClass.getMethod("setProtectedContentPolicy",int.class);
        }catch(NoSuchMethodException unavailable){
            securePolicy=null;protectedPolicy=null;
        }
        if(securePolicy!=null&&protectedPolicy!=null){
            final int redact=0; // AOSP Secure/ProtectedContentPolicy.REDACT
            securePolicy.invoke(builder,redact);
            protectedPolicy.invoke(builder,redact);
        }else{
            builderClass.getMethod("setCaptureSecureLayers",boolean.class).invoke(builder,false);
            builderClass.getMethod("setAllowProtected",boolean.class).invoke(builder,false);
        }
        builderClass.getMethod("setPixelFormat",int.class).invoke(builder,HardwareBuffer.RGBA_8888);
        Object captureArgs=builderClass.getMethod("build").invoke(builder);
        // app_process UserService is not bound as a normal Android application.
        // WindowManagerGlobal initializes animator state using ApplicationSharedMemory
        // on Android 17. Obtain the same Binder interface without that UI initialization.
        android.os.IBinder window=(android.os.IBinder)Class.forName("android.os.ServiceManager")
                .getMethod("getService",String.class).invoke(null,"window");
        if(window==null)throw new IllegalStateException("Нет WindowManager");
        Object wm=Class.forName("android.view.IWindowManager$Stub")
                .getMethod("asInterface",android.os.IBinder.class).invoke(null,window);
        if(wm==null)throw new IllegalStateException("Нет интерфейса WindowManager");
        Method makeListener=sc.getMethod("createSyncCaptureListener");
        Method getBuffer=syncClass.getMethod("getBuffer");
        Method hardware=resultClass.getMethod("getHardwareBuffer");
        Method secure=resultClass.getMethod("containsSecureLayers");
        Method color=resultClass.getMethod("getColorSpace");
        HardwareBuffer last=null;
        ColorSpace colors=null;
        long min=Long.MAX_VALUE,max=0,total=0;
        int n=0;
        try{
            for(int i=0;i<SAMPLES;i++){
                Object listener=makeListener.invoke(null);
                long start=SystemClock.elapsedRealtimeNanos();
                capture.invoke(wm,task.display,captureArgs,listener);
                Object screenshot=getBuffer.invoke(listener);
                long elapsed=SystemClock.elapsedRealtimeNanos()-start;
                if(screenshot==null)throw new IllegalStateException("SurfaceFlinger не вернул кадр");
                HardwareBuffer next=(HardwareBuffer)hardware.invoke(screenshot);
                if(next==null||next.isClosed())throw new IllegalStateException("Нет HardwareBuffer");
                try{
                    if(Boolean.TRUE.equals(secure.invoke(screenshot))||(next.getUsage()&HardwareBuffer.USAGE_PROTECTED_CONTENT)!=0)
                        throw new SecurityException("Защищённые слои исключены");
                    if(next.getWidth()<=0||next.getHeight()<=0||next.getLayers()!=1)
                        throw new IllegalStateException("Некорректная геометрия буфера");
                    colors=(ColorSpace)color.invoke(screenshot);
                    if(last!=null)last.close();
                    last=next;next=null;
                }finally{if(next!=null)next.close();}
                min=Math.min(min,elapsed);max=Math.max(max,elapsed);total+=elapsed;n++;
                // Never enter an unbounded capture loop on an unverified firmware.
                if(elapsed>100_000_000L)break;
            }
            if(!task.token().equals(TaskTransfer.current(owner/100000,app.getPackageName()).token()))
                throw new SecurityException("Игра изменилась во время теста");
            Bundle reply=new Bundle();
            reply.putString("report","API: "+api+"\n"+String.format(Locale.US,"Пакет: %s\nUID: %d · PID: %s · Task: %d · Display: %d\nКадры: %d · %dx%d · format=%d · usage=0x%x\nЗахват min/avg/max: %.2f / %.2f / %.2f мс\nЦвет: %s",task.pkg,uid,pids,task.child,task.display,n,last.getWidth(),last.getHeight(),last.getFormat(),last.getUsage(),min/1e6,total/(n*1e6),max/1e6,colors==null?"unknown":colors.getName()));
            reply.putParcelable("buffer",last);
            if(colors!=null)reply.putInt("colorId",colors.getId());
            retained=last;last=null;
            return reply;
        }finally{if(last!=null)last.close();}
    }

    private static String processIds(Context app,int uid){
        try{
            ActivityManager am=app.getSystemService(ActivityManager.class);
            List<ActivityManager.RunningAppProcessInfo> running=am==null?null:am.getRunningAppProcesses();
            ArrayList<String> ids=new ArrayList<>();
            if(running!=null)for(ActivityManager.RunningAppProcessInfo process:running)
                if(process.uid==uid)ids.add(Integer.toString(process.pid));
            return ids.isEmpty()?"unknown":String.join(",",ids);
        }catch(RuntimeException ignored){return "unknown";}
    }

    // Validate the actual parcelled hardware buffer in the app process, without CPU pixel mapping.
    static String receive(Bundle response){
        if(response==null)return "Ошибка: пустой ответ Shizuku";
        String report=response.getString("report","Ошибка: нет результата");
        HardwareBuffer buffer=null;
        Bitmap image=null;
        try{
            buffer=response.getParcelable("buffer");
            if(buffer==null)return report;
            if(buffer.isClosed()||(buffer.getUsage()&HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)==0)
                return report+"\nBinder: буфер не пригоден для GPU";
            image=Bitmap.wrapHardwareBuffer(buffer,null);
            if(image==null)return report+"\nBinder: буфер получен, hardware bitmap недоступен";
            return report+"\nBinder: HardwareBuffer получен\nHardware bitmap: OK\n"+GpuBufferProbe.run(buffer)+"\nНепрерывный вывод LSFG пока не подключён";
        }catch(RuntimeException e){return report+"\nПроверка буфера: "+error(e);}
        finally{if(image!=null)image.recycle();if(buffer!=null)buffer.close();}
    }

    static String error(Throwable e){
        while(e instanceof InvocationTargetException&&e.getCause()!=null)e=e.getCause();
        return e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());
    }

    void release(){if(retained!=null){retained.close();retained=null;}}
}
