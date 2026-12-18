package com.josywtf.aiscaler;

import android.content.Context;
import android.os.Build;
import java.io.*;
import java.security.*;
import java.util.*;

/** Offline model extraction from the signed APK. Reuse an existing verified model. */
final class ModelStore {
    static String arch(){
        if(Build.VERSION.SDK_INT<31||!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"))return null;
        String m=Build.SOC_MODEL.toUpperCase(Locale.ROOT);
        if(m.contains("SM8750"))return "v79";
        if(m.contains("SM8650"))return "v75";
        return null;
    }
    static String name(){return "ifrnet_s_832x480_g16_"+arch()+".bin";}
    private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.ROOT,"%02x",x&255));return s.toString();}
    private static String digest(File f)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}
        return hex(d.digest());
    }
    static synchronized File verified(Context c)throws Exception{
        if(arch()==null)throw new IOException("Unsupported Snapdragon");
        Properties p=new Properties();
        try(InputStream in=c.getAssets().open("models/ifrnet.properties")){p.load(in);}
        String sha=p.getProperty(name()+".sha256","");long size=Long.parseLong(p.getProperty(name()+".size","0"));
        if(!sha.matches("[0-9a-f]{64}")||size<=0||size>200_000_000L)throw new IOException("Invalid APK model manifest");
        File f=new File(new File(c.getFilesDir(),"models/ifrnet-s-v1"),name());
        if(f.isFile()&&f.length()==size&&sha.equals(digest(f)))return f;
        if(!f.getParentFile().isDirectory()&&!f.getParentFile().mkdirs())throw new IOException("Cannot create model directory");
        File part=new File(f.getParentFile(),f.getName()+".part");part.delete();
        try{
            MessageDigest d=MessageDigest.getInstance("SHA-256");long total=0;
            try(InputStream in=c.getAssets().open("models/"+name());FileOutputStream out=new FileOutputStream(part)){
                byte[] b=new byte[65536];int n;
                while((n=in.read(b))!=-1){total+=n;if(total>size)throw new IOException("Unexpected asset size");d.update(b,0,n);out.write(b,0,n);}
                out.getFD().sync();
            }
            if(total!=size||!sha.equals(hex(d.digest())))throw new IOException("Embedded IFRNet-S integrity failure");
            android.system.Os.rename(part.getAbsolutePath(),f.getAbsolutePath());return f;
        }finally{part.delete();}
    }
}
