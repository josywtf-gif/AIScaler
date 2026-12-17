package com.josywtf.aiscaler;

import android.os.Process;
import android.os.SystemClock;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// Runs only as the Shizuku UserService. Fixed command; no arbitrary shell API.
public final class CaptureProbeService extends ICaptureProbe.Stub {
    private final AtomicBoolean busy = new AtomicBoolean();
    public CaptureProbeService() {}
    @Override public String probe() {
        if (Process.myUid() != 2000) return "Тест требует Shizuku в режиме ADB (UID 2000).";
        if (!busy.compareAndSet(false,true)) return "Тест уже выполняется.";
        java.lang.Process child = null;
        Thread watchdog = null;
        long start = SystemClock.elapsedRealtime();
        try {
            child = new ProcessBuilder("/system/bin/screencap","-p").redirectErrorStream(true).start();
            final java.lang.Process proc = child;
            watchdog = new Thread(() -> {
                try { Thread.sleep(8000); proc.destroyForcibly(); } catch (InterruptedException ignored) {}
            }, "capture-timeout");
            watchdog.setDaemon(true); watchdog.start();
            // The PNG image never leaves this process. Keep only the first 24 bytes.
            byte[] header = new byte[24]; int offset=0; long bytes=0;
            try (InputStream stream=child.getInputStream()) {
                byte[] chunk=new byte[32768]; int n;
                while((n=stream.read(chunk))!=-1) {
                    int take=Math.min(n,header.length-offset);
                    if(take>0){System.arraycopy(chunk,0,header,offset,take);offset+=take;}
                    bytes+=n;
                    if(bytes>64L*1024*1024) return "Превышен лимит размера диагностического кадра.";
                }
            }
            if(!child.waitFor(1,TimeUnit.SECONDS) || child.exitValue()!=0 || offset!=24 ||
                    header[0]!=(byte)137 || header[1]!=80 || header[2]!=78 || header[3]!=71)
                return "Системный захват недоступен или заблокирован прошивкой.";
            java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(header);
            int w=b.getInt(16),h=b.getInt(20);
            if(w<=0||h<=0) return "Некорректный размер кадра.";
            return "Shizuku: UID 2000\nКадр: "+w+" × "+h+"\nPNG: "+(bytes/1024)+" КБ\nЗахват: "+(SystemClock.elapsedRealtime()-start)+" мс\nMediaProjection не используется. Проверьте, продолжается ли трансляция UDP-RDP.";
        } catch(Exception e) { return "Ошибка захвата: "+e.getClass().getSimpleName(); }
        finally { if(watchdog!=null)watchdog.interrupt(); if(child!=null)child.destroyForcibly();busy.set(false); }
    }
    @Override public void destroy(){System.exit(0);}
}
