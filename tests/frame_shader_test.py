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
def draw(pid,w,h,inputs,step,phase=None,pixel=None):
    g("ActiveTexture",None,U)(0x84C0);out=texture(w,h)
    g("BindFramebuffer",None,U,U)(0x8D40,fb.value)
    g("FramebufferTexture2D",None,U,U,U,U,I)(0x8D40,0x8CE0,0x0DE1,out,0)
    assert g("CheckFramebufferStatus",U,U)(0x8D40)==0x8CD5
    g("Viewport",None,I,I,I,I)(0,0,w,h);g("UseProgram",None,U)(pid)
    loc=lambda name:g("GetUniformLocation",I,U,C.c_char_p)(pid,name.encode())
    for i,(name,tid) in enumerate(inputs.items()):
        g("ActiveTexture",None,U)(0x84C0+i);g("BindTexture",None,U,U)(0x0DE1,tid);g("Uniform1i",None,I,I)(loc(name),i)
    g("Uniform2f",None,I,F,F)(loc("uStep"),*step)
    if pixel:g("Uniform2f",None,I,F,F)(loc("uPixel"),*pixel)
    if phase is not None:g("Uniform1f",None,I,F)(loc("uPhase"),phase)
    g("EnableVertexAttribArray",None,U)(0);g("VertexAttribPointer",None,U,I,U,U,I,P)(0,2,0x1406,0,0,quad)
    g("DrawArrays",None,U,I,I)(5,0,4)
    assert g("GetError",U)()==0
    return out
def read(t,w,h):
    g("BindFramebuffer",None,U,U)(0x8D40,fb.value)
    g("FramebufferTexture2D",None,U,U,U,U,I)(0x8D40,0x8CE0,0x0DE1,t,0)
    buf=(C.c_ubyte*(w*h*4))();g("ReadPixels",None,I,I,I,I,U,U,P)(0,0,w,h,0x1908,0x1401,buf);return bytes(buf)
path=pathlib.Path(sys.argv[1])
programs={name:program((path/(name+".frag")).read_text()) for name in ("LUMA","MOTION","REFINE","SYNTH")}
w,h=128,96; lw,lh=w//4,h//4;step=(1/lw,1/lh)
def image(dx,brightness=1.):
    b=bytearray()
    for y in range(h):
        for x in range(w):
            z=x-dx
            v=round(brightness*(126+38*math.sin(z*.29+y*.17)+32*math.cos(z*.13-y*.31)+28*math.sin(z*.41-y*.07)))
            v=max(0,min(255,v));b.extend((v,v,v,255))
    return bytes(b)
a,b,truth=image(0),image(8),image(4);ta,tb=texture(w,h,a),texture(w,h,b)
def synth(fwd,bwd,t):
    return read(draw(programs["SYNTH"],w,h,{"a":ta,"b":tb,"forwardFlow":fwd,"backwardFlow":bwd},step,t),w,h)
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
# Exercise real luma, motion and refine stages, not just supplied vectors.
la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h))
lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
def flow(x,y,lx,ly):
    coarse=draw(programs["MOTION"],w//24+1,h//24,{"a":lx,"b":ly},step)
    return draw(programs["REFINE"],w//8,h//8,{"a":x,"b":y,"seed":coarse},step,pixel=(1/w,1/h))
fa=flow(ta,tb,la,lb);fbwd=flow(tb,ta,lb,la)
actual=synth(fa,fbwd,.5)
print("motion regression: blend MAE",baseline,"known-flow MAE",err(mid,truth),"single-side MAE",err(one,truth),"full-pipeline MAE",err(actual,truth))
# The full pipeline must at least improve this known translation; never pass
# merely because RGB is different or the frame counter increased.
assert err(actual,truth)<baseline,"optical flow failed to improve synthetic translation"
