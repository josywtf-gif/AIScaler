package com.josywtf.aiscaler;

/** Spatial scaling and detail tuning only. Edit here, then rebuild the APK. */
final class AIQuality {
    private AIQuality(){}
    static final int MIN=0,MAX=5;
    static final double SLIDER_CURVE=1.0;
    static int saturationLevel(int percent){return Math.max(1,Math.min(5,Math.round((percent-100)/5f)));}
    static int saturationPercent(int level){return 100+5*Math.max(1,Math.min(5,level));}
    private static final String GPU_PARAMETERS=
        "\n#define AQ_EDGE_LOW .012\n"+
        "#define AQ_EDGE_HIGH .09\n"+
        "#define AQ_NOISE_LOW .002\n"+
        "#define AQ_NOISE_HIGH .012\n"+
        "#define AQ_NORMAL_RADIUS 1.15\n"+
        "#define AQ_TANGENT_RADIUS 2.05\n"+
        "#define AQ_ISO_RADIUS 1.18\n"+
        "#define AQ_AA_STRENGTH .96\n"+
        "#define AQ_TEXTURE_AA .06\n"+
        "#define AQ_GAIN_BASE .55\n"+
        "#define AQ_GAIN_MAX 1.35\n"+
        "#define AQ_DETAIL_LIMIT .085\n"+
        "#define AQ_FINE_GAIN .65\n";
    // The 12-sample footprint was adapted from AMD FidelityFX FSR 1 (MIT, 2021
    // Advanced Micro Devices); see assets/third_party_licenses/amd-fsr1.txt.
    // Positive, subpixel directional reconstruction; one shared 12-tap footprint.
    // Edge AA and bounded luminance detail are independent of frame synthesis.
    // No recurrent state, negative lobes, extra textures or rendering passes.
    static final String SHADER=GPU_PARAMETERS+
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void edgeSet(inout vec3 tensor,float w,float a,float b,float d,float e){"+
        "vec2 g=vec2(d-b,e-a)*.5;tensor+=w*vec3(g.x*g.x,g.y*g.y,g.x*g.y);}"+
        "void tap(inout vec3 sum,inout float weight,vec2 off,vec2 normal,vec2 metric,vec3 color){"+
        "float projection=dot(off,normal);float distance2=dot(off,off)*metric.x+projection*projection*metric.y;"+
        "float k=max(0.,1.-distance2);float w=k*k;sum+=color*w;weight+=w;}"+
        "vec3 enhance(vec3 c,vec3 center,vec2 p,vec2 px,float q,float sat){"+
        "vec3 result=c;q=clamp(q,0.,1.);"+
        "if(q>0.){vec2 grid=p/px-.5,pp=fract(grid),o=(floor(grid)+.5)*px;"+
        "vec3 b=qualitySample(o+vec2(0.,-1.)*px),cc=qualitySample(o+vec2(1.,-1.)*px),e=qualitySample(o+vec2(-1.,0.)*px),f=qualitySample(o),g=qualitySample(o+vec2(1.,0.)*px),h=qualitySample(o+vec2(2.,0.)*px),i=qualitySample(o+vec2(-1.,1.)*px),j=qualitySample(o+vec2(0.,1.)*px),k=qualitySample(o+px),l=qualitySample(o+vec2(2.,1.)*px),n=qualitySample(o+vec2(0.,2.)*px),oo=qualitySample(o+vec2(1.,2.)*px);"+
        "float lb=lum(b),lc=lum(cc),le=lum(e),lf=lum(f),lg=lum(g),lh=lum(h),li=lum(i),lj=lum(j),lk=lum(k),ll=lum(l),ln=lum(n),lo2=lum(oo);"+
        "vec3 tensor=vec3(0.);"+
        "edgeSet(tensor,(1.-pp.x)*(1.-pp.y),lb,le,lg,lj);"+
        "edgeSet(tensor,pp.x*(1.-pp.y),lc,lf,lh,lk);"+
        "edgeSet(tensor,(1.-pp.x)*pp.y,lf,li,lk,ln);"+
        "edgeSet(tensor,pp.x*pp.y,lg,lj,ll,lo2);"+
        "float energy=tensor.x+tensor.y;vec2 axis=vec2(tensor.x-tensor.y,2.*tensor.z);float anisotropy=length(axis);"+
        "float coherence=clamp(anisotropy/max(energy,.000001),0.,1.);"+
        "float coherent=smoothstep(.20,.82,coherence)*smoothstep(AQ_EDGE_LOW,AQ_EDGE_HIGH,sqrt(max(energy,0.)));"+
        "vec2 eigen=axis.x>=0.?vec2(anisotropy+axis.x,axis.y):vec2(axis.y,anisotropy-axis.x);"+
        "float norm=dot(eigen,eigen);vec2 normal=norm>1.e-14?eigen*inversesqrt(max(norm,1.e-14)):vec2(1.,0.);"+
        // Precompute the elliptical quadratic metric once, not for each tap.
        "vec2 inv2=mix(vec2(1./(AQ_ISO_RADIUS*AQ_ISO_RADIUS)),vec2(1./(AQ_NORMAL_RADIUS*AQ_NORMAL_RADIUS),1./(AQ_TANGENT_RADIUS*AQ_TANGENT_RADIUS)),coherent);"+
        "vec2 metric=vec2(inv2.y,inv2.x-inv2.y);"+
        "vec3 sum=vec3(0.);float w=0.;"+
        "tap(sum,w,vec2(0.,-1.)-pp,normal,metric,b);tap(sum,w,vec2(1.,-1.)-pp,normal,metric,cc);"+
        "tap(sum,w,vec2(-1.,0.)-pp,normal,metric,e);tap(sum,w,-pp,normal,metric,f);"+
        "tap(sum,w,vec2(1.,0.)-pp,normal,metric,g);tap(sum,w,vec2(2.,0.)-pp,normal,metric,h);"+
        "tap(sum,w,vec2(-1.,1.)-pp,normal,metric,i);tap(sum,w,vec2(0.,1.)-pp,normal,metric,j);"+
        "tap(sum,w,vec2(1.,1.)-pp,normal,metric,k);tap(sum,w,vec2(2.,1.)-pp,normal,metric,l);"+
        "tap(sum,w,vec2(0.,2.)-pp,normal,metric,n);tap(sum,w,vec2(1.,2.)-pp,normal,metric,oo);"+
        "vec3 lo=min(min(f,g),min(j,k)),hi=max(max(f,g),max(j,k));"+
        // Keep the 2x2 envelope between pixels; near a source center use a
        // symmetric four-neighbor envelope. This avoids directional bias at
        // native resolution (and at aligned samples of any scaling ratio).
        "vec2 phaseDistance=min(pp,1.-pp);float aligned=1.-smoothstep(.0,.35,max(phaseDistance.x,phaseDistance.y));"+
        "vec3 surround=.25*(mix(b,cc,pp.x)+mix(n,oo,pp.x)+mix(e,i,pp.y)+mix(h,l,pp.y));"+
        "if(aligned>0.){vec3 a0,a1,a2,a3,mid;"+
        "if(pp.y<.5){if(pp.x<.5){a0=b;a1=e;a2=g;a3=j;mid=f;}"+
        "else{a0=cc;a1=f;a2=h;a3=k;mid=g;}}"+
        "else{if(pp.x<.5){a0=f;a1=i;a2=k;a3=n;mid=j;}"+
        "else{a0=g;a1=j;a2=l;a3=oo;mid=k;}}"+
        "vec3 crossLo=min(mid,min(min(a0,a1),min(a2,a3))),crossHi=max(mid,max(max(a0,a1),max(a2,a3)));"+
        "lo=mix(lo,crossLo,aligned);hi=mix(hi,crossHi,aligned);"+
        "surround=mix(surround,.25*(a0+a1+a2+a3),aligned);}"+
        "vec3 range=hi-lo;float contrast=max(range.r,max(range.g,range.b));"+
        "float strong=max(coherent,smoothstep(AQ_EDGE_LOW,AQ_EDGE_HIGH,contrast));"+
        "vec3 reconstruction=clamp(sum/max(w,.0001),lo,hi);"+
        // The anisotropic kernel already smooths along edges. Reuse it instead
        // of four extra bilinear texture fetches per destination pixel.
        "vec3 antialias=reconstruction;"+
        // Non-directional high-frequency detail needs more AA than clean
        // low-contrast texture; reuse the same tensor and reconstruction.
        "float busy=(1.-coherence)*smoothstep(.04,.25,contrast);"+
        "float textureAA=mix(AQ_TEXTURE_AA,.20,busy);"+
        "float aa=mix(textureAA,AQ_AA_STRENGTH,coherent)*strong*(1.-.25*smoothstep(.35,.85,contrast));"+
        "vec3 sr=mix(c,antialias,aa);"+
        // Restore texture detail in two spatial bands; coherent silhouettes and
        // very strong discontinuities get predominantly directional AA.
        "float detail=lum(c-surround);"+
        "float fine=lum(c-reconstruction);"+
        "float textureGate=smoothstep(AQ_NOISE_LOW,AQ_NOISE_HIGH,contrast)*(1.-.72*coherent)*(1.-.32*smoothstep(.22,.60,contrast));"+
        "textureGate*=1.-.35*busy;"+
        "float detailGate=smoothstep(.003,.014,max(abs(detail),abs(fine)));"+
        "float delta=clamp((detail*(AQ_GAIN_BASE+AQ_GAIN_MAX*q)+fine*AQ_FINE_GAIN*q)*textureGate*detailGate,-AQ_DETAIL_LIMIT,AQ_DETAIL_LIMIT);"+
        // Apply the same luminance offset to all channels, constrained by
        // the tightest RGB headroom. No sharpening-induced chroma shift.
        "vec3 safeLo=min(lo,sr),safeHi=max(hi,sr);"+
        "vec3 down=sr-safeLo,up=safeHi-sr;"+
        "float lower=min(down.r,min(down.g,down.b)),upper=min(up.r,min(up.g,up.b));"+
        "vec3 enhanced=sr+vec3(clamp(delta,-lower,upper));"+
        "result=mix(c,enhanced,q);}"+
        "if(sat==1.)return clamp(result,0.,1.);return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
}
