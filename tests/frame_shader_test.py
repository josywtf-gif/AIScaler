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
programs={name:program((path/(name+".frag")).read_text()) for name in ("LUMA","PYRAMID","PYRAMID_FAST","CAMERA","GLOBAL_COST","GLOBAL_PICK","GLOBAL_SYNTH","MOTION","MID","REFINE","SYNTH","SIMPLE_SYNTH")}
# Production Global Motion path: one displacement per pair for every output phase.
def global_pair(first,second,width,height):
    lsize=((width+3)//4,(height+3)//4)
    pixel=(1/width,1/height)
    inputs={"a":texture(width,height,first),"b":texture(width,height,second)}
    def search(pair,seed,radius):
        params={"uRadius":radius}
        scores=draw(programs["GLOBAL_COST"],2*radius+2,2*radius+1,dict(pair,camera=seed),pixel,
                    pixel=pixel,floats=params,nearest=True)
        return draw(programs["GLOBAL_PICK"],1,1,{"scores":scores},pixel,floats=params,nearest=True)
    luma={k:draw(programs["LUMA"],*lsize,{"image":v},pixel) for k,v in inputs.items()}
    camera=search(inputs,search(luma,luma["a"],8),4)
    def frame(t):
        result=draw(programs["GLOBAL_SYNTH"],width,height,dict(inputs,camera=camera),pixel,t,pixel=pixel)
        return read(result,width,height)
    return read(camera,1,1),frame

def pan_scene(width,height,dx,dy):
    data=bytearray()
    for y in range(height):
        for x in range(width):
            p=x-dx;q=y-dy
            value=round(120+40*math.sin(p*.063+q*.029)+31*math.cos(p*.022-q*.106)+32*math.sin(p*.121-q*.013))
            data.extend((value,value,value,255))
    return bytes(data)
for width,height,dx,dy in [(321,181,8,0),(321,181,-5,4),(1303,600,24,-8)]:
    first=pan_scene(width,height,0,0)
    second=pan_scene(width,height,dx,dy)
    m,generated=global_pair(first,second,width,height)
    assert list(m)==[128+dx,128+dy,255,0],("wrong pan",dx,dy,list(m))
    for phase in (.25,.5,.75):
        actual=generated(phase)
        expected=pan_scene(width,height,phase*dx,phase*dy)
        area=range(0,width*height*4,4*13)
        area=[i for i in area if 30<i//4%width<width-30 and 10<i//4//width<height-10]
        mae=sum(abs(actual[i]-expected[i]) for i in area)/len(area)
        raw=sum(abs(first[i]*(1-phase)+second[i]*phase-expected[i]) for i in area)/len(area)
        assert mae<.60*raw,("pan error",dx,dy,phase,mae,raw)

# Repeating textures outside the search window can suggest a false shift.
for dx,dy in [(100,-1),(-98,14)]:
    m,frame=global_pair(pan_scene(641,301,0,0),pan_scene(641,301,dx,dy),641,301)
    assert m[2]==0,("unreliable pan must not warp",dx,dy,list(m))

# A fixed solid HUD over a translating background must stay at the same pixels.
width,height=321,181
def with_hud(dx):
    data=bytearray(pan_scene(width,height,dx,0))
    for y in range(10,30):
        start=(y*width+20)*4
        data[start:start+120]=bytes([240,55,80,255])*30
    return bytes(data)
m,frame=global_pair(with_hud(0),with_hud(12),width,height)
assert abs(m[0]-140)<=1 and m[2]>128,("HUD pan",list(m))
actual=frame(.5)
for y in range(10,30):
    for x in range(20,50):
        i=(y*width+x)*4
        assert actual[i:i+3]==bytes([240,55,80]),"HUD movement"
# Equally bright but differently colored cuts must also select an original.
def solid(rgb):
    return bytes([*rgb,255])*width*height
a0,b0=solid((220,0,0)),solid((0,65,0))
m,frame=global_pair(a0,b0,width,height)
assert m[3]==255,"cut not recognized"
for t,source in [(.33,a0),(.5,b0),(.83,b0)]:
    result=frame(t)
    assert all(result[c::4]==source[c::4] for c in range(3)),"cross-fade on scene cut"
m,frame=global_pair(a0,a0,width,height)
assert m[2:]==bytes([0,0]) and frame(.5)[:3]==a0[:3],"stationary frame"
m,frame=global_pair(solid((20,20,20)),solid((30,30,30)),width,height)
assert m[2:]==bytes([0,0]) and abs(frame(.4)[0]-24)<=1,"unreliable motion must blend"
print("Global motion, adaptive blend, static HUD and scene cuts passed")

# Exercise the simple Blend path at the odd capture width used by the device.
odd_w,odd_h=1303,17
first=bytes(v for y in range(odd_h) for x in range(odd_w) for v in ((x*13+y*71)%256,(x*7+y*41)%256,(x*3+y*17)%256,255))
second=bytes(v for y in range(odd_h) for x in range(odd_w) for v in ((x*19+y*11)%256,(x*5+y*83)%256,(x*23+y*3)%256,255))
for phase in (0.,.5,1.):
    actual=read(draw(programs["SIMPLE_SYNTH"],odd_w,odd_h,{"a":texture(odd_w,odd_h,first),"b":texture(odd_w,odd_h,second)},(1/odd_w,1/odd_h),phase),odd_w,odd_h)
    assert all(abs(actual[i]-round(first[i]*(1-phase)+second[i]*phase))<=1 for i in range(len(actual)) if i%4!=3),"odd-width RGB blend regression"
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
# Nonzero vectors below the confidence threshold must not create a band at any phase.
weak=texture(4,4,b"".join(bytes((136,128,c,255))*4 for c in (0,32,32,0)))
for phase in (.25,.4,.5,.75):
    weak_result=synth(weak,weak,phase)
    assert max(weak_result[0::4])-min(weak_result[0::4])<=1,("weak-flow band",phase)
# Color corruption must not be manufactured from a rejected motion pair.
# Equal-luma-ish saturated colors exercise RGB rather than a luminance-only gate.
red=bytes((240,25,25,255))*w*h;green=bytes((25,95,25,255))*w*h
ta,tb=texture(w,h,red),texture(w,h,green)
rejected=synth(constant_flow(30,0),constant_flow(30,0),.5)
assert all(abs(rejected[i+c]-green[i+c])<=1 for i in region for c in range(3)),"chromatic rejected-flow fallback"
# Cross the midpoint with unreliable motion in a dark region.
ta,tb=[texture(w,h,bytes((v,v,v,255))*w*h) for v in (4,68)]
missing=constant_flow(0,0)
before,center,after=[synth(missing,missing,t) for t in (.499,.5,.501)]
assert max(err(before,center),err(center,after))<=1.,"midpoint flash"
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
def flow(x,y,lx,ly,px,py):
    cam=draw(programs["CAMERA"],1,1,{"a":px,"b":py},step,nearest=True)
    coarse=draw(programs["MOTION"],cw,ch,{"a":px,"b":py,"camera":cam},step,extra={"uPatch":(1/pw,1/ph)},nearest=True)
    mid=draw(programs["MID"],mw,mh,{"a":lx,"b":ly,"seed":coarse,"camera":cam},step,extra={"uPatch":(2/lw,2/lh)},nearest=True)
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
    pyramid=programs["PYRAMID_FAST" if lw==4*pw and lh==4*ph else "PYRAMID"]
    pa=draw(pyramid,pw,ph,{"image":la},step);pb=draw(pyramid,pw,ph,{"image":lb},step)
    return synth(flow(ta,tb,la,lb,pa,pb),flow(tb,ta,lb,la,pb,pa),.5,(fw,fh))
for first,second,expected,label in [(image(0),image(5),image(2.5),"fractional camera"),(scene(0,0),scene(8,-6),scene(4,-3),"camera and moving object")]:
    result=pipeline(first,second);blended=bytes(round((x+y)/2) for x,y in zip(first,second));e=err(result,expected);ref=err(blended,expected)
    print(label,"MAE",e,"blend",ref)
    assert e<ref,label+" failed to improve reference blend"
    if label=="camera and moving object":assert e<9.0,"moving foreground boundary regression"

# Track a dim moving texture with the real motion search and refinement.
shadow=pipeline(image(0,.04),image(2,.04))
shadow_error=err(shadow,image(1,.04))
print("moving shadow MAE",shadow_error)
assert shadow_error<.05,"lost motion in a dark texture"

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
def render(pixels,sw=18,sh=12,dw=27,dh=18,q=0,sat=1,grade=0,crop=ident,matrix=ident):
    source=texture(sw,sh,pixels)
    return read(draw(output,dw,dh,{"image":source},(1/sw,1/sh),
        matrices={"uMatrix":matrix,"uCrop":crop},
        floats={"uQuality":q*.2,"uSat":sat,"uPost":grade}),dw,dh)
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
