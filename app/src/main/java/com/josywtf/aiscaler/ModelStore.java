package com.josywtf.aiscaler;

import android.content.Context;
import android.os.Build;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;

/** Model-only download. The pinned digest is inside the signed APK, never trusted from the network. */
final class ModelStore {
    private static final String RELEASE="https://github.com/josywtf-gif/AIScaler/releases/download/models-ifrnet-s-v1/";
    static String arch(){
        if(Build.VERSION.SDK_INT<31||!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"))return null;
        String m=Build.SOC_MODEL.toUpperCase(Locale.ROOT);
        if(m.contains("SM8750"))return "v79";
        if(m.contains("SM8650"))return "v75";
        return null;
    }
    static String name(){return "ifrnet_s_832x480_g16_"+arch()+".bin";}
    static final class Spec {
        final long size;final String sha;
        Spec(long size,String sha){this.size=size;this.sha=sha;}
    }
    static Spec spec(Context c)throws IOException{
        if(arch()==null)throw new IOException("Unsupported Snapdragon");
        Properties p=new Properties();
        try(InputStream in=c.getAssets().open("models/ifrnet.properties")){p.load(in);}
        String sha=p.getProperty(name()+".sha256","");long size;
        try{size=Long.parseLong(p.getProperty(name()+".size","0"));}catch(NumberFormatException e){throw new IOException("Invalid model size",e);}
        if(!sha.matches("[0-9a-f]{64}")||size<=0||size>200_000_000L)throw new IOException("Invalid signed model manifest");
        return new Spec(size,sha);
    }
    static File file(Context c){return new File(new File(c.getFilesDir(),"models/ifrnet-s-v1"),name());}
    static boolean installed(Context c){
        try{return file(c).isFile()&&file(c).length()==spec(c).size;}catch(IOException e){return false;}
    }
    static File verified(Context c)throws Exception{
        Spec s=spec(c);File f=file(c);
        if(!f.isFile()||f.length()!=s.size)throw new IOException("IFRNet-S model not installed");
        if(!s.sha.equals(digest(f))){f.delete();throw new IOException("IFRNet-S integrity failure; enable generation again to download");}
        return f;
    }
    private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.ROOT,"%02x",x&255));return s.toString();}
    private static String digest(File f)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}
        return hex(d.digest());
    }
    private static boolean allowed(URL u){
        String h=u.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(u.getProtocol())&&(h.equals("github.com")||h.endsWith(".githubusercontent.com"));
    }
    static synchronized void download(Context c,IntConsumer progress,BooleanSupplier cancelled)throws Exception{
        Spec s=spec(c);File f=file(c);if(f.isFile()&&f.length()==s.size&&s.sha.equals(digest(f))){progress.accept(100);return;}
        if(!f.getParentFile().isDirectory()&&!f.getParentFile().mkdirs())throw new IOException("Cannot create model directory");
        File part=new File(f.getParentFile(),f.getName()+".part");part.delete();
        HttpsURLConnection cn=null;
        try{
            URL u=new URL(RELEASE+name());boolean connected=false;
            for(int i=0;i<6;i++){
                if(cancelled.getAsBoolean())throw new InterruptedIOException("Cancelled");
                if(!allowed(u))throw new IOException("Unexpected model host");
                cn=(HttpsURLConnection)u.openConnection();cn.setInstanceFollowRedirects(false);cn.setConnectTimeout(15000);cn.setReadTimeout(20000);
                int status=cn.getResponseCode();
                if(status>=300&&status<400){String loc=cn.getHeaderField("Location");cn.disconnect();cn=null;if(loc==null)throw new IOException("Missing redirect");u=new URL(u,loc);continue;}
                if(status!=200)throw new IOException("GitHub HTTP "+status);
                connected=true;break;
            }
            if(!connected)throw new IOException("Too many redirects");
            MessageDigest d=MessageDigest.getInstance("SHA-256");long total=0;int shown=-1;
            try(InputStream in=cn.getInputStream();FileOutputStream out=new FileOutputStream(part)){
                byte[] b=new byte[65536];int n;
                while((n=in.read(b))!=-1){
                    if(cancelled.getAsBoolean())throw new InterruptedIOException("Cancelled");
                    total+=n;if(total>s.size)throw new IOException("Unexpected file size");
                    d.update(b,0,n);out.write(b,0,n);int pct=(int)(100*total/s.size);if(pct!=shown){shown=pct;progress.accept(pct);}
                }
                out.getFD().sync();
            }
            if(cancelled.getAsBoolean())throw new InterruptedIOException("Cancelled");
            if(total!=s.size||!s.sha.equals(hex(d.digest())))throw new IOException("Model SHA-256 or size mismatch");
            android.system.Os.rename(part.getAbsolutePath(),f.getAbsolutePath());progress.accept(100);
        }finally{if(cn!=null)cn.disconnect();part.delete();}
    }
}
