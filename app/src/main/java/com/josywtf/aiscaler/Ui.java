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
    static final int BG=0xff101010, CARD=0xff1d1d1d, INNER=0xff303030, ACCENT=0xffe6e6e6, PRIMARY=0xff414141, TEXT=0xfff5f5f5, MUTED=0xffb5b5b5, LINE=0xff414141;
    static final int ACTIVE_TEXT=TEXT;
    static final PathInterpolator EASE=new PathInterpolator(.2f,.75f,.2f,1f);
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable bg(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static GradientDrawable outlined(Context c,int color,int radius){GradientDrawable d=bg(c,color,radius);d.setStroke(dp(c,1),LINE);return d;}
    static GradientDrawable pageBackground(Context c){return new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{BG,BG});}
    static GradientDrawable glass(Context c,boolean active,int radius){return bg(c,active?PRIMARY:CARD,0);}
    static GradientDrawable panel(Context c){return bg(c,BG,0);}
    static GradientDrawable gradient(Context c,int radius){return bg(c,CARD,0);}
    static LinearLayout col(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    static void pad(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static LinearLayout card(LinearLayout parent,int padding){Context c=parent.getContext();LinearLayout l=col(c);l.setBackground(glass(c,false,26));pad(l,padding);l.setElevation(0);parent.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;}
    static TextView text(Context c,String s,int sp,int color){TextView t=new TextView(c);t.setText(s);t.setTextSize(sp);t.setTextColor(color);t.setIncludeFontPadding(false);t.setLineSpacing(dp(c,2),1f);return t;}
    static TextView heading(Context c,String s,int sp){TextView t=text(c,s,sp,TEXT);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    static void space(LinearLayout l,int n){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,dp(l.getContext(),n)));}
    static void horizontalSpace(LinearLayout l,int n){l.addView(new View(l.getContext()),new LinearLayout.LayoutParams(dp(l.getContext(),n),1));}
    static void section(LinearLayout l,String title){TextView t=heading(l.getContext(),title,15);t.setTextColor(MUTED);l.addView(t);space(l,10);}
    static void styleButton(TextView t,boolean selected){Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:TEXT);t.setBackground(new RippleDrawable(ColorStateList.valueOf(selected?0x22000000:0x33ffffff),glass(c,selected,30),null));}
    static void styleDanger(TextView t){
        Context c=t.getContext();GradientDrawable d=bg(c,0xff803333,0);
        t.setTextColor(0xffffffff);t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),d,null));
    }
    static void styleTab(TextView t,boolean selected){Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:MUTED);t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),selected?glass(c,true,26):bg(c,0x00000000,0),bg(c,0xffffffff,0)));t.setSelected(selected);}
    static void segmentLabel(TextView t,boolean selected){
        Context c=t.getContext();t.setTextColor(selected?ACTIVE_TEXT:MUTED);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff),bg(c,0x00000000,0),bg(c,0xffffffff,0)));t.setSelected(selected);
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
        styleSlider(c,bar);
        bar.setPadding(dp(c,12),0,dp(c,12),0);bar.setContentDescription(title);l.addView(bar,new LinearLayout.LayoutParams(-1,dp(c,44)));
        boolean stepped="qualityLevel".equals(key);
        if(stepped)bar.setKeyProgressIncrement(1);
        value.setText(stepped?ImageQuality.levelLabel(bar.getProgress()):bar.getProgress()+suffix);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            final boolean defer=FrameGeneration.MOTION_SCALE_KEY.equals(key);boolean dragging;
            public void onProgressChanged(SeekBar b,int v,boolean user){value.setText(stepped?ImageQuality.levelLabel(v):v+suffix);if(user&&(!defer||!dragging))p.edit().putInt(key,v).apply();}
            public void onStartTrackingTouch(SeekBar b){dragging=true;}
            public void onStopTrackingTouch(SeekBar b){dragging=false;if(defer)p.edit().putInt(key,b.getProgress()).apply();}
        });
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed)){int v=ImageQuality.clamp(settings.getInt(key,def),min,max);if(bar.getProgress()!=v)bar.setProgress(v);}};
        bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);bar.setProgress(ImageQuality.clamp(p.getInt(key,def),min,max));}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});
    }
    private static void styleSlider(Context c,SeekBar bar){
        GradientDrawable track=bg(c,INNER,2);GradientDrawable progress=bg(c,ACCENT,2);
        LayerDrawable layers=new LayerDrawable(new Drawable[]{track,new ClipDrawable(progress,Gravity.LEFT,ClipDrawable.HORIZONTAL)});
        layers.setId(0,android.R.id.background);layers.setId(1,android.R.id.progress);
        for(int j=0;j<2;j++){layers.setLayerHeight(j,dp(c,6));layers.setLayerGravity(j,Gravity.FILL_HORIZONTAL|Gravity.CENTER_VERTICAL);}
        bar.setProgressDrawable(layers);GradientDrawable thumb=bg(c,CARD,3);thumb.setSize(dp(c,20),dp(c,20));thumb.setStroke(dp(c,2),ACCENT);bar.setThumb(thumb);bar.setThumbOffset(dp(c,10));bar.setSplitTrack(false);
    }
    static void stretch(LinearLayout l){switchSetting(l,"На весь экран","stretch");}
    static Switch switchSetting(LinearLayout l,String label,String key){
        Context c=l.getContext();SharedPreferences p=prefs(c);Switch toggle=new Switch(c);toggle.setText(label);toggle.setTextColor(TEXT);toggle.setTextSize(16);toggle.setMinHeight(dp(c,44));toggle.setSwitchMinWidth(dp(c,44));toggle.setSwitchPadding(dp(c,8));toggle.setShowText(false);toggle.setSplitTrack(false);
        GradientDrawable thumb=bg(c,TEXT,3);thumb.setSize(dp(c,22),dp(c,22));toggle.setThumbDrawable(thumb);
        StateListDrawable tracks=new StateListDrawable();GradientDrawable on=bg(c,0xff747474,4),off=outlined(c,INNER,4);on.setSize(dp(c,46),dp(c,26));off.setSize(dp(c,46),dp(c,26));tracks.addState(new int[]{android.R.attr.state_checked},on);tracks.addState(new int[]{},off);toggle.setTrackDrawable(tracks);
        boolean def="stretch".equals(key),fg="frameMode".equals(key);java.util.function.BooleanSupplier checked=()->fg?FrameGeneration.configured(p):ImageQuality.SATURATION_ENABLED.equals(key)?ImageQuality.saturationEnabled(p):p.getBoolean(key,def||StatsOptions.defaultEnabled(key));java.util.function.BooleanSupplier blocked=()->fg?!LosslessFile.ready(p):ImageQuality.SATURATION_ENABLED.equals(key)&&PostProcess.normalize(p.getInt(PostProcess.KEY,0))!=0;
        Runnable sync=()->{boolean locked=blocked.getAsBoolean();toggle.setEnabled(!locked);toggle.setAlpha(locked?.45f:1f);toggle.setChecked(checked.getAsBoolean());toggle.setTextColor(toggle.isChecked()?TEXT:MUTED);};
        toggle.setOnCheckedChangeListener((b,v)->{if(v&&blocked.getAsBoolean()){toggle.setChecked(false);return;}toggle.setTextColor(v?TEXT:MUTED);if(checked.getAsBoolean()!=v){if(fg)p.edit().putInt(key,v?60:0).apply();else p.edit().putBoolean(key,v).apply();}});l.addView(toggle);
        observe(toggle,p,sync,key,ImageQuality.SATURATION_ENABLED,PostProcess.KEY,LosslessFile.STATUS_KEY);return toggle;
    }
    static void line(LinearLayout l){View v=new View(l.getContext());v.setBackgroundColor(LINE);l.addView(v,new LinearLayout.LayoutParams(-1,dp(l.getContext(),1)));}
    static void options(LinearLayout l,String title,String key,int def,int[] values,String[] names){
        Context c=l.getContext();SharedPreferences p=prefs(c);l.addView(heading(c,title,14));space(l,8);
        LiquidSegments row=new LiquidSegments(c);TextView[] buttons=new TextView[values.length];
        Runnable sync=()->{int chosen=p.getInt(key,def);if(UpscaleGeometry.CAPTURE_KEY.equals(key))chosen=UpscaleGeometry.normalize(chosen);View selected=null;for(int i=0;i<values.length;i++)if(buttons[i]!=null){boolean active=chosen==values[i];segmentLabel(buttons[i],active);if(active)selected=buttons[i];}row.select(selected,true);};
        for(int i=0;i<values.length;i++){final int value=values[i];TextView button=button(c,names[i],false,()->{p.edit().putInt(key,value).apply();sync.run();});button.setTextSize(13);button.setMinHeight(dp(c,38));button.setPadding(dp(c,4),dp(c,8),dp(c,4),dp(c,8));buttons[i]=button;if(i>0)horizontalSpace(row,3);row.addView(button,new LinearLayout.LayoutParams(0,-2,1));}
        l.addView(row);SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,changed)->{if(key.equals(changed))sync.run();};
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);sync.run();}public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);}});sync.run();
    }
    // Single selection, applied immediately without rebuilding the render pipeline.
    static void postProcessing(LinearLayout parent){
        Context c=parent.getContext();SharedPreferences p=prefs(c);
        TextView[] rows=new TextView[PostProcess.NAMES.length];
        Runnable sync=()->{int selected=PostProcess.normalize(p.getInt(PostProcess.KEY,0));
            for(int i=0;i<rows.length;i++)if(rows[i]!=null){boolean on=i==selected;
                rows[i].setText((on?"●  ":"○  ")+PostProcess.NAMES[i]);
                rows[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),bg(c,on?PRIMARY:CARD,0),null));
                rows[i].setSelected(on);}};
        for(int i=0;i<rows.length;i++){final int id=i;TextView t=heading(c,PostProcess.NAMES[i],15);rows[i]=t;
            t.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));t.setMinHeight(dp(c,44));t.setGravity(Gravity.CENTER_VERTICAL);t.setFocusable(true);
            t.setContentDescription(PostProcess.NAMES[i]+". "+PostProcess.DETAILS[i]);t.setOnClickListener(v->{int old=PostProcess.normalize(p.getInt(PostProcess.KEY,0));SharedPreferences.Editor edit=p.edit().putInt(PostProcess.KEY,id);if(id!=0){edit.putBoolean(ImageQuality.SATURATION_ENABLED,false);if(old==0)Toast.makeText(c,"Шейдер использует свою цветокоррекцию. Насыщенность отключена.",Toast.LENGTH_LONG).show();}edit.apply();});
            parent.addView(t,new LinearLayout.LayoutParams(-1,-2));space(parent,4);}
        observe(parent,p,sync,PostProcess.KEY);
    }
    static void generation(LinearLayout l){
        Context c=l.getContext();SharedPreferences p=prefs(c);
        switchSetting(l,"Генерация кадров (LSFG)","frameMode");
        TextView state=text(c,"",12,MUTED);l.addView(state);
        observe(state,p,()->state.setText(LosslessFile.ready(p)?"Кэш готов":"Добавьте Lossless.dll"),LosslessFile.STATUS_KEY);
        space(l,12);
        options(l,"Точность генерации",FrameGeneration.MOTION_SCALE_KEY,FrameGeneration.DEFAULT_MOTION_SCALE,new int[]{25,50,75,100},new String[]{"25%","50%","75%","100%"});
        l.addView(text(c,"75% — рекомендуется",12,MUTED));
        l.addView(text(c,"После перезапуска игры",12,MUTED));
        l.addView(text(c,"До 60 FPS",12,MUTED));
    }
    static void captureSettings(LinearLayout l){
        options(l,"Захват (после перезапуска игры)",CapturePolicy.KEY,CapturePolicy.DEFAULT,new int[]{0,1,2},new String[]{"Совместимый","RGBA async","Быстрый GPU"});
    }
    static void statistics(LinearLayout l){
        Context c=l.getContext();SharedPreferences p=prefs(c);
        switchSetting(l,"Статистика","fpsHud");
        LinearLayout detail=col(c);l.addView(detail,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<StatsOptions.KEYS.length;i++)switchSetting(detail,StatsOptions.LABELS[i],StatsOptions.KEYS[i]);
        observe(detail,p,()->detail.setVisibility(p.getBoolean("fpsHud",false)?View.VISIBLE:View.GONE),"fpsHud");
    }
    // Floating menu lives in the existing overlay root, not in the scrolling page.
    // No extra WindowManager token, no layout shift, and only one menu at a time.
    private static final class DropdownLayer extends FrameLayout {
        DropdownLayer(Context c){super(c);}
    }
    static boolean dismissDropdown(View root){
        if(!(root instanceof FrameLayout))return false;
        FrameLayout host=(FrameLayout)root;
        for(int i=host.getChildCount()-1;i>=0;i--){
            if(host.getChildAt(i) instanceof DropdownLayer){host.removeViewAt(i);return true;}
        }
        return false;
    }
    private static void showDropdown(TextView anchor,int[] values,String[] names,int chosen,java.util.function.IntConsumer select){
        View root=anchor.getRootView();
        if(!(root instanceof FrameLayout)||!anchor.isAttachedToWindow())return;
        FrameLayout host=(FrameLayout)root;
        dismissDropdown(host);
        Context c=anchor.getContext();
        int[] a=new int[2],r=new int[2];anchor.getLocationOnScreen(a);host.getLocationOnScreen(r);
        int x=a[0]-r[0],y=a[1]-r[1],rowHeight=dp(c,40),gap=dp(c,4);
        int left=0,top=0,right=host.getWidth(),bottom=host.getHeight();
        WindowInsets insets=host.getRootWindowInsets();
        if(insets!=null){
            if(android.os.Build.VERSION.SDK_INT>=30){
                android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                left=safe.left;top=safe.top;right-=safe.right;bottom-=safe.bottom;
            }else{
                left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();
                right-=insets.getSystemWindowInsetRight();bottom-=insets.getSystemWindowInsetBottom();
            }
        }
        int width=Math.min(anchor.getWidth(),right-left),wanted=rowHeight*values.length;
        int below=Math.max(0,bottom-y-anchor.getHeight()-gap),above=Math.max(0,y-top-gap);
        boolean down=below>=wanted||below>=above;
        int height=Math.min(wanted,down?below:above);
        if(width<=0||height<=0)return;
        DropdownLayer layer=new DropdownLayer(c);
        layer.setOnClickListener(v->dismissDropdown(host));
        ScrollView popup=new ScrollView(c);popup.setFillViewport(false);popup.setVerticalScrollBarEnabled(false);
        popup.setBackground(bg(c,CARD,0));popup.setElevation(dp(c,8));popup.setClickable(true);
        LinearLayout items=col(c);popup.addView(items,new ScrollView.LayoutParams(-1,-2));
        for(int i=0;i<values.length;i++){
            final int value=values[i];TextView item=heading(c,names[i],13);
            item.setGravity(Gravity.CENTER);item.setSingleLine(true);item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            styleButton(item,value==chosen);item.setSelected(value==chosen);item.setFocusable(true);
            item.setOnClickListener(v->{dismissDropdown(host);select.accept(value);});
            items.addView(item,new LinearLayout.LayoutParams(-1,rowHeight));
        }
        FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.LEFT);
        pos.leftMargin=Math.max(left,Math.min(x,right-width));
        pos.topMargin=down?y+anchor.getHeight()+gap:y-gap-height;
        layer.addView(popup,pos);host.addView(layer,new FrameLayout.LayoutParams(-1,-1));
        if(height<wanted){int index=0;for(int i=0;i<values.length;i++)if(values[i]==chosen)index=i;
            final int scrollY=Math.max(0,index*rowHeight-(height-rowHeight)/2);popup.post(()->popup.scrollTo(0,scrollY));}
    }
    private static void dropdown(LinearLayout header,String label,String key,int def,int[] values,String[] names,int selectorWidth,boolean capture){
        Context c=header.getContext();SharedPreferences p=prefs(c);
        TextView anchor=heading(c,"",12);anchor.setGravity(Gravity.CENTER);
        anchor.setSingleLine(true);anchor.setEllipsize(android.text.TextUtils.TruncateAt.END);
        anchor.setPadding(dp(c,6),0,dp(c,6),0);
        anchor.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),bg(c,INNER,0),null));
        anchor.setFocusable(true);header.addView(anchor,new LinearLayout.LayoutParams(selectorWidth,dp(c,40)));
        java.util.function.IntSupplier selection=()->capture?UpscaleGeometry.normalize(p.getInt(key,def)):ImageQuality.qualityMode(p);
        Runnable sync=()->{int chosen=selection.getAsInt();for(int i=0;i<values.length;i++)if(chosen==values[i]){
            anchor.setText(names[i]);anchor.setContentDescription(label+": "+names[i]+(capture?". После перезапуска игры":""));break;}};
        anchor.setOnClickListener(v->showDropdown(anchor,values,names,selection.getAsInt(),value->{p.edit().putInt(key,value).apply();sync.run();}));
        observe(anchor,p,sync,key);
    }
    static void captureResolution(LinearLayout header,int buttonWidth){
        dropdown(header,"Разрешение захвата",UpscaleGeometry.CAPTURE_KEY,UpscaleGeometry.SOURCE_RESOLUTION,new int[]{360,480,540,600,720,1080},new String[]{"360","480","540","600","720","1080"},buttonWidth,true);
    }
    static void filters(LinearLayout l){
        steppedFilter(l,"Качество",null,"qualityLevel",false);
        steppedFilter(l,"Насыщенность",ImageQuality.SATURATION_ENABLED,"sat",true);
    }
    // Quality: one 0–100% slider backed by the selected algorithm only. Saturation keeps its five levels.
    private static void steppedFilter(LinearLayout parent,String title,String enabled,String key,boolean saturation){
        Context c=parent.getContext();SharedPreferences p=prefs(c);
        final Switch toggle=saturation?switchSetting(parent,title,enabled):null;
        if(!saturation){
            LinearLayout header=row(c);parent.addView(header);
            header.addView(heading(c,title,16),new LinearLayout.LayoutParams(0,-2,1));horizontalSpace(header,8);
            dropdown(header,"Алгоритм качества",ImageQuality.QUALITY_MODE,AIQuality.NORMAL,new int[]{AIQuality.NORMAL,AIQuality.FSR1},new String[]{"Обычное","FSR1"},dp(c,94),false);
        }
        LinearLayout detail=saturation?expandable(parent):parent,row=row(c);
        SeekBar bar=new SeekBar(c);bar.setMin(saturation?1:AIQuality.OFF);bar.setMax(saturation?AIQuality.MAX:AIQuality.PERCENT_MAX);bar.setKeyProgressIncrement(1);styleSlider(c,bar);
        if(!saturation){GradientDrawable thumb=bg(c,0xff080808,12);thumb.setShape(GradientDrawable.OVAL);thumb.setSize(dp(c,22),dp(c,22));thumb.setStroke(dp(c,1),LINE);bar.setThumb(thumb);bar.setThumbOffset(dp(c,11));}
        bar.setPadding(dp(c,12),0,dp(c,12),0);bar.setContentDescription(title);
        TextView value=heading(c,"",14);value.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        row.addView(bar,new LinearLayout.LayoutParams(0,-1,1));
        row.addView(value,new LinearLayout.LayoutParams(dp(c,saturation?28:48),-1));
        detail.addView(row,new LinearLayout.LayoutParams(-1,dp(c,40)));
        Runnable sync=()->{int level=saturation?ImageQuality.saturationLevel(p):ImageQuality.qualityLevel(p);
            if(bar.getProgress()!=level)bar.setProgress(level);value.setText(level+(saturation?"":"%"));
            if(saturation){boolean on=ImageQuality.saturationEnabled(p);toggle.setChecked(on);bar.setEnabled(on);reveal(detail,on);}
            else bar.setEnabled(true);
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            private int dragMode=-1;
            public void onProgressChanged(SeekBar b,int v,boolean user){
                value.setText(v+(saturation?"":"%"));
                if(!user)return;
                if(saturation){if(ImageQuality.saturationEnabled(p))p.edit().putInt(key,AIQuality.saturationPercent(v)).apply();}
                else{int selected=ImageQuality.qualityMode(p);if(dragMode<0||dragMode==selected)ImageQuality.setQuality(p,selected,v);else sync.run();}
            }
            public void onStartTrackingTouch(SeekBar b){if(!saturation)dragMode=ImageQuality.qualityMode(p);}
            public void onStopTrackingTouch(SeekBar b){dragMode=-1;}
        });
        if(saturation)observe(detail,p,sync,enabled,key,PostProcess.KEY);else observe(row,p,sync,key,ImageQuality.QUALITY_ENABLED,ImageQuality.QUALITY_MODE,AIQuality.NORMAL_KEY,AIQuality.FSR1_KEY);
    }
    private static LinearLayout expandable(LinearLayout parent){
        LinearLayout detail=col(parent.getContext());detail.setClipChildren(true);detail.setClipToPadding(true);
        detail.setVisibility(View.GONE);detail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        parent.addView(detail,new LinearLayout.LayoutParams(-1,0));return detail;
    }
    private static void reveal(LinearLayout detail,boolean show){
        if(detail.isSelected()==show)return;
        detail.setSelected(show);ValueAnimator old=(ValueAnimator)detail.getTag();detail.setTag(null);if(old!=null)old.cancel();
        View child=detail.getChildAt(0);int full=child.getLayoutParams().height;
        ViewGroup.LayoutParams lp=detail.getLayoutParams();int start=Math.max(0,lp.height),end=show?full:0;
        detail.setImportantForAccessibility(show?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if(!detail.isAttachedToWindow()||!((View)detail.getParent()).isLaidOut()||!ValueAnimator.areAnimatorsEnabled()||start==end){
            lp.height=end;detail.setLayoutParams(lp);child.setAlpha(show?1f:0f);child.setTranslationY(show?0f:-full);detail.setVisibility(show?View.VISIBLE:View.GONE);return;
        }
        detail.setVisibility(View.VISIBLE);ValueAnimator animator=ValueAnimator.ofInt(start,end);detail.setTag(animator);
        animator.setDuration(170);animator.setInterpolator(EASE);
        animator.addUpdateListener(a->{int h=(Integer)a.getAnimatedValue();lp.height=h;detail.setLayoutParams(lp);child.setTranslationY(h-full);child.setAlpha(h/(float)full);});
        animator.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator a){if(detail.getTag()!=a)return;detail.setTag(null);if(!show)detail.setVisibility(View.GONE);}});
        animator.start();
    }
    static void observe(View view,SharedPreferences p,Runnable sync,String... keys){
        SharedPreferences.OnSharedPreferenceChangeListener observer=(settings,key)->{for(String k:keys)if(k.equals(key)){sync.run();break;}};
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){p.registerOnSharedPreferenceChangeListener(observer);sync.run();}
            public void onViewDetachedFromWindow(View v){p.unregisterOnSharedPreferenceChangeListener(observer);Object tag=v.getTag();if(tag instanceof ValueAnimator)((ValueAnimator)tag).end();}
        });sync.run();
    }
    // Stop polling immediately when this section/panel is detached.
    static void live(TextView t,Runnable refresh){
        Runnable tick=new Runnable(){public void run(){if(!t.isAttachedToWindow())return;refresh.run();t.postDelayed(this,1000);}};
        t.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){t.removeCallbacks(tick);tick.run();}
            public void onViewDetachedFromWindow(View v){t.removeCallbacks(tick);}
        });refresh.run();
    }
    static void reset(Context c){SharedPreferences.Editor editor=prefs(c).edit();for(String key:StatsOptions.KEYS)editor.remove(key);editor.remove(UpscaleGeometry.CAPTURE_KEY).remove("scaleMode").remove(CapturePolicy.KEY).remove(CapturePolicy.SYNTH_KEY).putBoolean("stretch",true).putInt("frameMode",0).putInt(PostProcess.KEY,0).remove("frameMultiplier").remove(FrameGeneration.TARGET_KEY).remove(FrameGeneration.MOTION_SCALE_KEY).remove(FrameGeneration.LIMIT_ENABLED_KEY).remove(FrameGeneration.LIMIT_KEY).remove(ImageQuality.QUALITY_ENABLED).remove(ImageQuality.QUALITY_MODE).remove(AIQuality.NORMAL_KEY).remove(AIQuality.FSR1_KEY).putBoolean("fpsHud",false).putInt("qualityLevel",AIQuality.OFF).remove("quality").putInt("sat",100).putBoolean(ImageQuality.SATURATION_ENABLED,false).remove("sharp").remove("contrast").apply();}
}
