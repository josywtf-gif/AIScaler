"""Run the production GLES shaders against known synthetic motion on Mesa EGL."""
import ctypes as C
import ctypes.util
import math
import os
import pathlib
import sys
os.environ.setdefault("EGL_PLATFORM", "surfaceless")
egl=C.CDLL(ctypes.util.find_library("EGL") or "libEGL.so.1")
gl=C.CDLL(ctypes.util.find_library("GLESv2") or "libGLESv2.so.2")
I=C.c_int; U=C.c_uint; P=C.c_void_p; F=C.c_float
def fn(lib,name,restype,*argtypes):
    f=getattr(lib,name); f.restype=restype; f.argtypes=argtypes; return f
display=fn(egl,"eglGetDisplay",P,P)(None)
major=I(); minor=I()
assert display and fn(egl,"eglInitialize",U,P,C.POINTER(I),C.POINTER(I))(display,C.byref(major),C.byref(minor))
assert fn(egl,"eglBindAPI",U,U)(0x30A0)
attrs=(I*13)(0x3033,1,0x3040,4,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038)
config=P(); count=I()
assert fn(egl,"eglChooseConfig",U,P,C.POINTER(I),C.POINTER(P),I,C.POINTER(I))(display,attrs,C.byref(config),1,C.byref(count)) and count.value
surface=fn(egl,"eglCreatePbufferSurface",P,P,P,C.POINTER(I))(display,config,(I*5)(0x3057,128,0x3056,96,0x3038))
context=fn(egl,"eglCreateContext",P,P,P,P,C.POINTER(I))(display,config,None,(I*3)(0x3098,2,0x3038))
assert surface and context and fn(egl,"eglMakeCurrent",U,P,P,P,P)(display,surface,surface,context)
def g(name,ret,*args): return fn(gl,"gl"+name,ret,*args)
def shader(kind,source):
    sid=g("CreateShader",U,U)(kind)
    data=C.c_char_p(source.encode())
    g("ShaderSource",None,U,I,C.POINTER(C.c_char_p),C.POINTER(I))(sid,1,C.byref(data),None)
    g("CompileShader",None,U)(sid); ok=I()
    g("GetShaderiv",None,U,U,C.POINTER(I))(sid,0x8B81,C.byref(ok))
    if not ok.value:
        buf=C.create_string_buffer(8192);g("GetShaderInfoLog",None,U,I,C.POINTER(I),P)(sid,len(buf),None,buf);raise AssertionError(buf.value.decode())
    return sid
vertex=shader(0x8B31,"attribute vec2 pos; varying vec2 vUV; void main(){gl_Position=vec4(pos,0.,1.);vUV=pos*.5+.5;}")
def program(source):
    pid=g("CreateProgram",U)();frag=shader(0x8B30,source)
    attach=g("AttachShader",None,U,U);attach(pid,vertex);attach(pid,frag)
    g("BindAttribLocation",None,U,U,C.c_char_p)(pid,0,b"pos");g("LinkProgram",None,U)(pid)
    ok=I();g("GetProgramiv",None,U,U,C.POINTER(I))(pid,0x8B82,C.byref(ok))
    if not ok.value:
        buf=C.create_string_buffer(8192);g("GetProgramInfoLog",None,U,I,C.POINTER(I),P)(pid,len(buf),None,buf);raise AssertionError(buf.value.decode())
    return pid
def texture(w,h,data=None):
    tid=U();g("GenTextures",None,I,C.POINTER(U))(1,C.byref(tid));g("BindTexture",None,U,U)(0x0DE1,tid.value)
    for k,v in [(0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F)]:g("TexParameteri",None,U,U,I)(0x0DE1,k,v)
    pixels=None if data is None else (C.c_ubyte*len(data)).from_buffer_copy(data)
    g("TexImage2D",None,U,I,I,I,I,I,U,U,P)(0x0DE1,0,0x1908,w,h,0,0x1908,0x1401,pixels)
    return tid.value
quad=(F*8)(-1,-1,1,-1,-1,1,1,1)
fb=U();g("GenFramebuffers",None,I,C.POINTER(U))(1,C.byref(fb))
g("Disable",None,U)(0x0BD0)
def draw(pid,w,h,inputs,step,phase=None,pixel=None,extra=None,nearest=False,matrices=None,floats=None,clear=False):
    g("ActiveTexture",None,U)(0x84C0);out=texture(w,h)
    if nearest:
        for k in (0x2801,0x2800):g("TexParameteri",None,U,U,I)(0x0DE1,k,0x2600)
    g("BindFramebuffer",None,U,U)(0x8D40,fb.value)
    g("FramebufferTexture2D",None,U,U,U,U,I)(0x8D40,0x8CE0,0x0DE1,out,0)
    assert g("CheckFramebufferStatus",U,U)(0x8D40)==0x8CD5
    g("Viewport",None,I,I,I,I)(0,0,w,h);g("UseProgram",None,U)(pid)
    if clear:
        g("ClearColor",None,F,F,F,F)(0,0,0,0);g("Clear",None,U)(0x4000)
    loc=lambda name:g("GetUniformLocation",I,U,C.c_char_p)(pid,name.encode())
    for i,(name,tid) in enumerate(inputs.items()):
        g("ActiveTexture",None,U)(0x84C0+i);g("BindTexture",None,U,U)(0x0DE1,tid);g("Uniform1i",None,I,I)(loc(name),i)
    g("Uniform2f",None,I,F,F)(loc("uStep"),*step)
    if pixel:g("Uniform2f",None,I,F,F)(loc("uPixel"),*pixel)
    for key,value in (extra or {}).items():g("Uniform2f",None,I,F,F)(loc(key),*value)
    if phase is not None:g("Uniform1f",None,I,F)(loc("uPhase"),phase)
    for key,value in (floats or {}).items():g("Uniform1f",None,I,F)(loc(key),value)
    for key,value in (matrices or {}).items():g("UniformMatrix4fv",None,I,I,U,C.POINTER(F))(loc(key),1,0,(F*16)(*value))
    g("EnableVertexAttribArray",None,U)(0);g("VertexAttribPointer",None,U,I,U,U,I,P)(0,2,0x1406,0,0,quad)
    g("DrawArrays",None,U,I,I)(5,0,4)
    assert g("GetError",U)()==0
    return out
def read(t,w,h):
    g("BindFramebuffer",None,U,U)(0x8D40,fb.value)
    g("FramebufferTexture2D",None,U,U,U,U,I)(0x8D40,0x8CE0,0x0DE1,t,0)
    buf=(C.c_ubyte*(w*h*4))();g("ReadPixels",None,I,I,I,I,U,U,P)(0,0,w,h,0x1908,0x1401,buf);return bytes(buf)
path=pathlib.Path(sys.argv[1])
programs={name:program((path/(name+".frag")).read_text()) for name in ("LUMA","PYRAMID","PYRAMID_FAST","CAMERA","MOTION","MID","REFINE","SYNTH")}
w,h=128,96; lw,lh=w//4,h//4;step=(1/lw,1/lh)
# Four bilinear taps must preserve the aligned 16-tap box within rounding.
pyramid_input=texture(lw,lh,bytes(v for y in range(lh) for x in range(lw) for v in (lambda a:(a,a,a,255))((x*37+y*53+x*y*3)%256)))
slow=read(draw(programs["PYRAMID"],lw//4,lh//4,{"image":pyramid_input},step),lw//4,lh//4)
fast=read(draw(programs["PYRAMID_FAST"],lw//4,lh//4,{"image":pyramid_input},step),lw//4,lh//4)
assert max(abs(a-b) for a,b in zip(slow,fast))<=1,"aligned pyramid box regression"
def image(dx,brightness=1.):
    b=bytearray()
    for y in range(h):
        for x in range(w):
            z=x-dx
            v=round(brightness*(126+38*math.sin(z*.29+y*.17)+32*math.cos(z*.13-y*.31)+28*math.sin(z*.41-y*.07)))
            v=max(0,min(255,v));b.extend((v,v,v,255))
    return bytes(b)
a,b,truth=image(0),image(8),image(4);ta,tb=texture(w,h,a),texture(w,h,b)
def synth(fwd,bwd,t,field=(4,4)):
    return read(draw(programs["SYNTH"],w,h,{"a":ta,"b":tb,"forwardFlow":fwd,"backwardFlow":bwd},step,t,extra={"uFieldSize":field}),w,h)
def constant_flow(dx,conf):
    return texture(4,4,bytes((round(128+4*dx),128,conf,255))*16)
fwd,bwd=constant_flow(2,255),constant_flow(-2,255)
region=[(y*w+x)*4 for y in range(12,h-12) for x in range(20,w-20)]
def err(data,expected):return sum(abs(data[i]-expected[i]) for i in region)/len(region)
blend=bytes(round((x+y)/2) for x,y in zip(a,b))
baseline=err(blend,truth);assert baseline>3
for t,expected in [(0.,a),(1.,b)]:
    assert err(synth(fwd,bwd,t),expected)<.1,"endpoint mismatch"
mid=synth(fwd,bwd,.5);assert err(mid,truth)<baseline*.70,("known flow midpoint",err(mid,truth),baseline)
one=synth(fwd,constant_flow(-2,0),.5);assert err(one,truth)<baseline*.85,("independent forward direction",err(one,truth),baseline)
# A low-contrast textured translation can have almost identical unwarped
# output pixels; anchored matching must still move the visible structure.
low_a=image(0,.3);low_b=image(8,.3);low_truth=image(4,.3)
ta,tb=texture(w,h,low_a),texture(w,h,low_b)
low_blend=bytes(round((x+y)/2) for x,y in zip(low_a,low_b))
assert err(synth(fwd,bwd,.5),low_truth)<err(low_blend,low_truth),"low contrast motion"
# Two source-pixel displacement is only 0.5 in the quarter-resolution flow.
# Keep the known-motion warp useful at low input resolution.
small_a,small_b,small_truth=image(0),image(2),image(1)
ta,tb=texture(w,h,small_a),texture(w,h,small_b)
small_blend=bytes(round((x+y)/2) for x,y in zip(small_a,small_b))
small_mid=synth(constant_flow(.5,255),constant_flow(-.5,255),.5)
assert err(small_mid,small_truth)<err(small_blend,small_truth),"small known motion"
assert any((small_mid[i+3]&7)==7 for i in region),"valid slow motion retains full warp weight"
# Identical input must remain identical with zero motion.
ta,tb=texture(w,h,a),texture(w,h,a)
assert err(synth(constant_flow(0,255),constant_flow(0,255),.5),a)<.1,"static frame stability"
ta,tb=texture(w,h,a),texture(w,h,b)
# Clipped search vectors must not create displaced strips.
clipped=synth(constant_flow(30,255),constant_flow(-30,255),.5)
assert err(clipped,b)<.1,"search-limit vectors should fall back to one source"
# High-contrast disocclusion with untrusted flow must not become a gray double edge.
dark=bytes((15,15,15,255))*w*h;light=bytes((235,235,235,255))*w*h
ta,tb=texture(w,h,dark),texture(w,h,light)
untrusted=synth(constant_flow(0,0),constant_flow(0,0),.5)
assert err(untrusted,light)<1.,"untrusted high-contrast fallback"
medium_a=bytes((80,80,80,255))*w*h;medium_b=bytes((145,145,145,255))*w*h
ta,tb=texture(w,h,medium_a),texture(w,h,medium_b)
assert err(synth(constant_flow(0,0),constant_flow(0,0),.5),medium_b)<1.,"moderate contrast failed-motion fallback"
ta,tb=texture(w,h,a),texture(w,h,b)
# Exercise real luma, motion and refine stages, not just supplied vectors.
la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h))
lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
pw,ph=(lw+3)//4,(lh+3)//4
pa=draw(programs["PYRAMID_FAST"],pw,ph,{"image":la},step)
pb=draw(programs["PYRAMID_FAST"],pw,ph,{"image":lb},step)
cw,ch=(w+47)//48,(h+47)//48
mw,mh=(w+23)//24,(h+23)//24
fw,fh=(w+7)//8,(h+7)//8
def flow(x,y,lx,ly,px,py):
    cam=draw(programs["CAMERA"],1,1,{"a":px,"b":py},step,nearest=True)
    coarse=draw(programs["MOTION"],cw,ch,{"a":px,"b":py,"camera":cam},step,extra={"uPatch":(1/pw,1/ph)},nearest=True)
    mid=draw(programs["MID"],mw,mh,{"a":lx,"b":ly,"seed":coarse,"camera":cam},step,extra={"uPatch":(2/lw,2/lh),"uSeedStep":(1/cw,1/ch)},nearest=True)
    return draw(programs["REFINE"],fw,fh,{"a":x,"b":y,"seed":mid},step,pixel=(1/w,1/h),extra={"uSeedStep":(1/mw,1/mh)})
fa=flow(ta,tb,la,lb,pa,pb);fbwd=flow(tb,ta,lb,la,pb,pa)
actual=synth(fa,fbwd,.5,(fw,fh))
print("motion regression: blend MAE",baseline,"known-flow MAE",err(mid,truth),"single-side MAE",err(one,truth),"full-pipeline MAE",err(actual,truth))
# The full pipeline must at least improve this known translation; never pass
# merely because RGB is different or the frame counter increased.
assert err(actual,truth)<baseline,"optical flow failed to improve synthetic translation"

# A second known camera translation with a fractional midpoint; independently
# moving opaque object tests local motion instead of globally shifting the HUD.
def scene(dx,object_dx):
    data=bytearray(image(dx))
    for y in range(32,64):
        for x in range(44+object_dx,68+object_dx):
            v=190+40*((x-object_dx+y)%2);i=(y*w+x)*4;data[i:i+4]=bytes((v,70,30,255))
    return bytes(data)
def pipeline(a,b):
    global ta,tb
    ta,tb=texture(w,h,a),texture(w,h,b)
    la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h));lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
    pa=draw(programs["PYRAMID_FAST"],pw,ph,{"image":la},step);pb=draw(programs["PYRAMID_FAST"],pw,ph,{"image":lb},step)
    return synth(flow(ta,tb,la,lb,pa,pb),flow(tb,ta,lb,la,pb,pa),.5,(fw,fh))
for first,second,expected,label in [(image(0),image(5),image(2.5),"fractional camera"),(scene(0,0),scene(8,-6),scene(4,-3),"camera and moving object")]:
    result=pipeline(first,second);blended=bytes(round((x+y)/2) for x,y in zip(first,second));e=err(result,expected);ref=err(blended,expected)
    print(label,"MAE",e,"blend",ref)
    assert e<ref,label+" failed to improve reference blend"

# Exercise actual EASU -> RCAS render targets with the same crop and output
# uniforms as SuperResolution. Quality 0 performs only the ordinary output draw.
easu=program((path/"EASU.frag").read_text())
output=program((path/"OUTPUT.frag").read_text())
post=program((path/"POST.frag").read_text())
ident=[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]
def render(pixels,sw=18,sh=12,dw=27,dh=18,q=0,sat=1,grade=0,crop=ident,matrix=ident,only_easu=False):
    source=texture(sw,sh,pixels)
    if only_easu or q and dw>=sw*crop[0] and dh>=sh*crop[5] and (dw>sw*crop[0] or dh>sh*crop[5]):
        source=draw(easu,dw,dh,{"image":source},(1/sw,1/sh),matrices={"uMatrix":matrix,"uCrop":crop},nearest=True)
        if only_easu:return read(source,dw,dh)
        sw,sh=dw,dh
        crop=matrix=ident
    strength=2**(-.5*(5-q)) if q else 0
    return read(draw(output,dw,dh,{"image":source},(1/sw,1/sh),
        matrices={"uMatrix":matrix,"uCrop":crop},extra={"uOutputStep":(crop[0]/dw,crop[5]/dh)},
        floats={"uQuality":strength,"uSat":sat,"uPost":grade}),dw,dh)
color=bytes((74,128,180,255))*18*12
grades=set()
for preset in range(6):
    expected=read(draw(post,27,18,{"image":texture(18,12,color)},(0,0),floats={"uPost":preset}),27,18)
    if preset==0:assert expected==bytes((74,128,180,255))*27*18,"disabled grade is not identity"
    else:grades.add(expected[:3])
    for q in (0,1,5):
        assert max(abs(a-b) for a,b in zip(expected,render(color,q=q,grade=preset)))<=1,"postprocessing output differs"
assert len(grades)==5,"presets must be distinct"
for rgb in [(0,0,0,255),(255,255,255,255),(40,120,200,255),(255,0,128,255)]:
    for q in (0,1,3,5):
        assert max(abs(a-b) for a,b in zip(render(bytes(rgb)*18*12,q=q),bytes(rgb)*27*18))<=1,"flat field or invalid RCAS denominator"
# EASU must dering within the source neighborhood; RCAS may legitimately
# extend local extrema to restore contrast, but is bounded by the RGB range.
for diagonal in (False,True):
    edge=bytes(v for y in range(12) for x in range(18) for v in ((32,32,32,255) if x<(y+3 if diagonal else 9) else (224,224,224,255)))
    for dw,dh in ((27,18),(36,24),(40,18)):
        result=render(edge,dw=dw,dh=dh,only_easu=True)
        assert min(result[0::4])>=31 and max(result[0::4])<=225,"EASU deringing"
        assert any(48<v<208 for v in result[0::4]),"subpixel edge remains smooth"
        if not diagonal:assert result[4*3]==32 and result[4*(dw-3)]==224,"edge orientation"
# RCAS levels change the actual frame, at native size and after EASU.
texels=bytes(v for y in range(48) for x in range(72)
    for v in (lambda a:(a,a,a,255))(round(126+13*math.sin(x*.63)+9*math.cos(y*.79))))
def detail_energy(values,dw,dh):
    return sum(abs(values[y*dw+x]-values[y*dw+x-1]) for y in range(2,dh-2) for x in range(2,dw-2))
for dw,dh in ((72,48),(108,72),(120,72)):
    levels=[detail_energy(render(texels,72,48,dw,dh,q=i)[0::4],dw,dh) for i in range(6)]
    print("FSR detail energy",dw,dh,levels)
    assert all(a<b for a,b in zip(levels[1:],levels[2:])) and levels[-1]>levels[0]*1.05,"RCAS stops should increase detail"
# The live quality diagnostic must compile and report real RCAS changes.
quality_probe=program((path/"QUALITY_PROBE.frag").read_text())
def quality_metrics(data,sw,sh,strength,generated=0):
    return read(draw(quality_probe,32,18,{"image":texture(sw,sh,data)},(1/sw,1/sh),
        matrices={"uMatrix":ident,"uCrop":ident},extra={"uOutputStep":(1/sw,1/sh)},
        floats={"uQuality":strength,"uGenerated":generated}),32,18)
flat=quality_metrics(color,18,12,1.)
assert max(flat[0::4])<=1 and not any(flat[1::4]),"flat image quality diagnostics"
neutral=quality_metrics(texels,72,48,0.)
assert not any(neutral[0::4]) and not any(neutral[1::4]),"disabled RCAS diagnostics"
enhanced=quality_metrics(texels,72,48,1.)
generated=quality_metrics(texels,72,48,1.,1.)
assert sum(enhanced[0::4])>0 and sum(generated[0::4])<=sum(enhanced[0::4]),"generated RCAS limiter diagnostics"
# EASU vs bilinear on independently supersampled edges.
def halfplane(w,h,slope,offset):
    n=8
    return bytes(v for y in range(h) for x in range(w)
        for gray in [round(32+192*sum((x+(i+.5)/n)/w >= slope*(y+(j+.5)/n)/h+offset for i in range(n) for j in range(n))/(n*n))]
        for v in (gray,gray,gray,255))
def image_error(data,reference):
    return sum(abs(a-b) for a,b in zip(data[0::4],reference[0::4]))
easu_error=bilinear_error=0
for slope,offset in ((.3,.13),(.6,.3),(1,.5),(-1,.5),(1.5,.13)):
    src=halfplane(72,48,slope,offset);truth=halfplane(108,72,slope,offset)
    base=image_error(render(src,72,48,108,72),truth)
    reconstructed=image_error(render(src,72,48,108,72,only_easu=True),truth)
    print("EASU edge",slope,offset,reconstructed,base)
    easu_error+=reconstructed;bilinear_error+=base
assert easu_error<bilinear_error,"EASU must improve aggregate edge reconstruction over bilinear"
# Exact 1:1 passthrough, independent color, crop and producer orientation.
source=bytes(v for y in range(12) for x in range(18) for v in ((x*13+y*3)%256,(x*7+y*17)%256,(x*19+y*11)%256,255))
assert render(source,dw=18,dh=12)==source,"native neutral passthrough"
for q in (0,1,5):
    assert render(color,sat=1.2,q=q)!=render(color,q=q),"saturation independent of quality"
for iw,ih,ox,oy in ((12,8,2,4),(12,10,2,0)):
    pixels=bytes(v for y in range(12) for x in range(18) for v in ((40,120,200,255) if ox<=x<ox+iw and oy<=y<oy+ih else (0,0,0,255)))
    crop=[iw/18,0,0,0,0,ih/12,0,0,0,0,1,0,ox/18,oy/12,0,1]
    for q in (0,1,5):
        assert max(abs(a-b) for a,b in zip(render(pixels,q=q,crop=crop),bytes((40,120,200,255))*27*18))<=1,"cropped edges"
flip=[1,0,0,0,0,-1,0,0,0,0,1,0,0,1,0,1]
flipped=b"".join(source[y*18*4:(y+1)*18*4] for y in reversed(range(12)))
for q in (0,1,3,5):
    assert max(abs(a-b) for a,b in zip(render(source,q=q,matrix=flip),render(flipped,q=q)))<=1,"direct/ring orientation mismatch"
bypass=program((path/"OUTPUT_BYPASS.frag").read_text())
for sat in (1.,1.2):
    for grade in (0,1,5):
        actual=read(draw(bypass,27,18,{"image":texture(18,12,color)},(1/18,1/12),matrices={"uMatrix":ident,"uCrop":ident},floats={"uSat":sat,"uPost":grade}),27,18)
        expected=render(color,q=0,sat=sat,grade=grade)
        assert max(abs(a-b) for a,b in zip(actual,expected))<=1,"specialized quality bypass equivalence"
print("Two-pass FSR EASU/RCAS, stops, color and crop regressions passed")
sgsr=program((path/"SGSR.frag").read_text())
sgsr_probe=program((path/"SGSR_PROBE.frag").read_text())
def gsr_render(pixels,sw=18,sh=12,dw=27,dh=18,q=1.,sat=1.,grade=0.,generated=0.,crop=ident,matrix=ident,pid=sgsr):
    return read(draw(pid,dw,dh,{"image":texture(sw,sh,pixels)},(1/sw,1/sh),
        matrices={"uMatrix":matrix,"uCrop":crop},
        floats={"uQuality":q,"uSat":sat,"uPost":grade,"uGenerated":generated}),dw,dh)
for rgb in [(0,0,0,255),(255,255,255,255),(74,128,180,255)]:
    flat=bytes(rgb)*18*12
    assert max(abs(a-b) for a,b in zip(gsr_render(flat),bytes(rgb)*27*18))<=1,"SGSR flat field"
assert gsr_render(color,sat=1.2)!=gsr_render(color),"SGSR saturation"
detail=bytes(v for y in range(12) for x in range(18) for v in (80+(x%3)*36,80+(x%3)*36,80+(x%3)*36,255))
assert gsr_render(detail,q=0.)!=gsr_render(detail,q=1.),"SGSR reconstructs detail"
assert gsr_render(detail,q=.25)!=gsr_render(detail,q=1.),"SGSR quality slider"
gsr_levels=[gsr_render(detail,q=2**(-.5*(5-i))) for i in range(1,6)]
assert len(set(gsr_levels))==5,"all five SGSR levels must differ"
gsr_neutral=gsr_render(detail,q=0.)
gsr_full=gsr_levels[-1]
gsr_generated=gsr_render(detail,q=1.,generated=1.)
assert sum(abs(a-b) for a,b in zip(gsr_full,gsr_neutral))>sum(abs(a-b) for a,b in zip(gsr_levels[0],gsr_neutral)),"maximum quality has stronger effect"
assert sum(abs(a-b) for a,b in zip(gsr_generated,gsr_neutral))<=sum(abs(a-b) for a,b in zip(gsr_full,gsr_neutral)),"generated detail protected"
assert not any(gsr_render(detail,q=0.,pid=sgsr_probe)[0::4]),"SGSR probe bypass"
assert sum(gsr_render(detail,pid=sgsr_probe)[0::4])>0,"SGSR probe measures reconstruction"
print("SGSR shader, flat fields, quality, saturation and diagnostic passed")

# The runtime only skips a pair when the full RGB grid is equal. Check the
# production comparison shader including a single one-code-value RGB change.
identity=program((path/"IDENTITY.frag").read_text())
iw,ih=128,96
original=bytes((17,83,121,255))*(iw*ih)
modified=bytearray(original);modified[4*(iw*47+63)+2]^=1
def compare_images(first,second):
    inputs={"a":texture(iw,ih,first),"b":texture(iw,ih,second)}
    for tid in inputs.values():
        g("BindTexture",None,U,U)(0x0DE1,tid)
        for k in (0x2801,0x2800):g("TexParameteri",None,U,U,I)(0x0DE1,k,0x2600)
    return inputs
same=compare_images(original,original);different=compare_images(original,modified)
for inputs,expected in ((same,0),(different,1)):
    mask=read(draw(identity,iw,ih,inputs,(1/iw,1/ih),clear=True),iw,ih)
    assert sum(mask[i]!=0 for i in range(0,len(mask),4))==expected,"exact RGB identity"
# Where Mesa exposes GLES3, test the same occlusion query and disabled color
# writes used in production. Synchronous result retrieval is test-only.
version=g("GetString",C.c_char_p,U)(0x1F02)
if version and version.startswith(b"OpenGL ES 3"):
    q=U();g("GenQueries",None,I,C.POINTER(U))(1,C.byref(q))
    for inputs,expected in ((same,0),(different,1)):
        g("ColorMask",None,C.c_ubyte,C.c_ubyte,C.c_ubyte,C.c_ubyte)(0,0,0,0)
        g("BeginQuery",None,U,U)(0x8C2F,q.value)
        draw(identity,iw,ih,inputs,(1/iw,1/ih))
        g("EndQuery",None,U)(0x8C2F)
        result=U();g("GetQueryObjectuiv",None,U,U,C.POINTER(U))(q.value,0x8866,C.byref(result))
        g("ColorMask",None,C.c_ubyte,C.c_ubyte,C.c_ubyte,C.c_ubyte)(1,1,1,1)
        assert bool(result.value)==bool(expected),"identity occlusion query"
    g("DeleteQueries",None,I,C.POINTER(U))(1,C.byref(q))
    assert g("GetError",U)()==0
# Verify packed brightness is lossless at the original 512x256 grid.
packed=program((path/"PACKED_CROP.frag").read_text())
cw,ch=512,256
source=bytearray()
for y in range(ch):
    for x in range(cw):
        source.extend(((x*13+y*7)%256,(x*3+y*19)%256,(x*23+y*5)%256,255))
matrix=(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1)
packed_bytes=read(draw(packed,cw//4,ch,{"image":texture(cw,ch,source)},(0,0),matrices={"m":matrix}),cw//4,ch)
assert packed_bytes==bytes(max(source[i:i+3]) for i in range(0,len(source),4)),"packed crop brightness mismatch"
print("Exact RGB shader and packed border readback passed")
