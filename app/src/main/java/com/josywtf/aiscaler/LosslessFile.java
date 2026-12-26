package com.josywtf.aiscaler;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

// Import only the user's DLL, in app-private storage. It is never executed or packaged.
final class LosslessFile {
    static final String STATUS_KEY="lsfgStatus";
    private static final String ACTIVE="lsfgActiveDir",DIGEST="lsfgDigest",ERROR="lsfgError",MIGRATED="lsfgStage1Migrated";
    private static final int EMPTY=0,PREPARING=1,READY=2,FAILED=3;
    private static final long MAX=64L*1024*1024;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static volatile boolean working;
    private static volatile int progress;
    private LosslessFile(){}
    static boolean ready(SharedPreferences p){return p.getInt(STATUS_KEY,EMPTY)==READY&&!working;}
    static boolean busy(){return working;}
    static int progress(){return progress;}
    static void nativeProgress(int value){progress=Math.max(0,Math.min(100,value));}
    static String label(SharedPreferences p){
        if(working)return "Подготовка шейдеров: "+progress+"%";
        switch(p.getInt(STATUS_KEY,EMPTY)){
            case READY:return "Готов • Lossless.dll";
            case FAILED:return "Ошибка: "+p.getString(ERROR,"Не удалось подготовить LSFG");
            default:return "Не загружен";
        }
    }
    private static File active(Context c){
        String name=Ui.prefs(c).getString(ACTIVE,"");
        return name.matches("lsfg-[a-zA-Z0-9_-]+")?new File(c.getFilesDir(),name):null;
    }
    static String cachePath(Context c){File dir=active(c);return dir==null?null:dir.getAbsolutePath();}
    static String digest(SharedPreferences p){return p.getString(DIGEST,"");}
    static synchronized void initialize(Context c){
        Context app=c.getApplicationContext();SharedPreferences p=Ui.prefs(app);
        if(!p.getBoolean(MIGRATED,false)){
            int scale=FrameTiming.scale(p.getInt(FrameGeneration.MOTION_SCALE_KEY,100));
            p.edit().putBoolean(MIGRATED,true).putInt("frameMode",0).putInt(FrameGeneration.MOTION_SCALE_KEY,Math.max(25,Math.round(scale/25f)*25)).apply();
        }
        if(working)return;
        File dir=active(app);
        if(dir==null||!new File(dir,"Lossless.dll").isFile()){p.edit().putInt(STATUS_KEY,EMPTY).remove(ERROR).putInt("frameMode",0).apply();return;}
        start(app,p,dir,null);
    }
    static synchronized void install(Context c,Uri uri){
        if(working)return;
        Context app=c.getApplicationContext();start(app,Ui.prefs(app),active(app),uri);
    }
    private static void start(Context c,SharedPreferences p,File old,Uri uri){
        working=true;progress=0;
        p.edit().putInt(STATUS_KEY,PREPARING).remove(ERROR).apply();
        worker.execute(()->{
            File dir=old;boolean fresh=uri!=null;
            try{
                if(fresh){
                    dir=Files.createTempDirectory(c.getFilesDir().toPath(),"lsfg-").toFile();
                    copy(c,uri,new File(dir,"Lossless.dll"));
                }
                if(dir==null)throw new IOException("DLL отсутствует");
                File dll=new File(dir,"Lossless.dll");
                validate(dll);
                String digest=sha256(dll);
                nativeProgress(8);
                String error=LsfgNative.prepare(dll.getAbsolutePath(),dir.getAbsolutePath(),digest);
                if(error!=null)throw new IOException(error);
                // Only expose the new directory after validation, translation and every pipeline succeeds.
                if(!p.edit().putString(ACTIVE,dir.getName()).putString(DIGEST,digest).commit()){
                    SharedPreferences.Editor restore=p.edit().remove(DIGEST);if(old!=null)restore.putString(ACTIVE,old.getName());else restore.remove(ACTIVE);restore.apply();
                    throw new IOException("Не удалось сохранить состояние LSFG");
                }
                progress=100;working=false;
                p.edit().putInt(STATUS_KEY,READY).remove(ERROR).apply();
                if(fresh&&old!=null&&!old.equals(dir))delete(old);
            }catch(Exception|LinkageError failure){
                if(fresh&&dir!=null&&!dir.equals(old))delete(dir);
                working=false;progress=0;
                String message=failure.getMessage();if(message==null||message.isEmpty())message=failure.getClass().getSimpleName();
                p.edit().putInt(STATUS_KEY,FAILED).putString(ERROR,message).putInt("frameMode",0).apply();
            }
        });
    }
    private static void copy(Context c,Uri uri,File file)throws IOException{
        try(InputStream in=c.getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(file)){
            if(in==null)throw new IOException("Не удалось открыть файл");
            byte[] buf=new byte[32768];long total=0;int n;
            while((n=in.read(buf))!=-1){total+=n;if(total>MAX)throw new IOException("Файл больше 64 МБ");out.write(buf,0,n);}
            out.getFD().sync();
        }
    }
    private static void validate(File dll)throws IOException{
        try(RandomAccessFile r=new RandomAccessFile(dll,"r")){
            if(r.length()<128||r.length()>MAX||r.readUnsignedShort()!=0x4d5a)throw new IOException("Нужен оригинальный Lossless.dll (PE)");
            r.seek(60);long pe=Integer.toUnsignedLong(Integer.reverseBytes(r.readInt()));
            if(pe>r.length()-24)throw new IOException("Повреждён заголовок DLL");
            r.seek(pe);if(r.readInt()!=0x50450000||Short.toUnsignedInt(Short.reverseBytes(r.readShort()))!=0x8664)throw new IOException("Нужна Windows x64 DLL");
            r.seek(pe+22);if((Short.toUnsignedInt(Short.reverseBytes(r.readShort()))&0x2000)==0)throw new IOException("Файл не является DLL");
        }
    }
    private static String sha256(File dll)throws Exception{
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(dll)){byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)hash.update(b,0,n);}
        StringBuilder text=new StringBuilder(64);for(byte b:hash.digest()){int n=b&255;text.append("0123456789abcdef".charAt(n>>>4)).append("0123456789abcdef".charAt(n&15));}return text.toString();
    }
    private static void delete(File f){File[] children=f.listFiles();if(children!=null)for(File child:children)delete(child);f.delete();}
}
