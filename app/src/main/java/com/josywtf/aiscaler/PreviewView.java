package com.josywtf.aiscaler;
import android.content.*;
import android.graphics.*;
import android.os.Build;
import android.view.View;

final class PreviewView extends View {
    private final Bitmap sample;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    PreviewView(Context c){super(c);sample=Bitmap.createBitmap(320,144,Bitmap.Config.ARGB_8888);Canvas cv=new Canvas(sample);
        Paint q=new Paint(Paint.ANTI_ALIAS_FLAG);q.setShader(new LinearGradient(0,0,320,144,0xff264b6c,0xffd5a267,Shader.TileMode.CLAMP));cv.drawPaint(q);q.setShader(null);
        q.setColor(0xffefd7a0);cv.drawCircle(245,39,23,q);
        for(int i=0;i<3;i++){q.setColor(new int[]{0xff576e72,0xff344f53,0xff182e2a}[i]);Path path=new Path();path.moveTo(0,144);path.lineTo(0,75+i*15);for(int x=0;x<=320;x+=20)path.lineTo(x,65+i*20+(float)Math.sin(x*.05+i)*22);path.lineTo(320,144);path.close();cv.drawPath(path,q);}
        q.setColor(0xffe6f6c6);q.setStrokeWidth(1);for(int i=0;i<14;i++){float x=8+i*12;cv.drawLine(x,144,x+18,108,q);}
        q.setColor(0xfff3f5e5);q.setTextSize(13);cv.drawText("AIS / TEST PATTERN",12,21,q);
        setBackground(Ui.bg(c,Ui.CARD,16));setClipToOutline(true);
    }
    @Override protected void onDraw(Canvas c){super.onDraw(c);c.drawBitmap(sample,null,new Rect(0,0,getWidth(),getHeight()),p);}
    void refresh(){if(Build.VERSION.SDK_INT>=33)Api33.apply(this);invalidate();}
    private static class Api33 {
        static void apply(PreviewView v){
            SharedPreferences p=Ui.prefs(v.getContext());
            RuntimeShader shader=new RuntimeShader("uniform shader image; uniform float sharp; uniform float sat; uniform float contrast; half4 main(float2 p){half4 c=image.eval(p); half3 b=(image.eval(p+float2(2,0)).rgb+image.eval(p-float2(2,0)).rgb+image.eval(p+float2(0,2)).rgb+image.eval(p-float2(0,2)).rgb)*0.25; float3 rgb=c.rgb+(c.rgb-b)*sharp; float y=dot(rgb,float3(0.2126,0.7152,0.0722)); rgb=mix(float3(y),rgb,sat); rgb=(rgb-0.5)*contrast+0.5; return half4(clamp(rgb,0.0,1.0),c.a);}");
            shader.setFloatUniform("sharp",p.getInt("sharp",30)/100f);shader.setFloatUniform("sat",p.getInt("sat",100)/100f);shader.setFloatUniform("contrast",p.getInt("contrast",100)/100f);
            v.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"image"));
        }
    }
}
