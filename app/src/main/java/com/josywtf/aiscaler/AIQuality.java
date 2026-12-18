package com.josywtf.aiscaler;

/** Spatial scaling and detail tuning only. Edit here, then rebuild the APK. */
final class AIQuality {
    private AIQuality(){}
    static final int MIN=0,MAX=5;
    static final double SLIDER_CURVE=1.0;
    private static final String GPU_PARAMETERS=
        "\n#define AQ_EDGE_LOW .025\n"+
        "#define AQ_EDGE_HIGH .16\n"+
        "#define AQ_NOISE_LOW .003\n"+
        "#define AQ_NOISE_HIGH .018\n"+
        "#define AQ_NORMAL_RADIUS 1.00\n"+
        "#define AQ_TANGENT_RADIUS 1.75\n"+
        "#define AQ_ISO_RADIUS 1.18\n"+
        "#define AQ_AA_STRENGTH .80\n"+
        "#define AQ_TEXTURE_AA .22\n"+
        "#define AQ_GAIN_BASE .25\n"+
        "#define AQ_GAIN_MAX 1.15\n"+
        "#define AQ_DETAIL_LIMIT .065\n"+
        "#define AQ_LOCAL_CONTRAST .18\n"+
        "#define AQ_FINE_GAIN .55\n";
    // The 12-sample footprint was adapted from AMD FidelityFX FSR 1 (MIT, 2021
    // Advanced Micro Devices); see assets/third_party_licenses/amd-fsr1.txt.
    // Our positive reconstruction kernel and structure tensor avoid ringing.
    // No recurrent state, negative lobes, contrast extrapolation or extra pass.
    static final String SHADER=GPU_PARAMETERS+
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void edgeSet(inout vec3 tensor,float w,float a,float b,float d,float e){"+
        "vec2 g=vec2(d-b,e-a)*.5;tensor+=w*vec3(g.x*g.x,g.y*g.y,g.x*g.y);}"+
        "void tap(inout vec3 sum,inout float weight,vec2 off,vec2 normal,vec2 invRadius,vec3 color){"+
        "vec2 v=vec2(dot(off,normal),dot(off,vec2(-normal.y,normal.x)))*invRadius;"+
        "float k=max(0.,1.-dot(v,v));float w=k*k;sum+=color*w;weight+=w;}"+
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
        "float coherent=smoothstep(.15,.80,coherence)*smoothstep(AQ_EDGE_LOW,AQ_EDGE_HIGH,sqrt(max(energy,0.)));"+
        "vec2 eigen=axis.x>=0.?vec2(anisotropy+axis.x,axis.y):vec2(axis.y,anisotropy-axis.x);"+
        "float norm=dot(eigen,eigen);vec2 normal=norm>1.e-14?eigen*inversesqrt(max(norm,1.e-14)):vec2(1.,0.);"+
        "vec2 tangent=vec2(-normal.y,normal.x);"+
        "vec2 radii=mix(vec2(AQ_ISO_RADIUS),vec2(AQ_NORMAL_RADIUS,AQ_TANGENT_RADIUS),coherent);vec2 invRadius=1./radii;"+
        "vec3 sum=vec3(0.);float w=0.;"+
        "tap(sum,w,vec2(0.,-1.)-pp,normal,invRadius,b);tap(sum,w,vec2(1.,-1.)-pp,normal,invRadius,cc);"+
        "tap(sum,w,vec2(-1.,0.)-pp,normal,invRadius,e);tap(sum,w,-pp,normal,invRadius,f);"+
        "tap(sum,w,vec2(1.,0.)-pp,normal,invRadius,g);tap(sum,w,vec2(2.,0.)-pp,normal,invRadius,h);"+
        "tap(sum,w,vec2(-1.,1.)-pp,normal,invRadius,i);tap(sum,w,vec2(0.,1.)-pp,normal,invRadius,j);"+
        "tap(sum,w,vec2(1.,1.)-pp,normal,invRadius,k);tap(sum,w,vec2(2.,1.)-pp,normal,invRadius,l);"+
        "tap(sum,w,vec2(0.,2.)-pp,normal,invRadius,n);tap(sum,w,vec2(1.,2.)-pp,normal,invRadius,oo);"+
        "vec3 lo=min(min(f,g),min(j,k)),hi=max(max(f,g),max(j,k));"+
        "vec3 outerLo=min(min(min(b,cc),min(e,h)),min(min(i,l),min(n,oo)));"+
        "vec3 outerHi=max(max(max(b,cc),max(e,h)),max(max(i,l),max(n,oo)));"+
        "vec3 allLo=min(lo,outerLo),allHi=max(hi,outerHi);"+
        "vec3 range=allHi-allLo;float contrast=max(range.r,max(range.g,range.b));"+
        "float strong=smoothstep(AQ_EDGE_LOW,AQ_EDGE_HIGH,contrast);"+
        "vec3 reconstruction=clamp(sum/max(w,.0001),allLo,allHi);"+
        "vec3 along=.5*(qualitySample(p+tangent*px*.85)+qualitySample(p-tangent*px*.85));"+
        "vec3 across=.5*(qualitySample(p+normal*px*.42)+qualitySample(p-normal*px*.42));"+
        "vec3 antialias=mix(reconstruction,mix(along,across,.30),coherent*.55);"+
        "float aa=mix(AQ_TEXTURE_AA,AQ_AA_STRENGTH,coherent)*strong;"+
        "vec3 sr=mix(c,antialias,aa);"+
        // Restore texture detail in two spatial bands; coherent silhouettes and
        // very strong discontinuities get predominantly directional AA.
        "vec3 surround=.25*(mix(b,cc,pp.x)+mix(n,oo,pp.x)+mix(e,i,pp.y)+mix(h,l,pp.y));"+
        "float detail=lum(c-surround);"+
        "float fine=lum(c-.5*(along+across));"+
        "float textureGate=smoothstep(AQ_NOISE_LOW,AQ_NOISE_HIGH,contrast)*(1.-.85*coherent)*(1.-.75*smoothstep(.28,.65,contrast));"+
        "float detailGate=smoothstep(.002,.012,abs(detail)+abs(fine));"+
        "float delta=clamp((detail*(AQ_GAIN_BASE+AQ_GAIN_MAX*q+AQ_LOCAL_CONTRAST)+fine*AQ_FINE_GAIN*q)*textureGate*detailGate,-AQ_DETAIL_LIMIT,AQ_DETAIL_LIMIT);"+
        // Allocate bounded luminance detail into the available RGB headroom.
        // Unlike a common RGB offset, one saturated channel cannot disable
        // all detail restoration; no channel may exceed its local envelope.
        "vec3 safeLo=min(lo,sr),safeHi=max(hi,sr);"+
        "vec3 room=delta>=0.?safeHi-sr:sr-safeLo;"+
        "float available=lum(room);float fraction=min(abs(delta)/max(available,.0001),1.);"+
        "vec3 enhanced=clamp(sr+sign(delta)*room*fraction,safeLo,safeHi);"+
        "enhanced=clamp(enhanced,allLo,allHi);"+
        "result=mix(c,enhanced,q);}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
}
