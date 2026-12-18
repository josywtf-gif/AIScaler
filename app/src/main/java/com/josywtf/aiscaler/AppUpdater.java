package com.josywtf.aiscaler;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

final class AppUpdater {
    private static final int SOURCE=201, INSTALL=202;
    private static final long LIMIT=200L*1024*1024;
    private static final String API="https://api.github.com/repos/josywtf-gif/AIScaler/releases?per_page=30";
    private final Activity a;private final UpdateButton button;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean closed;private boolean busy,waitingSource,waitingInstall,ready;
    AppUpdater(Activity activity,LinearLayout l){a=activity;button=new UpdateButton(a);button.setOnClickListener(v->start());l.addView(button,new LinearLayout.LayoutParams(-1,Ui.dp(a,54)));state("Обновить",-1,true);}
    private void state(String label,int progress,boolean enabled){if(!closed)button.setState(label,progress,enabled);}
    private void post(String label,int progress,boolean enabled){a.runOnUiThread(()->state(label,progress,enabled));}
    private void start(){
        if(closed||busy||waitingSource||waitingInstall)return;
        if(ready){install();return;}
        busy=true;state("Проверка обновлений…",-1,false);
        worker.execute(()->{
            File dest=UpdateProvider.file(a),part=new File(a.getCacheDir(),"aiscaler-update.part");
            try{
                JSONArray releases=new JSONArray(readJson(API));
                long version=-1;String tag=null;JSONObject asset=null;
                for(int i=0;i<releases.length();i++){
                    JSONObject release=releases.getJSONObject(i);
                    String candidate=release.optString("tag_name");
                    if(release.optBoolean("draft")||release.optBoolean("prerelease")||!candidate.matches("build-[0-9]+"))continue;
                    long v;
                    try{v=Long.parseLong(candidate.substring(6));}catch(NumberFormatException e){continue;}
                    if(v<=version||v>Integer.MAX_VALUE)continue;
                    JSONArray assets=release.optJSONArray("assets");if(assets==null)continue;
                    for(int n=0;n<assets.length();n++){
                        JSONObject item=assets.getJSONObject(n);
                        if(item.optString("name").matches("AIScaler-[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9-]+)?-build\\."+v+"\\.apk")&&item.optLong("size")>0&&item.optLong("size")<=LIMIT){
                            String link=item.optString("browser_download_url");
                            if(!link.equals("https://github.com/josywtf-gif/AIScaler/releases/download/"+candidate+"/"+item.optString("name")))continue;
                            version=v;tag=candidate;asset=item;break;
                        }
                    }
                }
                if(asset==null)throw new IOException("Релиз APK не найден");
                if(version<=BuildConfig.VERSION_CODE){finish("Уже последняя версия");return;}
                long expected=asset.getLong("size");if(expected<=0||expected>LIMIT)throw new IOException("Некорректный размер APK");
                String url=asset.getString("browser_download_url"),digest=asset.optString("digest","");
                if(!url.startsWith("https://github.com/josywtf-gif/AIScaler/releases/download/"+tag+"/"))throw new IOException("Недоверенный адрес");
                download(url,part,expected,digest);
                post("Проверка APK…",100,false);verify(part,version);
                if(dest.exists()&&!dest.delete())throw new IOException("Не удалось заменить файл");
                if(!part.renameTo(dest))throw new IOException("Не удалось сохранить APK");
                a.runOnUiThread(()->{if(closed)return;busy=false;ready=true;install();});
            }catch(Exception e){part.delete();android.util.Log.w("AIScalerUpdate","Update failed",e);finish("Ошибка • повторить");a.runOnUiThread(()->{if(!closed&&!a.isFinishing())new AlertDialog.Builder(a).setTitle("Не удалось обновить AIScaler").setMessage(e.getClass().getSimpleName()+": "+(e.getMessage()==null?"Неизвестная ошибка":e.getMessage())).setPositiveButton("OK",null).show();});}
        });
    }
    private void finish(String message){a.runOnUiThread(()->{if(closed)return;busy=false;ready=false;state(message,-1,true);});}
    private static HttpURLConnection connect(String address)throws IOException{
        URL u=new URL(address);if(!"https".equals(u.getProtocol()))throw new IOException("HTTPS required");
        HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setConnectTimeout(12000);c.setReadTimeout(60000);c.setRequestProperty("User-Agent","AIScaler-Android");c.setInstanceFollowRedirects(true);return c;
    }
    private static String readJson(String url)throws Exception{
        HttpURLConnection c=connect(url);c.setRequestProperty("Accept","application/vnd.github+json");
        try{if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>1024*1024)throw new IOException("Response too large");out.write(b,0,n);}return out.toString("UTF-8");}}finally{c.disconnect();}
    }
    private void download(String url,File file,long expected,String digest)throws Exception{
        HttpURLConnection c=connect(url);MessageDigest sha=MessageDigest.getInstance("SHA-256");long total=0;int last=-1;
        try{if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(file)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(closed||Thread.currentThread().isInterrupted())throw new InterruptedIOException();total+=n;if(total>expected||total>LIMIT)throw new IOException("Size mismatch");out.write(b,0,n);sha.update(b,0,n);int pct=(int)(total*100/expected);if(pct!=last){last=pct;post("Скачивание  "+pct+"%",pct,false);}}}if(total!=expected)throw new IOException("Incomplete APK");if(digest.startsWith("sha256:")){StringBuilder hex=new StringBuilder();for(byte b:sha.digest())hex.append(String.format(Locale.ROOT,"%02x",b&255));if(!digest.substring(7).equalsIgnoreCase(hex.toString()))throw new SecurityException("Digest mismatch");}}finally{c.disconnect();}
    }
    private void verify(File apk,long expected)throws Exception{
        PackageManager pm=a.getPackageManager();
        PackageInfo archive=pm.getPackageArchiveInfo(apk.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo installed=pm.getPackageInfo(a.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(archive==null||!a.getPackageName().equals(archive.packageName)||archive.getLongVersionCode()<=installed.getLongVersionCode()||(expected>0&&archive.getLongVersionCode()!=expected)||archive.signingInfo==null||installed.signingInfo==null)throw new SecurityException("Invalid APK");
        android.content.pm.Signature[] x=archive.signingInfo.getApkContentsSigners(),y=installed.signingInfo.getApkContentsSigners();
        if(x==null||y==null||x.length==0||!new HashSet<>(Arrays.asList(x)).equals(new HashSet<>(Arrays.asList(y))))throw new SecurityException("Signature mismatch");
    }
    private void install(){
        if(closed||busy)return;
        if(!a.getPackageManager().canRequestPackageInstalls()){
            waitingSource=true;state("Разрешить установку",-1,false);
            try{a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())),SOURCE);}catch(RuntimeException e){waitingSource=false;state("Разрешить установку",-1,true);}return;
        }
        busy=true;state("Подготовка установки…",100,false);
        worker.execute(()->{
            try{verify(UpdateProvider.file(a),0);a.runOnUiThread(()->{
                if(closed)return;busy=false;
                try{Uri uri=Uri.parse("content://"+a.getPackageName()+".updates/update.apk");
                    Intent intent=new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true);
                    intent.setClipData(ClipData.newRawUri("AIScaler update",uri));waitingInstall=true;state("Установка…",100,false);a.startActivityForResult(intent,INSTALL);
                }catch(RuntimeException e){waitingInstall=false;state("Установить повторно",100,true);}
            });}catch(Exception e){UpdateProvider.file(a).delete();finish("APK не прошёл проверку • повторить");}
        });
    }
    void onResult(int request,int result){
        if(request==SOURCE){waitingSource=false;if(a.getPackageManager().canRequestPackageInstalls())install();else state("Разрешить установку",-1,true);}
        else if(request==INSTALL){waitingInstall=false;if(result==Activity.RESULT_OK){ready=false;UpdateProvider.file(a).delete();state("Установлено",100,true);}else state("Установить повторно",100,true);}
    }
    void resume(){if(!busy&&!waitingInstall&&!waitingSource&&ready)state("Установить обновление",100,true);}
    void save(Bundle b){b.putBoolean("updateReady",ready);b.putBoolean("updateSource",waitingSource);b.putBoolean("updateInstall",waitingInstall);}
    void restore(Bundle b){ready=b.getBoolean("updateReady")&&UpdateProvider.file(a).isFile();waitingSource=ready&&b.getBoolean("updateSource");waitingInstall=ready&&b.getBoolean("updateInstall");if(ready)state(waitingInstall?"Установка…":waitingSource?"Разрешить установку":"Установить обновление",100,!waitingInstall&&!waitingSource);}
    void close(){closed=true;worker.shutdownNow();}
    private static final class UpdateButton extends android.widget.TextView {
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);private int progress=-1;
        UpdateButton(Context c){super(c);setGravity(Gravity.CENTER);setTextSize(15);setTextColor(Ui.ACTIVE_TEXT);setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));setBackground(Ui.glass(c,true,30));setClipToOutline(true);setClickable(true);setFocusable(true);Ui.pressMotion(this);}
        void setState(String label,int p,boolean enabled){progress=p;setText(label);setEnabled(enabled);invalidate();}
        @Override protected void onDraw(Canvas c){if(progress>=0){fill.setColor(0xffbdbdbd);c.drawRect(0,0,getWidth()*Math.min(progress,100)/100f,getHeight(),fill);}super.onDraw(c);}
    }
}
