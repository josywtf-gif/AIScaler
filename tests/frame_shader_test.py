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
programs={name:program((path/(name+".frag")).read_text()) for name in ("LUMA","PYRAMID","CAMERA","MOTION","MID","REFINE","SYNTH")}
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
# Exercise real luma, motion and refine stages, not just supplied vectors.
la=draw(programs["LUMA"],lw,lh,{"image":ta},(1/w,1/h))
lb=draw(programs["LUMA"],lw,lh,{"image":tb},(1/w,1/h))
pw,ph=(lw+3)//4,(lh+3)//4
pa=draw(programs["PYRAMID"],pw,ph,{"image":la},step)
pb=draw(programs["PYRAMID"],pw,ph,{"image":lb},step)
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
    pa=draw(programs["PYRAMID"],pw,ph,{"image":la},step);pb=draw(programs["PYRAMID"],pw,ph,{"image":lb},step)
    return synth(flow(ta,tb,la,lb,pa,pb),flow(tb,ta,lb,la,pb,pa),.5,(fw,fh))
for first,second,expected,label in [(image(0),image(5),image(2.5),"fractional camera"),(scene(0,0),scene(8,-6),scene(4,-3),"camera and moving object")]:
    result=pipeline(first,second);blended=bytes(round((x+y)/2) for x,y in zip(first,second));e=err(result,expected);ref=err(blended,expected)
    print(label,"MAE",e,"blend",ref)
    assert e<ref,label+" failed to improve reference blend"

# Exercise the exact shared production presentation shader, including the 3:2 upscale.
output=program((path/"OUTPUT.frag").read_text())
post=program((path/"POST.frag").read_text())
ident=[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]
def render(pixels,sw=18,sh=12,dw=24,dh=16,q=0,sat=1,grade=0,crop=ident,matrix=ident,step=None,upscale=False):
    return read(draw(output,dw,dh,{"image":texture(sw,sh,pixels)},step or (1/sw,1/sh),
        matrices={"uMatrix":matrix,"uCrop":crop},floats={"uQuality":q,"uSat":sat,"uPost":grade,"uUpscale":float(upscale)}),dw,dh)
color=bytes((74,128,180,255))*18*12
grades=set()
for preset in range(6):
    expected=read(draw(post,24,16,{"image":texture(18,12,color)},(0,0),floats={"uPost":preset}),24,16)
    if preset==0:assert expected==bytes((74,128,180,255))*24*16,"disabled grade is not identity"
    else:grades.add(expected[:3])
    for upscale in (False,True):
        for q in (0,1):
            assert max(abs(a-b) for a,b in zip(expected,render(color,q=q,grade=preset,upscale=upscale)))<=1,"postprocessing output differs"
assert len(grades)==5,"presets must be distinct"
for rgb in [(0,0,0,255),(255,255,255,255),(40,120,200,255)]:
    for upscale in (False,True):
        for q in (0,.2,1):
            assert max(abs(a-b) for a,b in zip(render(bytes(rgb)*18*12,q=q,upscale=upscale),bytes(rgb)*24*16))<=1,"flat field"
for diagonal in (False,True):
    edge=bytes(v for y in range(12) for x in range(18) for v in ((32,32,32,255) if x<(y+3 if diagonal else 9) else (224,224,224,255)))
    for dw,dh in ((24,16),(27,18)):
        for upscale in (False,True):
            for q in (0,.2,.6,1):
                result=render(edge,dw=dw,dh=dh,q=q,upscale=upscale)
                assert min(result[0::4])>=31 and max(result[0::4])<=225,"no edge overshoot"
                assert any(48<v<208 for v in result[0::4]),"subpixel edge remains smooth"
                if not diagonal:assert result[4*3]==32 and result[4*20]==224,"edge orientation"
# Quality levels must actually increase detail instead of just reporting new settings.
texels=bytes(v for y in range(48) for x in range(72)
    for v in (lambda a:(a,a,a,255))(round(126+13*math.sin(x*.63)+9*math.cos(y*.79))))
def detail_energy(values,dw,dh):
    return sum(abs(values[y*dw+x]-values[y*dw+x-1]) for y in range(2,dh-2) for x in range(2,dw-2))
for dw,dh in ((72,48),(108,72)):
    levels=[render(texels,72,48,dw,dh,q=i/5)[0::4] for i in range(6)]
    energies=[detail_energy(a,dw,dh) for a in levels]
    print("Quality detail energy",dw,dh,energies)
    assert all(a<b for a,b in zip(energies,energies[1:])) and energies[-1]>energies[0]*1.12,"quality should increase detail at every level"
levels=[detail_energy(render(texels,72,48,108,72,q=i/5,upscale=True)[0::4],108,72) for i in range(6)]
print("Reconstructed smooth texture energy",levels)
assert all(a<b for a,b in zip(levels,levels[1:])) and levels[-1]>levels[0]*1.08,"quality must improve subtle texture without oversharpening"
# Regression: local extrema and already saturated channels used to cancel sharpening.
for texture_color in (False,True):
    texels=bytes(v for y in range(24) for x in range(36)
        for v in ((0,100+20*((x+y)%2),255,255) if texture_color else (116+20*((x+y)%2),)*3+(255,)))
    for dw,dh in ((36,24),(54,36)):
        levels=[render(texels,36,24,dw,dh,q=i/5)[1::4] for i in range(6)]
        energies=[detail_energy(a,dw,dh) for a in levels]
        print("Texture extrema",texture_color,dw,dh,energies)
        assert all(a<b for a,b in zip(energies,energies[1:])) and energies[-1]>=energies[0]*1.20,"quality must affect local extrema and saturated textures"
# Compare 3:2 reconstruction with the old bilinear output using independently
# supersampled straight edges at several slopes and subpixel offsets.
def halfplane(w,h,slope,offset):
    n=8
    return bytes(v for y in range(h) for x in range(w)
        for gray in [round(32+192*sum((x+(i+.5)/n)/w >= slope*(y+(j+.5)/n)/h+offset for i in range(n) for j in range(n))/(n*n))]
        for v in (gray,gray,gray,255))
def image_error(data,reference):
    return sum(abs(a-b) for a,b in zip(data[0::4],reference[0::4]))
for slope,offset in ((.3,.13),(.6,.3),(1,.5),(-1,.5),(1.5,.13)):
    src=halfplane(72,48,slope,offset);truth=halfplane(108,72,slope,offset)
    old_error=image_error(render(src,72,48,108,72),truth)
    for q in (0,1):
        actual=render(src,72,48,108,72,q=q,upscale=True)
        error=image_error(actual,truth)
        print("Directional edge",slope,offset,q,error,old_error)
        assert error<old_error*.85,"reconstruction must improve on bilinear even with Quality off"
        assert min(actual[0::4])>=31 and max(actual[0::4])<=225,"bounded straight edge"
# Subtle color texture: Quality works at every level in the reconstructed image.
texels=bytes(v for y in range(24) for x in range(36) for v in (0,100+20*((x+y)%2),255,255))
levels=[detail_energy(render(texels,36,24,54,36,q=i/5,upscale=True)[1::4],54,36) for i in range(6)]
print("Reconstructed texture energy",levels)
assert levels[0]>detail_energy(render(texels,36,24,54,36)[1::4],54,36)*1.1,"default upscale must improve texture"
assert all(a<b for a,b in zip(levels,levels[1:])),"independent Quality levels"
assert levels[-1]>=detail_energy(render(texels,36,24,54,36,q=1)[1::4],54,36),"preserve maximum texture detail"
# Native passthrough and independent saturation; preserve the full RGBA image at neutral settings.
source=bytes(v for y in range(12) for x in range(18) for v in ((x*13+y*3)%256,(x*7+y*17)%256,(x*19+y*11)%256,255))
assert render(source,dw=18,dh=12)==source,"native neutral passthrough"
for upscale in (False,True):
    assert render(color,sat=1.2,upscale=upscale)!=render(color,upscale=upscale),"saturation independent of quality"
# Crop both centrally and at a bottom edge; do not bleed the padding into the filter.
for iw,ih,ox,oy in ((12,8,2,4),(12,10,2,0)):
    pixels=bytes(v for y in range(12) for x in range(18) for v in ((40,120,200,255) if ox<=x<ox+iw and oy<=y<oy+ih else (0,0,0,255)))
    crop=[iw/18,0,0,0,0,ih/12,0,0,0,0,1,0,ox/18,oy/12,0,1]
    for upscale in (False,True):
        for q in (0,1):
            assert max(abs(a-b) for a,b in zip(render(pixels,q=q,crop=crop,upscale=upscale),bytes((40,120,200,255))*24*16))<=1,"cropped edges"
# Direct producer transform (vertical flip) must equal a normalized ring texture.
flip=[1,0,0,0,0,-1,0,0,0,0,1,0,0,1,0,1]
flipped=b"".join(source[y*18*4:(y+1)*18*4] for y in reversed(range(12)))
for upscale in (False,True):
    for q in (0,.6,1):
        assert max(abs(a-b) for a,b in zip(render(source,q=q,matrix=flip,upscale=upscale),render(flipped,q=q,upscale=upscale)))<=1,"direct/ring orientation mismatch"
print("Single-pass spatial upscale, detail, color and crop regressions passed")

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
