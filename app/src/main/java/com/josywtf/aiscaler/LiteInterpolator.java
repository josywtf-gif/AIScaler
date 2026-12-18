package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

// Original mobile frame interpolation. All resources and commands are owned by
// the existing GL thread. No JNI, DLL, cross-API copy, readback or GPU-wide wait.
final class LiteInterpolator {
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private static final String LUMA="precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "float y(vec2 p){return dot(texture2D(image,p).rgb,vec3(.2126,.7152,.0722));}"+
        "void main(){vec2 s=uStep;float l=.25*(y(vUV+vec2(-s.x,-s.y))+y(vUV+vec2(s.x,-s.y))+y(vUV+vec2(-s.x,s.y))+y(vUV+s));gl_FragColor=vec4(l,l,l,1.);}";
    // Backward block matching anchored in the latest frame on quarter-resolution luminance.
    // Coarse vectors at 24px, then refine at 12px with local quarter-pixel matching.
    private static final String MOTION="precision highp float;varying vec2 vUV;uniform sampler2D a,b;uniform vec2 uStep;"+
        "float e(vec2 p,vec2 d){return abs(texture2D(a,p-d*uStep).r-texture2D(b,p).r);}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .2*(e(vUV,d)+e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.00065*(abs(d.x)+abs(d.y));}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>.018){for(int level=0;level<5;level++){float stepSize=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-30.),vec2(30.));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "if(zero>.018){vec2 center=best;for(int k=0;k<4;k++){vec2 off=k==0?vec2(.5,0.):k==1?vec2(-.5,0.):k==2?vec2(0.,.5):vec2(0.,-.5);vec2 d=clamp(center+off,vec2(-30.),vec2(30.));float c=score(d);if(c<v){v=c;best=d;}}}"+
        "float err=cost(best);float good=1.-smoothstep(.035,.115,err);"+
        "if(length(best)>.5){float alt=min(min(cost(best+vec2(3.,0.)),cost(best-vec2(3.,0.))),min(cost(best+vec2(0.,3.)),cost(best-vec2(0.,3.))));"+
        "good*=smoothstep(.003,.032,zero-err)*mix(.22,1.,smoothstep(.003,.035,alt-err));}"+
        "if(any(greaterThan(abs(best),vec2(29.5))))good*=.65;"+
        "gl_FragColor=vec4((best*4.+128.)/255.,good,1.);}";
    // Fine matching uses actual source RGB rather than quarter-resolution luma.
    private static final String REFINE="precision highp float;varying vec2 vUV;uniform sampler2D a,b,seed;uniform vec2 uStep,uPixel;"+
        "float err(vec2 p,vec2 d){vec2 z=p-d*uStep;vec3 x=abs(texture2D(a,z).rgb-texture2D(b,p).rgb);"+
        "return min(.30,dot(x,vec3(.25,.5,.25)))+.16*(1.-step(0.,z.x)*step(0.,z.y)*step(z.x,1.)*step(z.y,1.));}"+
        "float cost(vec2 d){vec2 s=uPixel*2.;return .32*err(vUV,d)+.17*(err(vUV+vec2(s.x,0.),d)+err(vUV-vec2(s.x,0.),d)+err(vUV+vec2(0.,s.y),d)+err(vUV-vec2(0.,s.y),d));}"+
        "void main(){vec3 m=texture2D(seed,vUV).rgb;vec2 origin=(m.rg*255.-128.)*.25;vec2 best=origin;float v=cost(best);float zero=cost(vec2(0.));"+
        "if(zero<.008||zero+.001<v){best=vec2(0.);v=zero;}"+
        "if(v>.009){for(int k=0;k<2;k++){float stepSize=k==0?1.:.25;vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-30.),vec2(30.));float c=cost(d)+.00035*length(d-origin);if(c<v){v=c;best=d;}}}}}"+
        "float residual=cost(best);float good=1.-smoothstep(.025,.12,residual);"+
        "if(length(best)>.5){good*=smoothstep(.002,.024,zero-residual)*mix(.65,1.,m.b);}"+
        "gl_FragColor=vec4((best*4.+128.)/255.,good,1.);}";
    // Cheap low-resolution consistency pass. Do not mix opposite vectors at
    // occlusions; lower confidence when neighbors disagree instead.
    private static final String CONSISTENCY="precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "float compatible(vec3 a,vec3 b){return (1.-smoothstep(1.5,4.5,length((a.rg-b.rg)*63.75)))*b.b;}"+
        "void main(){vec3 c=texture2D(image,vUV).rgb;vec3 l=texture2D(image,vUV-vec2(uStep.x,0.)).rgb,r=texture2D(image,vUV+vec2(uStep.x,0.)).rgb,t=texture2D(image,vUV+vec2(0.,uStep.y)).rgb,b=texture2D(image,vUV-vec2(0.,uStep.y)).rgb;"+
        "float wl=compatible(c,l),wr=compatible(c,r),wt=compatible(c,t),wb=compatible(c,b);float sum=wl+wr+wt+wb;"+
        "vec2 d=(c.rg*4.+l.rg*wl+r.rg*wr+t.rg*wt+b.rg*wb)/(4.+sum);"+
        "gl_FragColor=vec4(d,c.b*mix(.40,1.,smoothstep(.45,2.7,sum)),1.);}";
    // Synthesize at source resolution first, then apply identical spatial
    // reconstruction to originals and generated frames on a stable texel grid.
    private static final String SYNTH="precision highp float;varying vec2 vUV;uniform sampler2D image,prevImage,uForward,uBackward;uniform vec2 uFlowStep;uniform float uPhase;"+
        "float diff(vec3 a,vec3 b){vec3 d=abs(a-b);return max(d.r,max(d.g,d.b));}"+
        "vec2 mv(vec3 m){return (m.rg*255.-128.)*.25*uFlowStep;}"+
        "float inside(vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}"+
        "void main(){vec2 z=vUV;float t=uPhase;vec3 old=texture2D(prevImage,z).rgb,now=texture2D(image,z).rgb;"+
        "vec3 ma=texture2D(uBackward,z).rgb,mb=texture2D(uForward,z).rgb;"+
        "vec2 pa=z+mv(ma)*t,pb=z+mv(mb)*(1.-t);"+
        "ma=texture2D(uBackward,pa).rgb;mb=texture2D(uForward,pb).rgb;"+
        "pa=z+mv(ma)*t;pb=z+mv(mb)*(1.-t);"+
        "vec3 ca=texture2D(prevImage,pa).rgb,cb=texture2D(image,pb).rgb;"+
        "float reciprocal=1.-smoothstep(.75,2.4,length((mv(ma)+mv(mb))/uFlowStep));"+
        "float agree=1.-smoothstep(.035,.13,diff(ca,cb));"+
        "float wa=ma.b*inside(pa),wb=mb.b*inside(pb);"+
        "float trust=min(wa,wb)*reciprocal*agree;"+
        "float staticMask=1.-smoothstep(.012,.055,diff(old,now));"+
        "float moving=smoothstep(.12,.65,max(length(mv(ma)/uFlowStep),length(mv(mb)/uFlowStep)));"+
        "float protect=1.-staticMask*moving;"+
        "vec3 fallback=t<=.5?old:now;"+
        "vec3 warped=mix(ca,cb,t);"+
        "float weight=smoothstep(.12,.55,trust)*protect;"+
        "gl_FragColor=vec4(mix(fallback,warped,weight),1.);}";
    private static final String OUTPUT="precision highp float;varying vec2 vUV;uniform sampler2D image;uniform mat4 uMatrix;uniform vec2 uStep;uniform float uQuality,uSat;"+
        "vec3 qualitySample(vec2 p){return texture2D(image,p).rgb;}"+
        ImageQuality.SHADER+
        "void main(){vec2 p=(uMatrix*vec4(vUV,0.,1.)).xy;vec3 c=qualitySample(p);gl_FragColor=vec4(enhance(c,c,p,uStep,uQuality,uSat),1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final int RING=4;
    private final int[] textures=new int[15],fbos=new int[15];
    private final long[] stamps=new long[RING];
    private Program copy,luma,motion,refine,consistency,synth,output;
    private final int w,h,lw,lh,mw,mh,fw,fh;
    private int current=-1,frames,selectedA,selectedB,flowA=-1,flowB=-1;
    private long flowStampA=Long.MIN_VALUE,flowStampB=Long.MIN_VALUE,lastA=Long.MIN_VALUE,lastB=Long.MIN_VALUE;
    private float lastPhase=-1f,synthPhase=-1f;
    private long synthA=Long.MIN_VALUE,synthB=Long.MIN_VALUE;
    private boolean changed;
    private static final class Program {
        final int id,pos,uv;
        final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){id=GameRenderer.link(V,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");}
        int u(String key){Integer v=uniforms.get(key);if(v==null){v=GLES20.glGetUniformLocation(id,key);uniforms.put(key,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height){
        w=width;h=height;lw=Math.max(1,(w+3)/4);lh=Math.max(1,(h+3)/4);mw=Math.max(1,(w+23)/24);mh=Math.max(1,(h+23)/24);fw=Math.max(1,(w+7)/8);fh=Math.max(1,(h+7)/8);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        try{
            copy=new Program(COPY);luma=new Program(LUMA);motion=new Program(MOTION);refine=new Program(REFINE);consistency=new Program(CONSISTENCY);synth=new Program(SYNTH);output=new Program(OUTPUT);
            GLES20.glGenTextures(15,textures,0);GLES20.glGenFramebuffers(15,fbos,0);
            for(int i=0;i<15;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,i<RING||i==14?w:i<2*RING?lw:i<10?mw:fw,i<RING||i==14?h:i<2*RING?lh:i<10?mh:fh,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Lite FG framebuffer");
            }
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void reset(){current=-1;frames=0;flowA=flowB=-1;lastA=lastB=Long.MIN_VALUE;lastPhase=synthPhase=-1f;synthA=synthB=Long.MIN_VALUE;changed=false;}
    boolean ready(){return frames>0;}
    void capture(int external,float[] matrix,long timestamp){
        current=(current+1)%RING;
        try{
            target(current,w,h,copy);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);
            target(RING+current,lw,lh,luma);bind(luma,"image",0,textures[current]);GLES20.glUniform2f(luma.u("uStep"),1f/w,1f/h);draw(luma);
            stamps[current]=timestamp;frames=Math.min(RING,frames+1);
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Lite FG GL "+err);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    private int index(long stamp){
        for(int i=0;i<frames;i++){int j=(current-i+RING)%RING;if(stamps[j]==stamp)return j;}return -1;
    }
    private float choose(int a,int b,float phase){
        selectedA=a;selectedB=b;
        changed=lastA!=stamps[a]||lastB!=stamps[b]||Math.abs(phase-lastPhase)>.001f;
        return phase;
    }
    float select(long timestamp,boolean doubleCadence,boolean scheduled){
        if(!scheduled&&lastPhase>=0f){int a=index(lastA),b=index(lastB);if(a>=0&&b>=0)return choose(a,b,lastPhase);}
        if(doubleCadence&&lastPhase>=0f){
            int a=index(lastA),b=index(lastB);
            if(a>=0&&b>=0&&timestamp-lastA<95_000_000L){
                if(lastPhase>0f)return choose(b,b,0f);
                if(a!=current){
                    int next=(a+1)%RING;long gap=stamps[next]-stamps[a];
                    if(gap>0&&gap<=85_000_000L)return choose(a,next,.5f);
                    if(timestamp>=stamps[next])return choose(next,next,0f);
                }
                return choose(a,a,0f);
            }
        }
        // Re-anchor only after an underrun/overrun or on a non-2x rate.
        int oldest=(current-frames+1+RING)%RING;selectedA=selectedB=oldest;float phase=0f;
        for(int i=1;i<frames;i++){
            int b=(oldest+i)%RING,a=(oldest+i-1)%RING;
            if(timestamp>=stamps[b]){selectedA=selectedB=b;continue;}
            if(timestamp<=stamps[a])break;
            long gap=stamps[b]-stamps[a],offset=timestamp-stamps[a];
            if(gap<=0||gap>85_000_000L||offset<=2_500_000L||gap-offset<=2_500_000L){
                selectedA=selectedB=offset*2<gap?a:b;
            }else if(doubleCadence){int nearest=offset*2<gap?a:b;selectedA=selectedB=nearest;}else{selectedA=a;selectedB=b;phase=(float)((double)offset/gap);}
            break;
        }
        changed=lastA!=stamps[selectedA]||lastB!=stamps[selectedB]||Math.abs(phase-lastPhase)>.001f;
        return phase;
    }
    boolean changed(){return changed;}
    void presented(float phase){lastA=stamps[selectedA];lastB=stamps[selectedB];lastPhase=phase;}
    private void flow(int a,int b,int raw,int fine,int filtered){
        target(raw,mw,mh,motion);bind(motion,"a",0,textures[RING+a]);bind(motion,"b",1,textures[RING+b]);GLES20.glUniform2f(motion.u("uStep"),1f/lw,1f/lh);draw(motion);
        target(fine,fw,fh,refine);bind(refine,"a",0,textures[a]);bind(refine,"b",1,textures[b]);bind(refine,"seed",2,textures[raw]);GLES20.glUniform2f(refine.u("uStep"),1f/lw,1f/lh);GLES20.glUniform2f(refine.u("uPixel"),1f/w,1f/h);draw(refine);
        target(filtered,fw,fh,consistency);bind(consistency,"image",0,textures[fine]);GLES20.glUniform2f(consistency.u("uStep"),1f/fw,1f/fh);draw(consistency);
    }
    void estimate(){
        if(selectedA==selectedB)return;
        if(flowA==selectedA&&flowB==selectedB&&flowStampA==stamps[selectedA]&&flowStampB==stamps[selectedB])return;
        try{
            flow(selectedA,selectedB,8,10,12);flow(selectedB,selectedA,9,11,13);
            flowA=selectedA;flowB=selectedB;flowStampA=stamps[selectedA];flowStampB=stamps[selectedB];
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Lite FG motion "+err);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    void render(float phase,float[] crop,float q,float s,int x,int y,int width,int height){
        int tex=textures[phase>=.999f?selectedB:selectedA];
        if(phase>.001f&&phase<.999f&&selectedA!=selectedB){
            if(synthA!=stamps[selectedA]||synthB!=stamps[selectedB]||Math.abs(synthPhase-phase)>.0001f){
                try{
                    target(14,w,h,synth);bind(synth,"image",0,textures[selectedB]);bind(synth,"prevImage",1,textures[selectedA]);bind(synth,"uForward",2,textures[12]);bind(synth,"uBackward",3,textures[13]);
                    GLES20.glUniform1f(synth.u("uPhase"),phase);GLES20.glUniform2f(synth.u("uFlowStep"),1f/lw,1f/lh);draw(synth);
                    synthA=stamps[selectedA];synthB=stamps[selectedB];synthPhase=phase;
                }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
            }
            tex=textures[14];
        }
        GLES20.glViewport(x,y,width,height);GLES20.glUseProgram(output.id);bind(output,"image",0,tex);
        GLES20.glUniformMatrix4fv(output.u("uMatrix"),1,false,crop,0);GLES20.glUniform2f(output.u("uStep"),1f/w,1f/h);GLES20.glUniform1f(output.u("uQuality"),q);GLES20.glUniform1f(output.u("uSat"),s);
        draw(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }
    private void target(int i,int w,int h,Program p){GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);GLES20.glViewport(0,0,w,h);GLES20.glUseProgram(p.id);}
    private static void bind(Program p,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(p.u(name),unit);}
    private void draw(Program p){
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p.pos);GLES20.glDisableVertexAttribArray(p.uv);
    }
    void release(){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        for(Program p:new Program[]{copy,luma,motion,refine,consistency,synth,output})if(p!=null)p.delete();
        GLES20.glDeleteTextures(15,textures,0);GLES20.glDeleteFramebuffers(15,fbos,0);reset();
    }
}
