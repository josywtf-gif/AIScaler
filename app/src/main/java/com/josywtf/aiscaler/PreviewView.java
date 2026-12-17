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
            RuntimeShader shader=new RuntimeShader("uniform shader image; uniform float quality; uniform float sat; uniform float mode; half4 main(float2 p){half4 c=image.eval(p); float3 luma=float3(0.2126,0.7152,0.0722); float y=dot(c.rgb,luma); float a=dot(image.eval(p+float2(2,0)).rgb,luma); float b=dot(image.eval(p-float2(2,0)).rgb,luma); float t=dot(image.eval(p+float2(0,2)).rgb,luma); float d=dot(image.eval(p-float2(0,2)).rgb,luma); float span=max(y,max(max(a,b),max(t,d)))-min(y,min(min(a,b),min(t,d))); float wx=(abs(t-d)+0.025)/(abs(a-b)+abs(t-d)+0.05); float blur=mode<0.5?(a+b)*0.5:mode<1.5?mix((t+d)*0.5,(a+b)*0.5,wx):(a+b+t+d)*0.25; float gain=mode<0.5?0.18+1.65*quality:mode<1.5?0.45+1.85*quality:0.55+1.95*quality; float lim=min(0.20,0.012+span*(0.25+0.40*quality)); float3 rgb=c.rgb+float3(clamp((y-blur)*gain,-lim,lim)); rgb=mix(float3(dot(rgb,luma)),rgb,sat); return half4(clamp(rgb,0.0,1.0),c.a);}");
            shader.setFloatUniform("quality",ImageQuality.amount(p));shader.setFloatUniform("sat",ImageQuality.saturation(p));shader.setFloatUniform("mode",ImageQuality.mode(p));
            v.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"image"));
        }
    }
}
