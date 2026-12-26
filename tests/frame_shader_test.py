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
attrs=(I*13)(0x3033,1,0x3040,0x40,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038)
config=P(); count=I()
assert fn(egl,"eglChooseConfig",U,P,C.POINTER(I),C.POINTER(P),I,C.POINTER(I))(display,attrs,C.byref(config),1,C.byref(count)) and count.value
surface=fn(egl,"eglCreatePbufferSurface",P,P,P,C.POINTER(I))(display,config,(I*5)(0x3057,128,0x3056,96,0x3038))
context=fn(egl,"eglCreateContext",P,P,P,P,C.POINTER(I))(display,config,None,(I*3)(0x3098,3,0x3038))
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
vertex300=shader(0x8B31,"#version 300 es\nin vec2 pos;out highp vec2 vUV;void main(){gl_Position=vec4(pos,0.,1.);vUV=pos*.5+.5;}")
def program(source):
    pid=g("CreateProgram",U)();frag=shader(0x8B30,source)
    attach=g("AttachShader",None,U,U);attach(pid,vertex300 if source.startswith('#version 300 es') else vertex);attach(pid,frag)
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
    g("Uniform2f",None,I,F,F)(loc("uOutputSize"),w,h)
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
# The phone runs ES3; test the actual explicit-LOD variants, not legacy GLSL.
names=("LUMA","PYRAMID","PYRAMID_FAST","CAMERA","MOTION","MID","REFINE","SYNTH","SIMPLE_SYNTH")
legacy={name:program((path/(name+".frag")).read_text()) for name in names}
programs={name:program((path/(name+"_ES3.frag")).read_text()) if name!="SIMPLE_SYNTH" else legacy[name] for name in names}
# Production stage-2 descriptor, bounded four-level search, smoothing and scene shaders.
new_fg={name:program((path/(name+".frag")).read_text()) for name in ("FEATURES_ES3","SEARCH_ES3","SMOOTH_ES3","SCENE_ES3")}
def stage2_levels(src,w,h):
    levels=[]
    for level in range(4):
        ww=max(1,(w+(2<<level)-1)//(2<<level));hh=max(1,(h+(2<<level)-1)//(2<<level))
        src=draw(new_fg["FEATURES_ES3"],ww,hh,{"image":src},(1/ww,1/hh),floats={"uSource":float(level==0)})
        levels.append((src,ww,hh))
    return levels
def stage2_flow(a,b,w,h):
    seed=None
    for level in reversed(range(4)):
        at,ww,hh=a[level];bt,_,_=b[level];gw=(ww+3)//4;gh=(hh+3)//4
        seed=draw(new_fg["SEARCH_ES3"],gw,gh,{"a":at,"b":bt,"seed":at if seed is None else seed},(4/w,4/h),extra={"uLevelStep":(1/ww,1/hh)},floats={"uSeeded":float(level!=3),"uFine":float(level==0)},nearest=True)
    return draw(new_fg["SMOOTH_ES3"],gw,gh,{"field":seed},(1/gw,1/gh),extra={"uMotionPixels":(4.,4.)},nearest=True),gw,gh
tw,th=128,96
def stage2_pattern(dx,light):
    return bytes(c for y in range(th) for x in range(tw) for c in (lambda v:(v,v,v,255))(40+((max(0,x-dx)*17+y*23+(max(0,x-dx)//5)*(y//7)*11)%120)+light))
p0=stage2_levels(texture(tw,th,stage2_pattern(0,0)),tw,th)
p1=stage2_levels(texture(tw,th,stage2_pattern(0,32)),tw,th)
same,gw,gh=stage2_flow(p0,p0,tw,th)
pixels=read(same,gw,gh)
assert all(abs(pixels[i]-128)<=1 and abs(pixels[i+1]-128)<=1 for i in range(0,len(pixels),4)),"stage2 static motion"
# Uniform additive light must not create coherent motion across the field.
light,gw,gh=stage2_flow(p0,p1,tw,th)
pixels=read(light,gw,gh)
inside_pixels=[(y*gw+x)*4 for y in range(2,gh-2) for x in range(2,gw-2)]
assert sum(abs(pixels[i]-128)<=2 and abs(pixels[i+1]-128)<=2 for i in inside_pixels)>=len(inside_pixels)*.75,"stage2 exposure motion"
black=stage2_levels(texture(tw,th,bytes((0,0,0,255))*tw*th),tw,th)
white=stage2_levels(texture(tw,th,bytes((255,255,255,255))*tw*th),tw,th)
for p,q,expected in ((p0,p0,0),(black,white,255)):
    cut=read(draw(new_fg["SCENE_ES3"],1,1,{"a":p[3][0],"b":q[3][0]},(1.,1.)),1,1)[0]
    assert cut==expected,"stage2 scene cut"
# A textured nonperiodic horizontal translation must produce positive forward
# and negative backward motion in the interior, not just a successful shader compile.
def moving_pattern(dx):
    return bytes(c for y in range(th) for x in range(tw)
                 for c in (lambda v:(v,v,v,255))(round(120+28*math.sin((x-dx)*.21+y*.17)+32*math.cos((x-dx)*.13-y*.31)+22*math.sin((x-dx)*.41-y*.07))))
m0=stage2_levels(texture(tw,th,moving_pattern(0)),tw,th)
m1=stage2_levels(texture(tw,th,moving_pattern(8)),tw,th)
for first,second,sign in ((m0,m1,1),(m1,m0,-1)):
    motion,gw,gh=stage2_flow(first,second,tw,th)
    data=read(motion,gw,gh)
    accepted=[(data[(y*gw+x)*4]-128)*sign for y in range(2,gh-2) for x in range(3,gw-3)
              if data[(y*gw+x)*4+2]>51]
    assert accepted and sum(v>0 for v in accepted)>=len(accepted)*.6,("stage2 motion direction",sign,accepted)
# Flat dark noise is not valid motion; do not resurrect it in the smoother.
flat_a=stage2_levels(texture(tw,th,bytes(c for y in range(th) for x in range(tw) for c in (lambda v:(v,v,v,255))(6+(x+y)%3))),tw,th)
flat_b=stage2_levels(texture(tw,th,bytes(c for y in range(th) for x in range(tw) for c in (lambda v:(v,v,v,255))(18+(x+y+1)%3))),tw,th)
flat,gw,gh=stage2_flow(flat_a,flat_b,tw,th)
data=read(flat,gw,gh)
assert all(abs(data[i]-128)<=1 and abs(data[i+1]-128)<=1 and data[i+2]==0 for i in range(0,len(data),4)),"flat dark noise must have zero flow/confidence"
field=bytearray(bytes((128,128,255,40))*9)
field[16]=140
out=read(draw(new_fg["SMOOTH_ES3"],3,3,{"field":texture(3,3,bytes(field))},(1/3,1/3),extra={"uMotionPixels":(4.,4.)},nearest=True),3,3)
assert abs(out[16]-128)<=1,"isolated 12px outlier must follow eight coherent neighbours"
field[18]=0
out=read(draw(new_fg["SMOOTH_ES3"],3,3,{"field":texture(3,3,bytes(field))},(1/3,1/3),extra={"uMotionPixels":(4.,4.)},nearest=True),3,3)
assert out[18]==0,"smoothing must not invent confidence"
print("Stage 2 gradient/Census static, exposure, scene, motion and outlier checks passed")
# Compile the production compute variant on the same GLES 3.1+ implementation.
compute_pid=g("CreateProgram",U)()
compute_shader=shader(0x91B9,(path/"SYNTH_ES31.comp").read_text())
g("AttachShader",None,U,U)(compute_pid,compute_shader)
g("LinkProgram",None,U)(compute_pid)
compute_ok=I()
g("GetProgramiv",None,U,U,C.POINTER(I))(compute_pid,0x8B82,C.byref(compute_ok))
if not compute_ok.value:
    buf=C.create_string_buffer(8192)
    g("GetProgramInfoLog",None,U,I,C.POINTER(I),P)(compute_pid,len(buf),None,buf)
    raise AssertionError(buf.value.decode())
def compute_texture(w,h):
    tid=U();g("GenTextures",None,I,C.POINTER(U))(1,C.byref(tid));g("BindTexture",None,U,U)(0x0DE1,tid.value)
    for k,v in [(0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F)]:g("TexParameteri",None,U,U,I)(0x0DE1,k,v)
    g("TexStorage2D",None,U,I,U,I,I)(0x0DE1,1,0x8058,w,h)
    assert g("GetError",U)()==0
    return tid.value
def compute_synth(out,w,h,inputs,step,phase,field,fallback=False,scene_valid=False):
    g("BindFramebuffer",None,U,U)(0x8D40,0)
    g("UseProgram",None,U)(compute_pid)
    loc=lambda name:g("GetUniformLocation",I,U,C.c_char_p)(compute_pid,name.encode())
    for i,(name,tid) in enumerate(inputs.items()):
        g("ActiveTexture",None,U)(0x84C0+i);g("BindTexture",None,U,U)(0x0DE1,tid);g("Uniform1i",None,I,I)(loc(name),i)
    g("Uniform2f",None,I,F,F)(loc("uStep"),*step)
    g("Uniform2f",None,I,F,F)(loc("uOutputSize"),w,h)
    g("Uniform2f",None,I,F,F)(loc("uFieldSize"),*field)
    g("Uniform1f",None,I,F)(loc("uPhase"),phase)
    g("Uniform1f",None,I,F)(loc("uFallback"),float(fallback))
    g("Uniform1f",None,I,F)(loc("uSceneValid"),float(scene_valid))
    g("MemoryBarrier",None,U)(0x20)
    bind_image=g("BindImageTexture",None,U,U,I,C.c_ubyte,I,U,U)
    bind_image(0,out,0,0,0,0x88B9,0x8058)
    g("DispatchCompute",None,U,U,U)((w+7)//8,(h+7)//8,1)
    g("MemoryBarrier",None,U)(0x20|0x8|0x400)
    bind_image(0,0,0,0,0,0x88B9,0x8058)
    assert g("GetError",U)()==0
    return out
# Current runtime synthesis: test both actual production variants before running
# the unchanged historical absolute-luma regression suite below.
def fp16_field(dx,confidence,w=4,h=4):
    tid=U();g("GenTextures",None,I,C.POINTER(U))(1,C.byref(tid));g("BindTexture",None,U,U)(0x0DE1,tid.value)
    for k,v in ((0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F)):
        g("TexParameteri",None,U,U,I)(0x0DE1,k,v)
    values=(F*(w*h*4))(*([(128+dx*4)/255,128/255,confidence,1.]*w*h))
    g("TexImage2D",None,U,I,I,I,I,I,U,U,P)(0x0DE1,0,0x881A,w,h,0,0x1908,0x1406,values)
    assert g("GetError",U)()==0,"RGBA16F linear field allocation"
    return tid.value
def rgb_equal(result,expected,tolerance=1):
    return max(abs(v-e) for i,(v,e) in enumerate(zip(result,expected)) if i%4!=3)<=tolerance
def actual_synth(a,b,f,bw,w,h,t,fallback=False,cut=False):
    inputs={"a":a,"b":b,"forwardFlow":f,"backwardFlow":bw}
    if cut:inputs["scene"]=texture(1,1,bytes((255,0,0,255)))
    step=(4/w,4/h)
    frag=read(draw(programs["SYNTH"],w,h,inputs,step,t,floats={"uFallback":float(fallback),"uSceneValid":float(cut)}),w,h)
    out=compute_texture(w,h);compute_synth(out,w,h,inputs,step,t,(4,4),fallback,cut)
    actual=read(out,w,h)
    if not rgb_equal(frag,actual,2):
        mismatches=[(i//4%w,i//4//w,frag[i],actual[i],frag[i//4*4+3],actual[i//4*4+3]) for i in range(len(frag)) if i%4==0 and abs(frag[i]-actual[i])>2]
        raise AssertionError(("new compute/fragment RGB disagreement",w,h,t,len(mismatches),mismatches[:12]))
    return frag
def pattern(dx,light):
    return bytes(c for y in range(th) for x in range(tw)
                 for c in (lambda v:(v,v,v,255))(round(42+12*math.sin((x-dx)*.21+y*.17)+15*math.cos((x-dx)*.13-y*.31)+9*math.sin((x-dx)*.41-y*.07))+light))
aa,bb=pattern(0,0),pattern(8,18)
at,bt=texture(tw,th,aa),texture(tw,th,bb)
f,bw=fp16_field(2,1.),fp16_field(-2,1.)
missing=fp16_field(0,0.)
bad=fp16_field(29,1.)
region_now=[(y*tw+x)*4 for y in range(12,th-12) for x in range(20,tw-20)]
def mae_now(actual,expected):
    return sum(abs(actual[i]-expected[i]) for i in region_now)/len(region_now)
for t in (0.,.25,.499,.5,.75,1.):
    for forward,backward,deadline,cut in ((missing,missing,False,False),(f,bw,True,False),(f,bw,False,True),(bad,bad,False,False),(f,f,False,False)):
        result=actual_synth(at,bt,forward,backward,tw,th,t,deadline,cut)
        assert rgb_equal(result,aa if t==0. or ((deadline or cut) and t<.5) else bb),"local unreliable motion uses latest; cut/deadline uses nearest"
    result=actual_synth(at,bt,f,bw,tw,th,t)
    expected=pattern(8*t,round(18*t))
    nearest=aa if t<.5 else bb
    assert mae_now(result,expected)<=1.5,("trusted dark moving geometry with exposure change",t,mae_now(result,expected))
    if 0.<t<1.:assert mae_now(result,expected)<mae_now(nearest,expected),"motion must beat nearest"
    assert result[0::4]==result[1::4]==result[2::4],"new synthesis introduced tint"
# Single valid direction: project it, do not mix it with an untrusted surface.
one=actual_synth(at,bt,f,missing,tw,th,.5)
assert mae_now(one,pattern(4,0))<=1.5,"forward-only occlusion geometry"
one=actual_synth(at,bt,missing,bw,tw,th,.5)
assert mae_now(one,pattern(4,18))<=1.5,"backward-only occlusion geometry"
# Test actual gradient/Census estimates followed by linearly filtered synthesis.
at,bt=texture(tw,th,moving_pattern(0)),texture(tw,th,moving_pattern(8))
ff,gw,gh=stage2_flow(m0,m1,tw,th);rr,_,_=stage2_flow(m1,m0,tw,th)
for field in (ff,rr):
    g("BindTexture",None,U,U)(0x0DE1,field)
    for k in (0x2801,0x2800):g("TexParameteri",None,U,U,I)(0x0DE1,k,0x2601)
result=actual_synth(at,bt,ff,rr,tw,th,.5)
expected=moving_pattern(4)
print("Gradient/Census runtime MAE",mae_now(result,expected),"nearest",mae_now(moving_pattern(8),expected),flush=True)
assert mae_now(result,expected)<mae_now(moving_pattern(8),expected),"gradient/Census runtime pipeline must improve nearest"
assert result[0::4]==result[1::4]==result[2::4],"gradient runtime introduced tint"
# Partial workgroups and actual capture sizes: fallback writes every pixel.
for cw,ch in ((131,97),(1296,600),(1568,720),(1303,601)):
    left,right=bytes((21,21,21,255))*cw*ch,bytes((87,87,87,255))*cw*ch
    cta,ctb=texture(cw,ch,left),texture(cw,ch,right)
    for t in (.25,.5):
        result=actual_synth(cta,ctb,missing,missing,cw,ch,t)
        assert rgb_equal(result,right),"local fallback incomplete workgroups or phase reversal"
print("Gradient/Census synthesis: real fragment/compute, linear FP16, shadows, occlusion, fallback and partial workgroups passed")

# Historical tests exercise the previous LUMA/MOTION/REFINE pipeline and its
# intentionally different blend contract. Keep that reference out of the APK.
import re
legacy_source=(pathlib.Path(__file__).parent/"legacy_synth.frag").read_text()
legacy_es3="#version 300 es\n#define fgSample(s,p) textureLod(s,p,0.0)\n"+legacy_source.replace("varying vec2 vUV;","in highp vec2 vUV;out highp vec4 fgColor;").replace("texture2D(","fgSample(").replace("gl_FragColor","fgColor")
programs["SYNTH"]=program(legacy_es3)
legacy_compute="#version 310 es\n#define fgSample(s,p) textureLod(s,p,0.0)\nprecision highp float;precision highp int;layout(local_size_x=8,local_size_y=8) in;layout(rgba8,binding=0) writeonly uniform highp image2D fgOutput;\n"+legacy_source.replace("varying vec2 vUV;","vec2 vUV;").replace("texture2D(","fgSample(").replace("void main(){","void main(){ivec2 pixel=ivec2(gl_GlobalInvocationID.xy);ivec2 size=imageSize(fgOutput);if(any(greaterThanEqual(pixel,size)))return;vUV=(vec2(pixel)+.5)/vec2(size);")
legacy_compute=re.sub(r"gl_FragColor=([^;]+);",r"imageStore(fgOutput,pixel,\1);",legacy_compute)
compute_pid=g("CreateProgram",U)()
g("AttachShader",None,U,U)(compute_pid,shader(0x91B9,legacy_compute))
g("LinkProgram",None,U)(compute_pid)
ok=I();g("GetProgramiv",None,U,U,C.POINTER(I))(compute_pid,0x8B82,C.byref(ok))
assert ok.value,"historical compute link"
print("Historical luma/refine shader reference checks")

# Historical Global Motion path: one displacement per pair for every output phase.
# Exercise the simple Blend path at the odd capture width used by the device.
odd_w,odd_h=1303,17
first=bytes(v for y in range(odd_h) for x in range(odd_w) for v in ((x*13+y*71)%256,(x*7+y*41)%256,(x*3+y*17)%256,255))
second=bytes(v for y in range(odd_h) for x in range(odd_w) for v in ((x*19+y*11)%256,(x*5+y*83)%256,(x*23+y*3)%256,255))
for phase in (0.,.5,1.):
    actual=read(draw(programs["SIMPLE_SYNTH"],odd_w,odd_h,{"a":texture(odd_w,odd_h,first),"b":texture(odd_w,odd_h,second)},(1/odd_w,1/odd_h),phase),odd_w,odd_h)
    assert all(abs(actual[i]-round(first[i]*(1-phase)+second[i]*phase))<=1 for i in range(len(actual)) if i%4!=3),"odd-width RGB blend regression"
# Exact capture-to-ring transfer at the odd width reported by Adreno.
rgba_copy=program((path/"RGBA_COPY_ES3.frag").read_text())
copy_identity=(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1)
copy_flip=(1,0,0,0,0,-1,0,0,0,0,1,0,0,1,0,1)
copy_src=texture(odd_w,odd_h,first)
for matrix,expected in ((copy_identity,first),(copy_flip,b"".join(first[y*odd_w*4:(y+1)*odd_w*4] for y in reversed(range(odd_h))))):
    actual=read(draw(rgba_copy,odd_w,odd_h,{"image":copy_src},(1/odd_w,1/odd_h),matrices={"uMatrix":matrix}),odd_w,odd_h)
    assert actual==expected,"exact RGBA capture ring copy"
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
# Exercise full output coverage, repeated writes and the texture-fetch barrier.
compute_out=compute_texture(w,h)
compute_inputs={"a":ta,"b":tb,"forwardFlow":fwd,"backwardFlow":bwd}
for t in (0.,.25,.5,.75,1.,.5):
    expected=synth(fwd,bwd,t)
    compute_synth(compute_out,w,h,compute_inputs,step,t,(4,4))
    actual=read(compute_out,w,h)
    assert max(abs(actual[i]-expected[i]) for i in range(len(actual)) if i%4!=3)<=2,"compute/fragment RGB disagreement"
    sampled=read(draw(rgba_copy,w,h,{"image":compute_out},step,matrices={"uMatrix":copy_identity}),w,h)
    assert all(sampled[i]==actual[i] for i in range(len(actual)) if i%4!=3),"compute output not visible to texture fetch"
# Non-multiple workgroup edges and both current capture sizes: every pixel
# must be written, including the final partial workgroup. Distinct grayscale
# endpoints make missing rows, stale storage or RGB corruption observable.
for cw,ch in ((131,97),(1296,600),(1568,720),(1920,1080),(1303,601)):
    cta=texture(cw,ch,bytes((21,21,21,255))*cw*ch)
    ctb=texture(cw,ch,bytes((87,87,87,255))*cw*ch)
    zero=constant_flow(0,0)
    out=compute_texture(cw,ch)
    inputs={"a":cta,"b":ctb,"forwardFlow":zero,"backwardFlow":zero}
    for t,value in ((0.,21),(.5,54),(1.,87),(0.,21)):
        compute_synth(out,cw,ch,inputs,(4/cw,4/ch),t,(4,4))
        rgba=read(out,cw,ch)
        assert rgba[0::4]==bytes((value,))*cw*ch and rgba[1::4]==rgba[0::4] and rgba[2::4]==rgba[0::4],"compute incomplete or stale output"
one=synth(fwd,constant_flow(-2,0),.5);assert err(one,truth)<baseline*.85,("independent forward direction",err(one,truth),baseline)
# Inject a single stale texel at each extreme, including the sky and partial tiles.
trace_program=program((path/"TILE_TRACE.frag").read_text())
def trace_tiles(pixels,base,width,height,kind,ratio=0.):
    return read(draw(trace_program,64,8,{"image":pixels,"a":base,"b":base},(1.,1.),
                     matrices={"uMatrix":copy_identity},floats={"kind":kind,"ratio":ratio}),64,8)
for x,y in ((0,0),(130,96),(75,90)):
    original=bytes((180,180,180,255))*131*97
    bad=bytearray(original)
    off=(y*131+x)*4
    bad[off:off+3]=bytes(3)
    old=texture(131,97,original)
    test=texture(131,97,bytes(bad))
    for mode in (0,1):
        trace=trace_tiles(test,old,131,97,mode)
        assert max(trace[0::4])==180 and max(trace[1::4])==180
        assert sum(v!=0 for v in trace[0::4])==1
        if mode==0:assert max(trace[2::4])==180
assert max(trace_tiles(constant_flow(2,255),constant_flow(-2,255),4,4,2,1.)[1::4])==0
assert max(trace_tiles(constant_flow(2,255),constant_flow(2,255),4,4,2,1.)[1::4])>=15
print("Full texture diagnostic, partial workgroups and drift detection passed")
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
assert err(clipped,blend)<1.,"search-limit vectors must retain the requested time"
# With no trusted correspondence, a uniform exposure change follows time.
dark=bytes((15,15,15,255))*w*h;light=bytes((235,235,235,255))*w*h
ta,tb=texture(w,h,dark),texture(w,h,light)
untrusted=synth(constant_flow(0,0),constant_flow(0,0),.5)
assert err(untrusted,bytes((125,125,125,255))*w*h)<1.,"untrusted exposure midpoint"
medium_a=bytes((80,80,80,255))*w*h;medium_b=bytes((145,145,145,255))*w*h
ta,tb=texture(w,h,medium_a),texture(w,h,medium_b)
assert err(synth(constant_flow(0,0),constant_flow(0,0),.5),bytes((113,113,113,255))*w*h)<=1.,"moderate exposure midpoint"
# Nonzero vectors below the confidence threshold must not create a band at any phase.
weak=texture(4,4,b"".join(bytes((136,128,c,255))*4 for c in (0,32,32,0)))
for phase in (.25,.4,.5,.75):
    weak_result=synth(weak,weak,phase)
    assert max(weak_result[0::4])-min(weak_result[0::4])<=1,("weak-flow band",phase)
# One confident sample among four must not promote the unsupported tiles
# to near-perfect confidence (old result ~0.97 vs 0.25).
field_src=legacy_es3.split("void main(){",1)[0]
field_probe=program(field_src+"void main(){float c=field(forwardFlow,vec2(.5),vec3(.5)).b;fgColor=vec4(c,c,c,1.);}")
sparse_field=texture(2,2,bytes((128,128,255,128))+bytes((128,128,0,128))*3)
coverage=read(draw(field_probe,1,1,{"forwardFlow":sparse_field},step,extra={"uFieldSize":(2,2)}),1,1)[0]
assert 62<=coverage<=65,("unsupported tile confidence",coverage)
# Invert a known nonuniform affine flow, not a constant translation. The
# reported anchor, sampled vector and projected display coordinate must agree.
# A smooth expansion/compression has an analytic inverse at every phase.
inverse_probe=program(field_src+"void main(){vec2 p;float geom;vec3 m=inverseField(forwardFlow,a,b,vUV,uPhase,p,geom);vec2 r=(p-vUV)/uStep+uPhase*decode(m);fgColor=vec4(p.x,geom,min(1.,length(r)),1.);}")
flat_guide=texture(w,h,bytes((128,128,128,255))*w*h)
for slope in (16.,-16.):
    affine_field=texture(16,2,bytes(c for y in range(2) for x in range(16)
        for c in (round(128+4*slope*((x+.5)/16-.5)),128,255,128)))
    for phase in (.25,.5,.75):
        values=read(draw(inverse_probe,8,1,{"forwardFlow":affine_field,"a":flat_guide,"b":flat_guide},step,phase,extra={"uFieldSize":(16,2)}),8,1)
        for x in range(2,6):
            z=(x+.5)/8
            expected=(z+phase*slope*step[0]*.5)/(1.+phase*slope*step[0])
            actual=values[4*x]/255.
            assert abs(actual-expected)<=.012,("nonuniform inverse anchor",slope,phase,x,actual,expected)
            assert values[4*x+2]<=55,("inverse reprojection residual",slope,phase,x,values[4*x+2])
            assert values[4*x+1]>=220,("valid affine motion rejected",slope,phase,x,values[4*x+1])
# Equal and opposite vectors may describe different surfaces. Common lighting
# and motion evidence are legal only when both endpoint anchors coincide.
ownership_probe=program(field_src+"void main(){vec2 pa=vec2(.4,.5),pb=pa+vec2(2.,0.)*uStep;vec2 offset=vec2(uPhase,0.)*uStep;float trust=sameTrajectory(pa,pb,pb+offset,pa+offset);fgColor=vec4(trust,trust,trust,1.);}")
for displacement,lo,hi in ((0.,254,255),(.75,126,129),(2.,0,1)):
    trust=read(draw(ownership_probe,1,1,{},step,displacement),1,1)[0]
    assert lo<=trust<=hi,("cross-surface motion evidence",displacement,trust)
# Exercise the production evidence-transfer function, not just its ownership predicate.
evidence_probe=program(field_src+"void main(){vec2 pa=vec2(.4,.5),pb=pa+vec2(2.,0.)*uStep;vec2 offset=vec2(uPhase,0.)*uStep;float own=sameTrajectory(pa,pb,pb+offset,pa+offset);vec2 ab=shareMotionEvidence(.8,0.,.75,own),ba=shareMotionEvidence(0.,.8,.75,own);fgColor=vec4(ab.y,ba.x,ab.x,ba.y);}")
for displacement,lo,hi in ((0.,152,154),(.75,75,78),(2.,0,1)):
    rgb=read(draw(evidence_probe,1,1,{},step,displacement),1,1)
    assert all(lo<=v<=hi for v in rgb[:2]),("foreign trajectory acquired motion evidence",displacement,list(rgb))
    assert all(203<=v<=205 for v in rgb[2:]),("independent evidence lost",displacement,list(rgb))
# The deadline fallback must use actual endpoint RGB at each phase.
fa_color=bytes((18,72,130,255))*w*h
fb_color=bytes((160,30,22,255))*w*h
fallback_inputs={"a":texture(w,h,fa_color),"b":texture(w,h,fb_color),"forwardFlow":sparse_field,"backwardFlow":sparse_field}
for t in (.15,.35,.65,.85):
    expected=bytes(round(x*(1-t)+y*t) for x,y in zip(fa_color,fb_color))
    fallback_frag=read(draw(programs["SYNTH"],w,h,fallback_inputs,step,t,extra={"uFieldSize":(2,2)},floats={"uFallback":1.}),w,h)
    compute_synth(compute_out,w,h,fallback_inputs,step,t,(2,2),True)
    for result in (fallback_frag,read(compute_out,w,h)):
        assert max(abs(result[i]-expected[i]) for i in range(len(result)) if i%4!=3)<=1,"deadline fallback uses wrong RGB/phase"
    g("UseProgram",None,U)(programs["SYNTH"])
    g("Uniform1f",None,I,F)(g("GetUniformLocation",I,U,C.c_char_p)(programs["SYNTH"],b"uFallback"),0.)
# Consecutive original/synth/original frames must follow exposure monotonically.
# Repeat the transition in both directions, including dark surfaces.
for start,end in ((8,48),(48,8),(20,21),(21,20),(90,175),(175,90)):
    ta,tb=texture(w,h,bytes((start,start,start,255))*w*h),texture(w,h,bytes((end,end,end,255))*w*h)
    sequence=[start]
    for phase in (.25,.5,.75):
        value=synth(weak,weak,phase)
        expected=(1-phase)*start+phase*end
        assert max(abs(v-expected) for v in value[0::4])<=1,"temporal exposure instability"
        sequence.append(value[0])
    sequence.append(end)
    assert all((y-x)*(end-start)>=0 for x,y in zip(sequence,sequence[1:])),"inter-frame luminance reversal"
# Exercise the rejected-flow early exit on nonuniform RGB, at real display phases.
first=bytes(c for y in range(h) for x in range(w) for c in ((x*3+y)%256,(x+2*y)%256,(2*x+y*3)%256,255))
second=bytes(c for y in range(h) for x in range(w) for c in ((x+2*y)%256,(x*3+y)%256,(x+y*4)%256,255))
ta,tb=texture(w,h,first),texture(w,h,second)
for phase in (.25,.5,.75):
    expected=bytes(round(x*(1-phase)+y*phase) for x,y in zip(first,second))
    compute_synth(compute_out,w,h,{"a":ta,"b":tb,"forwardFlow":weak,"backwardFlow":weak},step,phase,(4,4))
    for actual in (synth(weak,weak,phase),read(compute_out,w,h)):
        assert max(abs(actual[i]-expected[i]) for i in range(len(actual)) if i%4!=3)<=1,"rejected-flow RGB phase regression"
# Color corruption must not be manufactured from a rejected motion pair.
# Equal-luma-ish saturated colors exercise RGB rather than a luminance-only gate.
red=bytes((240,25,25,255))*w*h;green=bytes((25,95,25,255))*w*h
ta,tb=texture(w,h,red),texture(w,h,green)
rejected=synth(constant_flow(30,0),constant_flow(30,0),.5)
assert all(abs(rejected[i+c]-(red[i+c]+green[i+c])/2)<=1 for i in region for c in range(3)),"chromatic rejected-flow temporal fallback"
# Cross the midpoint with unreliable motion in a dark region.
ta,tb=[texture(w,h,bytes((v,v,v,255))*w*h) for v in (4,68)]
missing=constant_flow(0,0)
before,center,after=[synth(missing,missing,t) for t in (.499,.5,.501)]
assert max(err(before,center),err(center,after))<=1.,"midpoint flash"
# A disappearing shadow and simultaneously darkening surroundings must
# share the same temporal coordinate, even outside the old dim threshold.
# Test forward/reverse pairs and the production compute path.
for lo,hi in ((8,72),(35,135),(65,180),(90,220)):
    first=bytes((lo,lo,lo,255))*(w//2)+bytes((hi,hi,hi,255))*(w-w//2)
    second=bytes((hi,hi,hi,255))*(w//2)+bytes((lo,lo,lo,255))*(w-w//2)
    for left,right in ((first*h,second*h),(second*h,first*h)):
        ta,tb=texture(w,h,left),texture(w,h,right)
        for t in (.1,.25,.5,.75,.9):
            expected=bytes(round(x*(1-t)+y*t) for x,y in zip(left,right))
            compute_synth(compute_out,w,h,{"a":ta,"b":tb,"forwardFlow":missing,"backwardFlow":missing},step,t,(4,4))
            for actual in (synth(missing,missing,t),read(compute_out,w,h)):
                assert max(abs(actual[i]-expected[i]) for i in range(len(actual)) if i%4!=3)<=1,"shadow/exposure time reversal"
# A stationary narrow illuminated/shadow stripe is not motion evidence for
# an unrelated source anchor. Inject reciprocal, maximally confident vectors:
# both displaced anchors match their stationary counterparts exactly.
for background,lo,hi in ((20,100,140),(180,70,30),(20,140,100),(180,30,70)):
    def stationary_stripe(value):
        return bytes(c for y in range(h) for x in range(w)
                     for c in ((value if x==w//2 else background),)*3+(255,))
    left,right=stationary_stripe(lo),stationary_stripe(hi)
    ta,tb=texture(w,h,left),texture(w,h,right)
    for dx in (2,-2):
        f,bw=constant_flow(dx,255),constant_flow(-dx,255)
        for t in (.25,.5,.75):
            expected=round((1-t)*lo+t*hi)
            compute_synth(compute_out,w,h,{"a":ta,"b":tb,"forwardFlow":f,"backwardFlow":bw},step,t,(4,4))
            for actual in (synth(f,bw,t),read(compute_out,w,h)):
                for y in range(12,h-12):
                    i=(y*w+w//2)*4
                    assert max(abs(actual[i+c]-expected) for c in range(3))<=1,("foreign-anchor shadow flash",lo,hi,dx,t,actual[i],expected)
# Accepted one-sided motion must interpolate both matched endpoints.
def exposure_ramp(dx, gain):
    return bytes(c for y in range(h) for x in range(w)
                 for c in (60+4*((x-dx)%32)+gain,)*3+(255,))
left,right=exposure_ramp(0,0),exposure_ramp(8,10)
ramp_region=[(y*w+x)*4 for y in range(16,h-16) for x in range(32,w-32) if 10<=x%32<=29]
for first,second,dx in ((left,right,2),(right,left,-2)):
    ta,tb=texture(w,h,first),texture(w,h,second)
    expected=bytes(round((x+y)/2) for x,y in zip(first,second))
    for f,bw in ((constant_flow(dx,255),constant_flow(-dx,0)),
                 (constant_flow(dx,0),constant_flow(-dx,255))):
        actual=synth(f,bw,.5)
        active=[i for i in ramp_region if (actual[i+3]&7)>=3]
        assert len(active)>len(ramp_region)//4,"exposure regression must exercise accepted flow"
        assert max(abs(actual[i]-expected[i]) for i in active)<=2,"visibility changed exposure time"
        compute_synth(compute_out,w,h,{"a":ta,"b":tb,"forwardFlow":f,"backwardFlow":bw},step,.5,(4,4))
        computed=read(compute_out,w,h)
        assert max(abs(computed[i]-expected[i]) for i in active)<=2,"compute visibility changed exposure time"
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
assert g("GetUniformLocation",I,U,C.c_char_p)(programs["REFINE"],b"uSeedStep")>=0,"missing refinement seed step"
def flow(x,y,lx,ly,px,py,history=None,detail=1.,urgent=False):
    cam=draw(programs["CAMERA"],1,1,{"a":px,"b":py},step,nearest=True)
    coarse=draw(programs["MOTION"],cw,ch,{"a":px,"b":py,"camera":cam},step,extra={"uPatch":(1/pw,1/ph)},nearest=True)
    mid=draw(programs["MID"],mw,mh,{"a":lx,"b":ly,"seed":coarse,"camera":cam},step,extra={"uPatch":(2/lw,2/lh)},floats={"uUrgent":float(urgent)},nearest=True)
    return draw(programs["REFINE"],fw,fh,{"a":x,"b":y,"seed":mid,"scene":cam,"previousBack":history[0] if history else mid,"previousForward":history[1] if history else mid},step,floats={"uHistory":history[2] if history else 0.,"uDetail":detail},pixel=(1/w,1/h),extra={"uSeedStep":(1/mw,1/mh)})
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
def pipeline(a,b,t=.5):
    global ta,tb
    ta,tb=texture(w,h,a),texture(w,h,b)
    la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h));lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
    pyramid=programs["PYRAMID_FAST" if lw==4*pw and lh==4*ph else "PYRAMID"]
    pa=draw(pyramid,pw,ph,{"image":la},step);pb=draw(pyramid,pw,ph,{"image":lb},step)
    return synth(flow(ta,tb,la,lb,pa,pb),flow(tb,ta,lb,la,pb,pa),t,(fw,fh))
for first,second,expected,label in [(image(0),image(5),image(2.5),"fractional camera"),(scene(0,0),scene(8,-6),scene(4,-3),"camera and moving object")]:
    result=pipeline(first,second);blended=bytes(round((x+y)/2) for x,y in zip(first,second));e=err(result,expected);ref=err(blended,expected)
    print(label,"MAE",e,"blend",ref)
    assert e<ref,label+" failed to improve reference blend"
    if label=="camera and moving object":assert e<9.0,"moving foreground boundary regression"

# Geometry must not drift when the same textured surface changes illumination.
# A brightness ramp gives the old absolute-difference search a tempting
# false horizontal displacement; the nonperiodic texture identifies the
# stationary surface. Check the estimated flow itself, not just output RGB.
def lit_surface(exposure):
    return bytes(c for y in range(h) for x in range(w)
                 for c in (35+x+((x*x+3*y*y+5*x*y)%17)+exposure,)*3+(255,))
def measured_flow(first,second,history=None,detail=1.,as_texture=False,urgent=False):
    atex,btex=texture(w,h,first),texture(w,h,second)
    al=draw(programs["LUMA"],lw,lh,{"image":atex},(1/w,1/h))
    bl=draw(programs["LUMA"],lw,lh,{"image":btex},(1/w,1/h))
    ap=draw(programs["PYRAMID_FAST"],pw,ph,{"image":al},step)
    bp=draw(programs["PYRAMID_FAST"],pw,ph,{"image":bl},step)
    field=flow(atex,btex,al,bl,ap,bp,history,detail,urgent)
    return field if as_texture else read(field,fw,fh)
for first,second in ((lit_surface(0),lit_surface(12)),(lit_surface(12),lit_surface(0))):
    field=measured_flow(first,second)
    core=[(y*fw+x)*4 for y in range(2,fh-2) for x in range(3,fw-3)]
    vectors=[math.hypot((field[i]-128)*.25,(field[i+1]-128)*.25) for i in core]
    print("stationary changing illumination: mean flow",sum(vectors)/len(vectors))
    assert sum(vectors)/len(vectors)<.65,"illumination produced false geometric motion"
    output=pipeline(first,second)
    expected=bytes(round((x+y)/2) for x,y in zip(first,second))
    assert err(output,expected)<1.5,"stationary illumination changed texture geometry"

# Multiplicative exposure on a stationary textured surface must not invent RGB motion.
gain_first=lit_surface(0)
gain_second=bytes(round(v*.72) if i%4!=3 else v for i,v in enumerate(gain_first))
gain_field=measured_flow(gain_first,gain_second)
assert sum(abs(gain_field[i]-128) for i in range(len(gain_field)) if i%4<2)/(len(gain_field)/2)<3., "gain change produced false geometry"
gain_mid=pipeline(gain_first,gain_second)
gain_expected=bytes(round((x+y)/2) if i%4!=3 else 255 for i,(x,y) in enumerate(zip(gain_first,gain_second)))
assert err(gain_mid,gain_expected)<2., "gain change altered stationary texture"
assert gain_mid[0::4]==gain_mid[1::4]==gain_mid[2::4], "gain compensation corrupted RGB"
# Sky, including the top and bottom rows. An additive exposure step
# on a featureless surface must not invent a displacement along the ramp.
for slope in (0,.25):
    sky=bytes(c for y in range(h) for x in range(w) for c in (round(74+slope*y),round(125+slope*y),round(184+slope*y),255))
    dusk=bytes(v if i%4==3 else v-14 for i,v in enumerate(sky))
    result=pipeline(sky,dusk)
    assert max(abs(result[i]-(sky[i]-7)) for i in range(len(sky)) if i%4<3)<=1,"sky exposure squares"
    field=measured_flow(sky,dusk)
    assert max(abs(field[i]-128) for i in range(len(field)) if i%4<2)<=1,"arbitrary sky vector"
# Hairline foreground over a moving, textured background and changing visibility.
def strands(dx):
    data=bytearray(image(dx))
    for y in range(10,h-10):
        for start in range(32,90,7):
            x=start+dx+(y//11)%3
            k=4*(y*w+x)
            data[k:k+4]=bytes((18,18,18,255))
    return bytes(data)
first,second,expected=strands(0),strands(4),strands(2)
hair=[i for i in region if expected[i]==18]
result=pipeline(first,second)
reference=bytes(round((x+y)/2) for x,y in zip(first,second))
assert sum(abs(result[i]-18) for i in hair)<sum(abs(reference[i]-18) for i in hair),"thin lines lost"
assert result[0::4]==result[1::4]==result[2::4]
# A previous pair with a different duration is only a prediction.
# Compare multiple consecutive pairs with the exact translated midpoint.
history=None
for k in range(14):
    left=image(4*k);right=image(4*k+4)
    detail=1.-.035*k
    fa=measured_flow(left,right,history,detail,True)
    reverse=(history[0],history[1],-history[2]) if history else None
    fbwd=measured_flow(right,left,reverse,detail,True)
    ta,tb=texture(w,h,left),texture(w,h,right)
    result=synth(fa,fbwd,.5,(fw,fh))
    assert err(result,image(4*k+2))<2.0,"history drift"
    history=(fbwd,fa,1.)
for ratio in (.6,1.,1.5):
    injected=(constant_flow(-18,255),constant_flow(18,255),ratio)
    assert measured_flow(image(0),image(4),injected)==measured_flow(image(0),image(4)),"foreign vector inherited"
late=measured_flow(image(0),image(4),history,0.,urgent=True)
assert sum(abs(late[i]-132)<=1 for i in core)>len(core)*.75,"late path lost motion"
# A given source pair must yield identical fields independent of its deadline.
for shift in (-18,5,21):
    first,second=image(0),image(shift)
    assert measured_flow(first,second,urgent=True)==measured_flow(first,second,urgent=False),"deadline changed pair geometry"
# A hard cut must invalidate the alpha eligibility of the next predictor.
cut=bytes(v if i%4==3 else (20 if (i//4)%w<w//2 else 240) for i,v in enumerate(image(0)))
cut_field=measured_flow(image(0),cut,history)
assert max(cut_field[3::4])==0,"scene cut retained predictor"
# Runtime is pair-only: camera disagreement must not erase the spatial guide.
# The source is nonuniform, and the same cut with history retains its marker.
pair_only_cut=measured_flow(image(0),cut)
assert min(pair_only_cut[3::4])>0 and max(pair_only_cut[3::4])-min(pair_only_cut[3::4])>16,"pair-only luminance guide erased by camera disagreement"
print("Sky, moving strands, temporal history, variable flow budget and cut passed")
# Track a dim moving texture with the real motion search and refinement.
shadow=pipeline(image(0,.04),image(2,.04))
shadow_error=err(shadow,image(1,.04))
print("moving shadow MAE",shadow_error)
assert shadow_error<.05,"lost motion in a dark texture"

# Regression: the rejected-flow path used to reveal the next dark frame
# by t=.5, producing 8,16,16,24,24 instead of a gradual five-step fade.
def gray(v):
    return bytes((v,v,v,255))*w*h
for low,high in [(8,16),(16,24),(24,16),(16,8),(8,32),(32,8)]:
    result=pipeline(gray(low),gray(high))
    assert max(abs(result[i]-(low+high)/2) for i in region)<=1,"uneven dark fade"
    for t in (.1,.25,.4,.6,.75,.9):
        val=synth(missing,missing,t)
        assert abs(val[region[0]]-((1-t)*low+t*high))<=1,"shadow fallback phase"
grain=bytes(v for y in range(h) for x in range(w) for v in ((19,)*3+(255,) if (x+y)%2 else (13,)*3+(255,)))
noisy=pipeline(gray(16),grain)
assert max(abs(noisy[i]-16) for i in region)<=2,"grain jumped to next frame"
def shadow_edge(x):
    return (bytes((32,32,32,255))*x+bytes((8,8,8,255))*(w-x))*h
edge_mid=pipeline(shadow_edge(50),shadow_edge(58))
assert err(edge_mid,shadow_edge(54))<.5,"moving shadow lost its warp"
# A weak shadow edge may blend instead of warping. The visual contract is
# bounded brightness, no reverse flash, and better motion than blend overall.
# Keep the stricter midpoint and dark-texture motion regressions above.
shadow_motion_error=shadow_blend_error=0.
for shift in (0, 4, 8):
    first,second=shadow_edge(44+shift),shadow_edge(52+shift)
    previous=first
    for t in (.25,.5,.75,1.):
        sample=pipeline(first,second,t)
        expected=shadow_edge(44+shift+round(8*t))
        reference=bytes(round(x*(1-t)+y*t) for x,y in zip(first,second))
        actual_error,blend_error=err(sample,expected),err(reference,expected)
        print("fractional shadow",shift,t,"motion",actual_error,"blend",blend_error)
        assert actual_error<=blend_error+1.,"fractional shadow worse than local blend"
        assert min(sample[0::4])>=8 and max(sample[0::4])<=32,"shadow luminance excursion"
        assert sample[0::4]==sample[1::4]==sample[2::4],"moving shadow RGB corruption"
        assert all(sample[i]+2>=previous[i] for i in region),"moving shadow reversed brightness"
        shadow_motion_error+=actual_error
        shadow_blend_error+=blend_error
        previous=sample
assert shadow_motion_error<shadow_blend_error,"fractional motion must improve on blend overall"

# Attribute a single contaminated source to its two neighboring pairs.
clean=[image(x,.15) for x in (0,2,4)]
bad=bytearray(clean[1])
for y in range(20,54):
    bad[4*w*y:4*(w*y+87)]=bytes([(0,255,0,255),(255,0,255,255),(255,255,255,255)][y//6%3])*87
band_area=[4*(w*y+x) for y in range(22,52) for x in range(3,83)]
def tinted(frame):
    return sum(abs(frame[i+1]-(frame[i]+frame[i+2])/2)>=64 for i in band_area)
assert tinted(bad)==1600
for a0,b0 in zip(clean,clean[1:]):
    assert tinted(pipeline(a0,b0))==0,"tint in clean pair"
contaminated=[pipeline(clean[0],bytes(bad)),pipeline(bytes(bad),clean[2])]
for mid_bad in contaminated:
    assert all(max(mid_bad[i:i+3])-min(mid_bad[i:i+3])<=1 for i in region
               if i//(4*w)>70),"band propagated outside the affected area"
print("Shadow ramps, grain, moving edge and injected-band counts",*[tinted(f) for f in contaminated])

# Repeated texture can alias on 1/16 luma even for a pure horizontal pan.
# Check every whole-pixel displacement, including nonmultiples of four.
worst=0.
for dx in range(16,41):
    for direction in (-1,1):
        shift=dx*direction
        trial=pipeline(image(0),image(shift))
        expected=image(shift/2)
        interior=[abs(trial[i]-expected[i]) for i in region if 32<=i//4%w<w-32]
        mae=sum(interior)/len(interior)
        worst=max(worst,mae)
        assert mae<3. and sum(e>=60 for e in interior)<len(interior)*.02,("pan error",shift,mae)
print("16..40 px bidirectional pans, worst mean error",worst)

# Rejected flow must not create block edges in a uniform exposure change.
dim=image(0,.15)
bright=bytes(v if i%4==3 else v+150 for i,v in enumerate(dim))
lift=pipeline(dim,bright)
assert max(abs(lift[i]-lift[i+4]) for i in region)<8,"false edge during brightness change"
ta,tb=texture(w,h,dim),texture(w,h,bright)
for phase in (.25,.4,.5,.75):
    reference=synth(constant_flow(0,0),constant_flow(0,0),phase)
    mixed=texture(4,4,bytes(v for i in range(16) for v in (128+((i%4)*9),128,0,255)))
    rejected=synth(mixed,mixed,phase)
    assert max(abs(rejected[i]-reference[i]) for i in region)<=1,"rejected motion changes exposure"

# Single-pass source detail filter, actual GLES shader.
output=program((path/"OUTPUT.frag").read_text())
post=program((path/"POST.frag").read_text())
ident=[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]
quality_strengths=[float(v) for v in (path/"QUALITY_STRENGTHS.txt").read_text().splitlines()]
def render(pixels,sw=18,sh=12,dw=27,dh=18,q=0,sat=1,grade=0,crop=ident,matrix=ident,strength=None):
    source=texture(sw,sh,pixels)
    return read(draw(output,dw,dh,{"image":source},(1/sw,1/sh),
        matrices={"uMatrix":matrix,"uCrop":crop},
        floats={"uQuality":quality_strengths[q] if strength is None else strength,"uSat":sat,"uPost":grade}),dw,dh)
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
        assert max(abs(a-b) for a,b in zip(render(bytes(rgb)*18*12,q=q),bytes(rgb)*27*18))<=1,"flat field or invalid detail filter"
# High-contrast edges keep bilinear smoothing and never overshoot.
for diagonal in (False,True):
    edge=bytes(v for y in range(12) for x in range(18) for v in ((32,32,32,255) if x<(y+3 if diagonal else 9) else (224,224,224,255)))
    for dw,dh in ((27,18),(36,24),(40,18)):
        for q in (1,5):
            result=render(edge,dw=dw,dh=dh,q=q)
            assert min(result[0::4])>=31 and max(result[0::4])<=225,"local deringing"
            assert any(48<v<208 for v in result[0::4]),"subpixel edge remains smooth"
            if not diagonal:assert result[4*3]==32 and result[4*(dw-3)]==224,"edge orientation"
# Each level changes moderate detail and increases its deviation from neutral.
texels=bytes(v for y in range(48) for x in range(72)
    for v in (lambda a:(a,a,a,255))(round(126+25*math.sin(x*.88)+16*math.cos(y*.79))))
for dw,dh in ((72,48),(108,72)):
    neutral=render(texels,72,48,dw,dh)
    levels=[render(texels,72,48,dw,dh,q=i) for i in range(1,6)]
    assert len(set(levels))==5,"all five levels distinct"
    distances=[sum(abs(a-b) for a,b in zip(neutral,level)) for level in levels]
    assert all(a<b for a,b in zip(distances,distances[1:])),"detail strength increases"
    old_max=render(texels,72,48,dw,dh,strength=1.)
    assert distances[-1]>sum(abs(a-b) for a,b in zip(neutral,old_max)),"maximum quality did not increase"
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
print("Single-pass adaptive detail, color, crop and orientation regressions passed")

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

# Phone capture has 1303 visible RGBA pixels in a 5376-byte row. Padding
# is magenta to make any leak into the grayscale motion pair obvious.
if version and version.startswith(b"OpenGL ES 3"):
    w,h,stride=1303,600,5376
    lw,lh=(w+3)//4,(h+3)//4
    pw,ph=(lw+3)//4,(lh+3)//4
    cw,ch=(w+47)//48,(h+47)//48
    mw,mh=(w+23)//24,(h+23)//24
    fw,fh=(w+7)//8,(h+7)//8
    step=(1/lw,1/lh)
    # Repeat the same uploaded original through the production output shader.
    # No bright or dark line may appear between the two static edges.
    for bg,edge in ((8,255),(8,52),(165,3)):
        rows=[bytes([v,v,v,255])*w for v in (bg,edge)]
        data=b"".join(rows[int(y in (296,304))] for y in range(h))
        src=texture(w,h,data)
        for i in range(3):
            frame=read(draw(output,w,h,{"image":src},(1/w,1/h),matrices={"uMatrix":flip,"uCrop":ident},
                            floats={"uQuality":1.,"uSat":1.,"uPost":0.}),w,h)
            if i==0: first_output=frame
            assert frame==first_output,"repeat changed original"
            assert frame[299*w*4:300*w*4]==rows[0],"new stripe on repeated frame"
    print("1303x600 repeated original, shadows and highlights passed")
    def padded_input(dx, staged=False):
        pattern=b"".join(bytes((v,v,v,255)) for v in range(10,102))*16
        rows=[pattern[4*i:4*(i+w)] for i in ((y*13+dx)%92 for y in range(h))]
        data=bytes((255,0,255,255))*(stride//4-w)
        raw=data.join(rows)  # No padding beyond the last visible pixel.
        tex=texture(w,h)
        if staged:
            target=0x88EC  # GL_PIXEL_UNPACK_BUFFER
            buffer=U()
            g("GenBuffers",None,I,C.POINTER(U))(1,C.byref(buffer))
            bind=g("BindBuffer",None,U,U)
            bind(target,buffer.value)
            row=w*4
            g("BufferData",None,U,C.c_ssize_t,P,U)(target,row*h,None,0x88E0)
            mapped=g("MapBufferRange",P,U,C.c_ssize_t,C.c_ssize_t,U)(target,0,row*h,0x0002)
            assert mapped,"pixel unpack buffer mapping"
            for y in range(h):
                C.memmove(mapped+y*row,raw[y*stride:y*stride+row],row)
            assert g("UnmapBuffer",C.c_ubyte,U)(target)
            g("TexSubImage2D",None,U,I,I,I,I,I,U,U,P)(0x0DE1,0,0,0,w,h,0x1908,0x1401,None)
            bind(target,0)
            g("DeleteBuffers",None,I,C.POINTER(U))(1,C.byref(buffer))
            assert g("GetError",U)()==0
            assert read(tex,w,h)==b"".join(rows),"PBO upload included padding or changed pixels"
            return tex
        store=g("PixelStorei",None,U,I)
        store(0x0CF5,1)
        store(0x0CF2,stride//4)
        try:
            g("TexSubImage2D",None,U,I,I,I,I,I,U,U,P)(0x0DE1,0,0,0,w,h,0x1908,0x1401,C.c_char_p(raw))
            assert g("GetError",U)()==0
        finally:
            store(0x0CF2,0)
            store(0x0CF5,4)
        assert read(tex,w,h)==b"".join(rows),"padded RGBA upload changed pixels"
        return tex
    ta,tb=padded_input(0,staged=True),padded_input(24,staged=True)
    for source,dx in ((ta,0),(tb,24)):
        assert read(source,w,h)==read(padded_input(dx),w,h),"PBO and direct uploads disagree"

    # Same framebuffer copy and vertical flip as GpuNative.copyBuffer.
    # This verifies the GLES part only. Android imports require a device.
    original=read(ta,w,h)
    copied=texture(w,h)
    dest=U()
    g("GenFramebuffers",None,I,C.POINTER(U))(1,C.byref(dest))
    g("BindFramebuffer",None,U,U)(0x8CA9,dest.value)
    g("FramebufferTexture2D",None,U,U,U,U,I)(0x8CA9,0x8CE0,0x0DE1,copied,0)
    assert g("CheckFramebufferStatus",U,U)(0x8CA9)==0x8CD5
    g("BlitFramebuffer",None,I,I,I,I,I,I,I,I,U,U)(0,0,w,h,0,h,w,0,0x4000,0x2600)
    assert g("GetError",U)()==0
    assert read(copied,w,h)==b"".join(original[y*w*4:(y+1)*w*4] for y in reversed(range(h))),"GPU capture copy changed RGB or orientation"
    g("DeleteFramebuffers",None,I,C.POINTER(U))(1,C.byref(dest))
    print("1303x600 GPU capture blit passed")
    la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h))
    lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
    pa=draw(programs["PYRAMID"],pw,ph,{"image":la},step)
    pb=draw(programs["PYRAMID"],pw,ph,{"image":lb},step)
    fa=flow(ta,tb,la,lb,pa,pb)
    fbwd=flow(tb,ta,lb,la,pb,pa)
    rgb=synth(fa,fbwd,.5,(fw,fh))
    assert rgb[0::4]==rgb[1::4]==rgb[2::4],"colored pixels in grayscale synthesis"
    assert min(rgb[0::4])>=9 and max(rgb[0::4])<=102,"unexpected brightness in synthesis"
    print("1303x600 padded RGBA upload and motion synthesis passed")

    # A faint horizontal boundary must not split rejected blocks into different phases.
    flat=bytes((95,95,95,255))*w*h
    for outside,inside in [((122,122,122),(119,119,119)),((116,116,116),(113,113,113)),((203,95,95),(191,95,95))]:
        rows=[bytes((*color,255))*w for color in (outside,inside)]
        striped=b"".join(rows[1] if h//3<=y<2*h//3 else rows[0] for y in range(h))
        result=pipeline(flat,striped)
        for channel in range(3):
            values=result[channel::4]
            span=max(values)-min(values)
            assert span<=abs(outside[channel]-inside[channel])+1,("amplified band",outside,channel,span)
        print("Rejected motion, red channel range",min(result[0::4]),max(result[0::4]))

    # No boundary exists at rows 280/281 in either input. With geometry
    # rejected, raw flow used to introduce a 110-level jump across the frame.
    for low,high in [((15,15,15),(235,235,235)),((23,222,38),(230,22,195))]:
        rows=[bytes((*color,255))*w for color in (low,high)]
        def moving_bar(center):
            return b"".join(rows[int(abs(y-center)<15)] for y in range(h))
        result=pipeline(moving_bar(297),moving_bar(282))
        for y in (280,281):
            first=result[y*w*4:(y+1)*w*4]
            second=result[(y+1)*w*4:(y+2)*w*4]
            assert max(abs(u-v) for i,(u,v) in enumerate(zip(first,second)) if i%4!=3)<=1,"false motion stripe"

        # Even a high raw confidence cannot validate a mismatched color.
        ta,tb=texture(w,h,rows[0]*h),texture(w,h,rows[1]*h)
        def band_flow(dx):
            return texture(fw,fh,b"".join(bytes((128+dx*4,128,255 if fh//3<=y<2*fh//3 else 0,255))*fw for y in range(fh)))
        forward,backward=band_flow(2),band_flow(-2)
        for t in (.25,.4,.5,.75):
            result=synth(forward,backward,t,(fw,fh))
            for channel in range(3):
                values=result[channel::4]
                assert max(values)-min(values)<=1,("rejected color band",t,channel)
    print("Moving bar and rejected color bands passed")

    # A two-code checker pattern must not change the fallback phase of a whole band.
    for low,high in [((15,)*3,(235,)*3),((235,)*3,(15,)*3),((4,)*3,(58,)*3),((23,222,38),(230,22,195))]:
        a=bytes((*low,255))*w*h
        plain=bytes((*high,255))
        raised=bytes(tuple(c+2 for c in high)+(255,))
        pattern=[(pair*((w+1)//2))[:4*w] for pair in (raised+plain,plain+raised)]
        b=b"".join(pattern[y%2] if 200<=y<400 else plain*w for y in range(h))
        result=pipeline(a,b)
        for channel in range(3):
            values=result[channel::4]
            assert max(values)-min(values)<=3,("texture amplified in fallback",low,high,channel)
    print("Textured exposure, shadow and color bands passed")

    # Exercise the same moving edge at different light levels, with and without grain.
    levels=[(15,235),(4,58),(90,175),(22,144),(60,110),(15,144),
            (90,240),(0,45),(15,90),(5,30),(5,15),(60,89)]
    for low,high in [((lo,)*3,(hi,)*3) for lo,hi in levels]+[((23,222,38),(230,22,195))]:
        rows=[bytes((*color,255))*w for color in (low,high)]
        first=moving_bar(297)
        second=bytearray(moving_bar(282))
        for grain in (False,True):
            if grain:
                for y in range(276,282):
                    for x in range(y%2,w,2):
                        for c in range(3):
                            second[(y*w+x)*4+c]+=2
            result=pipeline(first,second)
            for channel in range(3):
                values=result[280*w*4+channel:283*w*4:4]
                assert max(values)-min(values)<=(3 if grain else 1),("moving stripe",low,high,grain,channel)
    print("Moving textured color and shadow bands passed")
