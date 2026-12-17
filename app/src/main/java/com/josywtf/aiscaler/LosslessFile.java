package com.josywtf.aiscaler;

import android.content.Context;
import android.net.Uri;
import java.io.*;

// Store only the user's own DLL in private app storage. Never execute it or ship it in APK.
// PE + DXBC validation is preliminary, not a guarantee of LSFG shader/driver compatibility.
final class LosslessFile {
    private static final long MAX=64L*1024*1024;
    static File file(Context c){return new File(c.getFilesDir(),"Lossless.dll");}
    static boolean present(Context c){return file(c).isFile();}
    static void remove(Context c){file(c).delete();}
    static synchronized void install(Context c,Uri uri)throws IOException{
        File tmp=File.createTempFile("lossless-",".tmp",c.getFilesDir());
        try{
            try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(tmp)){
                if(in==null)throw new IOException("Не удалось открыть файл");
                byte[] buf=new byte[32768];long total=0;int n;while((n=in.read(buf))!=-1){total+=n;if(total>MAX)throw new IOException("Слишком большой файл (максимум 64 МБ)");out.write(buf,0,n);}
            }
            try(RandomAccessFile r=new RandomAccessFile(tmp,"r")){
                if(r.length()<128||r.readUnsignedShort()!=0x4d5a)throw new IOException("Нужен оригинальный Lossless.dll (PE)");
                r.seek(60);long pe=Integer.toUnsignedLong(Integer.reverseBytes(r.readInt()));
                if(pe>r.length()-24)throw new IOException("Повреждён заголовок DLL");
                r.seek(pe);if(r.readInt()!=0x50450000||Short.toUnsignedInt(Short.reverseBytes(r.readShort()))!=0x8664)throw new IOException("Нужна Windows x64 DLL");
                r.seek(pe+22);if((Short.toUnsignedInt(Short.reverseBytes(r.readShort()))&0x2000)==0)throw new IOException("Файл не является DLL");
                r.seek(0);int match=0,count=0,v;byte[] sig={'D','X','B','C'},buf=new byte[32768];int n;
                while((n=r.read(buf))!=-1&&count<8)for(int i=0;i<n;i++){v=buf[i]&255;if(v==sig[match]){if(++match==sig.length){count++;match=0;}}else match=v==sig[0]?1:0;}
                if(count<8)throw new IOException("Не найдены ожидаемые ресурсы DXBC");
            }
            String nativeError;try{nativeError=LsfgNative.validate(tmp.getAbsolutePath());}catch(LinkageError e){throw new IOException("Не удалось загрузить нативный LSFG",e);}
            if(nativeError!=null)throw new IOException(nativeError);
            if(!tmp.renameTo(file(c)))throw new IOException("Не удалось сохранить DLL");
        }finally{tmp.delete();}
    }
}
