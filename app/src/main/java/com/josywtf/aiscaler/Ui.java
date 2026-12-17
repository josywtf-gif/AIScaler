package com.josywtf.aiscaler;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int BG=0xff101210, CARD=0xff202620, ACCENT=0xffb8f56a, TEXT=0xfff0f3ef, MUTED=0xffa4afa4;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable bg(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static LinearLayout col(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static TextView text(Context c,String s,int sp,int color){TextView t=new TextView(c);t.setText(s);t.setTextSize(sp);t.setTextColor(color);return t;}
    static TextView heading(Context c,String s,int sp){TextView t=text(c,s,sp,TEXT);t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    static void space(LinearLayout l,int n){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,dp(l.getContext(),n)));}
    static TextView button(Context c,String s,boolean primary,Runnable action){TextView t=heading(c,s,15);t.setGravity(Gravity.CENTER);t.setTextColor(primary?BG:TEXT);t.setBackground(bg(c,primary?ACCENT:CARD,16));t.setPadding(dp(c,12),dp(c,14),dp(c,12),dp(c,14));t.setClickable(true);t.setFocusable(true);t.setOnClickListener(v->action.run());return t;}
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("settings",Context.MODE_PRIVATE);}
    static void slider(LinearLayout l,String title,String key,int def,int max,String suffix){
        Context c=l.getContext();SharedPreferences p=prefs(c);TextView label=text(c,"",14,TEXT);l.addView(label);
        SeekBar bar=new SeekBar(c);bar.setMax(max);bar.setProgress(p.getInt(key,def));bar.setProgressTintList(ColorStateList.valueOf(ACCENT));bar.setThumbTintList(ColorStateList.valueOf(ACCENT));l.addView(bar);
        label.setText(title+"   "+bar.getProgress()+suffix);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int v,boolean user){label.setText(title+"   "+v+suffix);if(user)p.edit().putInt(key,v).apply();}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
    }
    static void filters(LinearLayout l){slider(l,"Резкость","sharp",30,100,"%");slider(l,"Насыщенность","sat",100,200,"%");slider(l,"Контраст","contrast",100,200,"%");}
}
