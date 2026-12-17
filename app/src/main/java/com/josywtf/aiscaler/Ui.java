package com.josywtf.aiscaler;
import android.content.*;
import android.animation.*;
import android.view.animation.PathInterpolator;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int BG=0xff101010, CARD=0xff202020, INNER=0xff2a2a2a, ACCENT=0xffffffff, PRIMARY=0xffeeeeee, TEXT=0xfff5f5f5, MUTED=0xffb5b5b5, LINE=0xff414141;
    static final int ACTIVE_TEXT=0xff171717;
    static final PathInterpolator EASE=new PathInterpolator(.2f,.75f,.2f,1f);
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable bg(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static GradientDrawable outlined(Context c,int color,int radius){GradientDrawable d=bg(c,color,radius);d.setStroke(dp(c,1),LINE);return d;}
    static GradientDrawable pageBackground(Context c){return new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff232323,BG,0xff171717});}
    static GradientDrawable glass(Context c,boolean active,int radius){
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,active?new int[]{0xffffffff,PRIMARY}:new int[]{0xff303030,0xff222222});
        d.setCornerRadius(dp(c,radius));d.setStroke(dp(c,1),active?0xffdddddd:0xff484848);return d;
    }
    static GradientDrawable panel(Context c){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xf52c2c2c,0xf51a1a1a});d.setCornerRadius(dp(c,30));d.setStroke(dp(c,1),0xff4a4a4a);return d;}
    static GradientDrawable gradient(Context c,int radius){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff353535,0xff252525,0xff202020});d.setCornerRadius(dp(c,radius));return d;}
    static LinearLayout col(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    static void pad(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static LinearLayout card(LinearLayout parent,int padding){Context c=parent.getContext();LinearLayout l=col(c);l.setBackground(glass(c,false,26));pad(l,padding);l.setElevation(dp(c,3));parent.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;}
    static TextView text(Context c,String s,int sp,int color){TextView t=new TextView(c);t.setText(s);t.setTextSize(sp);t.setTextColor(color);t.setIncludeFontPadding(false);t.setLineSpacing(dp(c,2),1f);return t;}
    static TextView heading(Context c,String s,int sp){TextView t=text(c,s,sp,TEXT);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    static void space(LinearLayout l,int n){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,dp(l.getContext(),n)));}
    static void horizontalSpace(LinearLayout l,int n){l.addView(new View(l.getContext()),new LinearLayout.LayoutParams(dp(l.getContext(),n),1));}
    static void section(LinearLayout l,String title){TextView t=heading(l.getContext(),title,15);t.setTextColor(MUTED);l.addView(t);space(l,10);}
    static void styleButton(TextView t,boolean selected){Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:TEXT);t.setBackground(new RippleDrawable(ColorStateList.valueOf(selected?0x22000000:0x33ffffff),glass(c,selected,30),null));}
    static void styleTab(TextView t,boolean selected){Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:MUTED);t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),selected?glass(c,true,26):bg(c,0x00000000,26),bg(c,0xffffffff,26)));t.setSelected(selected);}
    static void segmentLabel(TextView t,boolean selected){
        Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:MUTED);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff),bg(c,0x00000000,26),bg(c,0xffffffff,26)));t.setSelected(selected);
    }
    static void pressMotion(View v){
        StateListAnimator states=new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_enabled,android.R.attr.state_pressed},scale(v,.95f,90));
        states.addState(new int[]{},scale(v,1f,180));
        v.setStateListAnimator(states);
    }
    private static Animator scale(View v,float value,long duration){
        AnimatorSet set=new AnimatorSet();set.playTogether(ObjectAnimator.ofFloat(v,View.SCALE_X,value),ObjectAnimator.ofFloat(v,View.SCALE_Y,value));set.setDuration(duration);set.setInterpolator(EASE);return set;
    }
    static TextView button(Context c,String s,boolean primary,Runnable action){TextView t=heading(c,s,15);t.setGravity(Gravity.CENTER);styleButton(t,primary);t.setPadding(dp(c,12),dp(c,12),dp(c,12),dp(c,12));t.setMinHeight(dp(c,50));t.setClickable(true);t.setFocusable(true);t.setOnClickListener(v->action.run());pressMotion(t);return t;}
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("settings",Context.MODE_PRIVATE);}
    static void slider(LinearLayout l,String title,String key,int def,int max,String suffix){slider(l,title,key,def,0,max,suffix);}
    static void slider(LinearLayout l,String title,String key,int def,int min,int max,String suffix){
        Context c=l.getContext();SharedPreferences p=prefs(c);
        LinearLayout row=row(c);TextView label=text(c,title,14,TEXT), value=heading(c,"",14);value.setTextColor(ACCENT);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));row.addView(value);l.addView(row);
        SeekBar bar=new SeekBar(c);bar.setMin(min);bar.setMax(max);bar.setProgress(ImageQuality.clamp(p.getInt(key,def),min,max));
        GradientDrawable track=bg(c,0xff151515,6);GradientDrawable progress=bg(c,ACCENT,6);
        LayerDrawable layers=new LayerDrawable(new Drawable[]{track,new ClipDrawable(progress,Gravity.LEFT,ClipDrawable.HORIZONTAL)});
        layers.setId(0,android.R.id.background);layers.setId(1,android.R.id.progress);
        for(int j=0;j<2;j++){layers.setLayerHeight(j,dp(c,6));layers.setLayerGravity(j,Gravity.FILL_HORIZONTAL|Gravity.CENTER_VERTICAL);}
        bar.setProgressDrawable(layers);GradientDrawable thumb=bg(c,0xfff5f5f5,14);thumb.setSize(dp(c,24),dp(c,16));thumb.setStroke(dp(c,1),0xffcccccc);bar.setThumb(thumb);bar.setThumbOffset(dp(c,12));bar.setSplitTrack(false);
        bar.setPadding(dp(c,12),0,dp(c,12),0);bar.setContentDescription(title);l.addView(bar,new LinearLayout.LayoutParams(-1,dp(c,44)));
        boolean stepped="qualityLevel".equals(key);
        if(stepped){bar.setKeyProgressIncrement(1);GradientDrawable tick=bg(c,MUTED,3);tick.setSize(dp(c,4),dp(c,4));bar.setTickMark(tick);}
        value.setText(stepped?ImageQuality.levelLabel(bar.getProgress()):bar.getProgress()+suffix);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int v,boolean user){value.setText(stepped?ImageQuality.levelLabel(v):v+suffix);if(user)p.edit().putInt(key,v).apply();}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed)){int v=ImageQuality.clamp(settings.getInt(key,def),min,max);if(bar.getProgress()!=v)bar.setProgress(v);}};
        bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);bar.setProgress(ImageQuality.clamp(p.getInt(key,def),min,max));}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});
    }
    static void stretch(LinearLayout l){switchSetting(l,"Растянуть на весь экран","stretch");}
    static void switchSetting(LinearLayout l,String label,String key){
        Context c=l.getContext();SharedPreferences p=prefs(c);Switch toggle=new Switch(c);toggle.setText(label);toggle.setTextColor(TEXT);toggle.setTextSize(14);toggle.setMinHeight(dp(c,44));toggle.setSwitchMinWidth(dp(c,44));toggle.setSwitchPadding(dp(c,8));toggle.setShowText(false);toggle.setSplitTrack(false);
        GradientDrawable thumb=bg(c,0xfff5f5f5,20);thumb.setSize(dp(c,22),dp(c,22));toggle.setThumbDrawable(thumb);
        StateListDrawable tracks=new StateListDrawable();GradientDrawable on=bg(c,0xff858585,20),off=bg(c,0xff151515,20);on.setSize(dp(c,46),dp(c,26));off.setSize(dp(c,46),dp(c,26));tracks.addState(new int[]{android.R.attr.state_checked},on);tracks.addState(new int[]{},off);toggle.setTrackDrawable(tracks);
        boolean def="stretch".equals(key);toggle.setChecked(p.getBoolean(key,def));toggle.setOnCheckedChangeListener((b,v)->{if(p.getBoolean(key,def)!=v)p.edit().putBoolean(key,v).apply();});l.addView(toggle);
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed))toggle.setChecked(settings.getBoolean(key,def));};
        toggle.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);toggle.setChecked(p.getBoolean(key,def));}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});
    }
    static void line(LinearLayout l){View v=new View(l.getContext());v.setBackgroundColor(LINE);l.addView(v,new LinearLayout.LayoutParams(-1,dp(l.getContext(),1)));}
    static void options(LinearLayout l,String title,String key,int def,int[] values,String[] names){
        Context c=l.getContext();SharedPreferences p=prefs(c);l.addView(heading(c,title,14));space(l,8);
        LiquidSegments row=new LiquidSegments(c);TextView[] buttons=new TextView[values.length];
        Runnable sync=()->{int chosen=p.getInt(key,def);View selected=null;for(int i=0;i<values.length;i++)if(buttons[i]!=null){boolean active=chosen==values[i];segmentLabel(buttons[i],active);if(active)selected=buttons[i];}row.select(selected,true);};
        for(int i=0;i<values.length;i++){final int value=values[i];TextView button=button(c,names[i],false,()->{if("frameMode".equals(key)&&value>0&&!LosslessFile.present(c)){Toast.makeText(c,"Добавьте Lossless.dll в настройках AIScaler",Toast.LENGTH_LONG).show();return;}p.edit().putInt(key,value).apply();sync.run();});button.setTextSize(13);button.setMinHeight(dp(c,38));button.setPadding(dp(c,4),dp(c,8),dp(c,4),dp(c,8));buttons[i]=button;if(i>0)horizontalSpace(row,3);row.addView(button,new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(row);SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed))sync.run();};
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);sync.run();}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});sync.run();
    }
    static void generation(LinearLayout l){
        l.addView(text(l.getContext(),"LSFG 3.1 • Vulkan. Требуется Lossless.dll.",12,MUTED));space(l,8);
        options(l,"Множитель FPS","frameMode",0,new int[]{0,2,3,4},new String[]{"Выкл.","×2","×3","×4"});space(l,10);
        options(l,"Фиксированная цель","frameMode",0,new int[]{60,120},new String[]{"60 FPS","120 FPS"});space(l,8);
        switchSetting(l,"Статистика FPS","fpsHud");
    }
    static void filters(LinearLayout l){
        slider(l,"Качество","qualityLevel",0,ImageQuality.MIN,ImageQuality.MAX,"");
        Context c=l.getContext();LinearLayout labels=row(c);labels.setPadding(dp(c,0),0,dp(c,0),0);
        for(int i=0;i<=5;i++){TextView label=text(c,ImageQuality.levelLabel(i),11,MUTED);label.setGravity(Gravity.CENTER);labels.addView(label,new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(labels);space(l,10);slider(l,"Насыщенность","sat",100,200,"%");
    }
    static void reset(Context c){prefs(c).edit().remove("scaleMode").putBoolean("stretch",true).putInt("frameMode",0).remove("frameMultiplier").remove("frameTarget").putBoolean("fpsHud",false).putInt("qualityLevel",0).remove("quality").putInt("sat",100).remove("sharp").remove("contrast").apply();}
}
