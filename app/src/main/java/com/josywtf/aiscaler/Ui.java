package com.josywtf.aiscaler;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int BG=0xff100d11, CARD=0xff201a20, INNER=0xff2b2229, ACCENT=0xffc76a87, PRIMARY=0xff823449, TEXT=0xfff8eff3, MUTED=0xffc3b0bb, LINE=0xff49343e;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable bg(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static GradientDrawable outlined(Context c,int color,int radius){GradientDrawable d=bg(c,color,radius);d.setStroke(dp(c,1),LINE);return d;}
    static GradientDrawable gradient(Context c,int radius){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff492332,0xff271b25,0xff201a20});d.setCornerRadius(dp(c,radius));return d;}
    static LinearLayout col(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    static void pad(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static LinearLayout card(LinearLayout parent,int padding){Context c=parent.getContext();LinearLayout l=col(c);l.setBackground(bg(c,CARD,26));pad(l,padding);parent.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;}
    static TextView text(Context c,String s,int sp,int color){TextView t=new TextView(c);t.setText(s);t.setTextSize(sp);t.setTextColor(color);t.setIncludeFontPadding(false);t.setLineSpacing(dp(c,2),1f);return t;}
    static TextView heading(Context c,String s,int sp){TextView t=text(c,s,sp,TEXT);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    static void space(LinearLayout l,int n){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,dp(l.getContext(),n)));}
    static void horizontalSpace(LinearLayout l,int n){l.addView(new View(l.getContext()),new LinearLayout.LayoutParams(dp(l.getContext(),n),1));}
    static void section(LinearLayout l,String title){TextView t=heading(l.getContext(),title,15);t.setTextColor(MUTED);l.addView(t);space(l,10);}
    static void styleButton(TextView t,boolean selected){Context c=t.getContext();t.setTextColor(TEXT);t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),bg(c,selected?PRIMARY:INNER,22),null));}
    static TextView button(Context c,String s,boolean primary,Runnable action){TextView t=heading(c,s,15);t.setGravity(Gravity.CENTER);styleButton(t,primary);t.setPadding(dp(c,12),dp(c,12),dp(c,12),dp(c,12));t.setMinHeight(dp(c,50));t.setClickable(true);t.setFocusable(true);t.setOnClickListener(v->action.run());return t;}
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("settings",Context.MODE_PRIVATE);}
    static void slider(LinearLayout l,String title,String key,int def,int max,String suffix){slider(l,title,key,def,0,max,suffix);}
    static void slider(LinearLayout l,String title,String key,int def,int min,int max,String suffix){
        Context c=l.getContext();SharedPreferences p=prefs(c);
        LinearLayout row=row(c);TextView label=text(c,title,14,TEXT), value=heading(c,"",14);value.setTextColor(ACCENT);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));row.addView(value);l.addView(row);
        SeekBar bar=new SeekBar(c);bar.setMin(min);bar.setMax(max);bar.setProgress(ImageQuality.clamp(p.getInt(key,def),min,max));
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        bar.setPadding(dp(c,8),0,dp(c,8),0);bar.setContentDescription(title);l.addView(bar,new LinearLayout.LayoutParams(-1,dp(c,44)));
        boolean stepped="qualityLevel".equals(key);
        if(stepped){bar.setKeyProgressIncrement(1);GradientDrawable tick=bg(c,MUTED,3);tick.setSize(dp(c,4),dp(c,4));bar.setTickMark(tick);}
        value.setText(stepped?ImageQuality.levelLabel(bar.getProgress()):bar.getProgress()+suffix);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int v,boolean user){value.setText(stepped?ImageQuality.levelLabel(v):v+suffix);if(user)p.edit().putInt(key,v).apply();}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed)){int v=ImageQuality.clamp(settings.getInt(key,def),min,max);if(bar.getProgress()!=v)bar.setProgress(v);}};
        bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);bar.setProgress(ImageQuality.clamp(p.getInt(key,def),min,max));}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});
    }
    static void scaling(LinearLayout l){
        Context c=l.getContext();SharedPreferences p=prefs(c);
        l.addView(heading(c,"Апскейлинг",15));space(l,8);
        LinearLayout row=row(c);TextView[] buttons=new TextView[3];String[] labels={"Быстро","Баланс","Качество"};
        TextView description=text(c,"",12,MUTED);
        Runnable sync=()->{int mode=ImageQuality.mode(p);for(int j=0;j<3;j++)if(buttons[j]!=null)styleButton(buttons[j],mode==j);description.setText(ImageQuality.description(mode));};
        for(int j=0;j<3;j++){final int mode=j;buttons[j]=button(c,labels[j],false,()->{p.edit().putInt("scaleMode",mode).apply();sync.run();});
            buttons[j].setTextSize(12);buttons[j].setPadding(dp(c,4),dp(c,10),dp(c,4),dp(c,10));
            if(j>0)horizontalSpace(row,5);row.addView(buttons[j],new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(row);space(l,8);l.addView(description);space(l,8);Switch stretch=new Switch(c);stretch.setText("Растянуть на весь экран");stretch.setTextColor(TEXT);stretch.setTextSize(14);
        stretch.setThumbTintList(ColorStateList.valueOf(ACCENT));stretch.setTrackTintList(ColorStateList.valueOf(LINE));stretch.setChecked(p.getBoolean("stretch",false));stretch.setMinHeight(dp(c,44));
        stretch.setOnCheckedChangeListener((b,v)->{if(p.getBoolean("stretch",false)!=v)p.edit().putBoolean("stretch",v).apply();});l.addView(stretch);
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,key)->{if("scaleMode".equals(key))sync.run();if("stretch".equals(key))stretch.setChecked(settings.getBoolean("stretch",false));};
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);sync.run();stretch.setChecked(p.getBoolean("stretch",false));}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});
        sync.run();space(l,8);
    }
    static void filters(LinearLayout l){
        slider(l,"Качество","qualityLevel",0,ImageQuality.MIN,ImageQuality.MAX,"");
        Context c=l.getContext();LinearLayout labels=row(c);labels.setPadding(dp(c,8),0,dp(c,8),0);
        for(int i=0;i<=5;i++){TextView label=text(c,ImageQuality.levelLabel(i),11,MUTED);label.setGravity(Gravity.CENTER);labels.addView(label,new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(labels);space(l,10);slider(l,"Насыщенность","sat",100,200,"%");
    }
    static void reset(Context c){prefs(c).edit().putInt("scaleMode",1).putBoolean("stretch",false).putInt("qualityLevel",0).remove("quality").putInt("sat",100).remove("sharp").remove("contrast").apply();}
}
