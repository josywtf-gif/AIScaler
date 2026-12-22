package com.josywtf.aiscaler;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

// Deep mode includes explicitly disclosed small sampled game-buffer evidence; no touch coordinates or full-resolution screenshots.
// The bounded queue and disk I/O never block the render/UI thread.
final class SessionLog {
    private static final String TAG="AIScalerLog";
    private final Context app;
    final int level;
    static int level(android.content.SharedPreferences prefs){
        return DiagnosticLevel.resolve(prefs.getBoolean("diagnosticLog",false),prefs.getInt(DiagnosticLevel.KEY,-1),prefs.getBoolean(GpuDiagnostics.TRACE_KEY,false));
    }
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(128),r->{Thread t=new Thread(r,"AIScaler-log");t.setDaemon(true);return t;});
    private final AtomicInteger dropped=new AtomicInteger(),evidenceDropped=new AtomicInteger();
    private final long start=SystemClock.elapsedRealtime();
    private volatile boolean closed;
    private BufferedWriter writer;
    private Uri uri;
    private long nextThermalSample,nextFlush;private String thermalValues="";
    SessionLog(Context context,int level){
        app=context.getApplicationContext();this.level=level;
        submit(()->open());
    }
    private void submit(Runnable r){try{io.execute(r);}catch(RejectedExecutionException e){dropped.incrementAndGet();}}
    private void open(){
        ContentResolver cr=app.getContentResolver();
        try{
            String stamp=new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS",Locale.US).format(new Date());
            ContentValues cv=new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME,"AIScaler_"+stamp+".txt");cv.put(MediaStore.MediaColumns.MIME_TYPE,"text/plain");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/AIScaler");cv.put(MediaStore.MediaColumns.IS_PENDING,1);
            uri=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cv);
            if(uri==null)throw new IOException("Downloads insert failed");
            OutputStream out=cr.openOutputStream(uri,"w");if(out==null)throw new IOException("Downloads open failed");
            writer=new BufferedWriter(new OutputStreamWriter(out,StandardCharsets.UTF_8));
            write("AIScaler "+BuildConfig.VERSION_NAME+" build="+BuildConfig.VERSION_CODE+" Android="+Build.VERSION.SDK_INT+" device="+Build.MODEL+" diagnostic_level="+level+" session_start_elapsed_ms="+start+" elapsed_realtime_ns="+SystemClock.elapsedRealtimeNanos()+" monotonic_ns="+System.nanoTime()+" wall_ms="+System.currentTimeMillis()+" CPU timings are command submission, not GPU completion; FRAME, PRESENT and EVIDENCE are linked by submission_id; deep mode contains sampled game-buffer previews; evidence=zlib+base64 raw bytes");
            ContentValues visible=new ContentValues();visible.put(MediaStore.MediaColumns.IS_PENDING,0);cr.update(uri,visible,null,null);
        }catch(Exception e){Log.e(TAG,"Cannot create log",e);closeWriter();if(uri!=null){try{cr.delete(uri,null,null);}catch(Exception ignored){}uri=null;}SessionErrors.record(app,"Лог: "+e);}
    }
    private void write(String line){
        if(writer==null)return;
        try{writer.write(line);writer.newLine();long now=SystemClock.elapsedRealtime();if(now>=nextFlush){writer.flush();nextFlush=now+5000;}}catch(IOException e){Log.e(TAG,"Log write failed",e);closeWriter();}
    }
    private void closeWriter(){if(writer!=null){try{writer.close();}catch(IOException ignored){}writer=null;}}
    void event(String line){if(!closed){long t=SystemClock.elapsedRealtime()-start;submit(()->write(t+"ms EVENT "+line));}}
    void frame(String line){if(!closed&&DiagnosticLevel.frames(level)){long t=SystemClock.elapsedRealtimeNanos();submit(()->write(t/1000+"us FRAME "+line));}}
    // Caller owns the array or passes a clone. Compress only on the bounded writer thread.
    void evidence(String kind,String metadata,byte[] data){
        if(closed||!DiagnosticLevel.pixels(level))return;
        if(io.getQueue().size()>=64){evidenceDropped.incrementAndGet();return;}
        long t=SystemClock.elapsedRealtime()-start;
        try{io.execute(()->{
            try{write(t+"ms EVIDENCE kind="+kind+" "+metadata+" encoding=zlib+base64 raw_bytes="+data.length+" data="+EvidenceCodec.encode(data));}
            catch(IOException|RuntimeException e){evidenceDropped.incrementAndGet();write(t+"ms EVENT EVIDENCE_ENCODE_FAILED kind="+kind);}
        });}catch(RejectedExecutionException e){evidenceDropped.incrementAndGet();}
    }
    void sample(String line){if(!closed){long t=SystemClock.elapsedRealtime()-start;submit(()->{
        if(t>=nextThermalSample){nextThermalSample=t+5000;
        PowerManager pm=app.getSystemService(PowerManager.class);int thermal=pm==null?-1:pm.getCurrentThermalStatus();
        android.content.Intent battery=app.registerReceiver(null,new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));int batt=battery==null?-1:battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,-1);
        android.os.BatteryManager bm=app.getSystemService(android.os.BatteryManager.class);int current=Integer.MIN_VALUE;try{if(bm!=null)current=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);}catch(RuntimeException ignored){}
        int voltage=battery==null?-1:battery.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE,-1);
        int plugged=battery==null?-1:battery.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,-1);
        thermalValues=" thermal_status="+thermal+" battery_temp_deci_c="+batt+" battery_current_ua="+(current==Integer.MIN_VALUE?"unavailable":String.valueOf(current))+" battery_voltage_mv="+voltage+" battery_plugged="+plugged;
        }
        write(t+"ms STAT "+line+thermalValues+" log_dropped="+dropped.getAndSet(0)+" evidence_log_dropped="+evidenceDropped.getAndSet(0));
    });}}
    void close(){
        if(closed)return;closed=true;
        // Reserve room for finalization even when diagnostics are overloaded.
        Runnable end=()->{write((SystemClock.elapsedRealtime()-start)+"ms END dropped="+dropped.get()+" evidence_dropped="+evidenceDropped.get());closeWriter();};
        try{io.execute(end);}catch(RejectedExecutionException e){io.getQueue().clear();try{io.execute(end);}catch(RejectedExecutionException ignored){}}
        io.shutdown();
    }
}
