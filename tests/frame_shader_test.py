"""Run retained production quality, capture and LSFG scene GLES shaders on Mesa EGL."""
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
# ReShade: grayscale monotonicity, endpoints, restrained shadows, brighter highlights,
# and selective chroma gain without shifting a neutral gray or clipping a blue sky.
def grade_pixel(rgb):
    pixel=bytes((*rgb,255))*18*12
    return tuple(read(draw(post,27,18,{"image":texture(18,12,pixel)},(0,0),floats={"uPost":6}),27,18)[:3])
gray=[grade_pixel((v,v,v)) for v in range(0,256,5)]
assert gray[0]==(0,0,0) and gray[-1]==(255,255,255),"ReShade black/white endpoints"
assert all(r==g==b for r,g,b in gray),"ReShade neutral balance"
assert all(a[0]<=b[0] for a,b in zip(gray,gray[1:])),"ReShade monotonic tone curve"
assert 0<grade_pixel((32,32,32))[0]<=32 and grade_pixel((192,192,192))[0]>192,"ReShade shadow and highlight balance"
for rgb in ((65,120,190),(175,145,85),(105,145,90)):
    graded=grade_pixel(rgb)
    assert max(graded)-min(graded)>=(max(rgb)-min(rgb))*1.10,"ReShade stronger natural vibrance"
    assert 0<min(graded) and max(graded)<255,"ReShade gamut preservation"
# Verify the actual runtime bypass on textured content, crop and flipped input.
for crop in (ident,[.75,0,0,0,0,.75,0,0,0,0,1,0,.125,.125,0,1]):
    for matrix in (ident,flip):
        for sat in (1.,1.2):
            for grade in (0,1,5,6):
                actual=read(draw(bypass,27,18,{"image":texture(18,12,source)},(1/18,1/12),matrices={"uMatrix":matrix,"uCrop":crop},floats={"uSat":sat,"uPost":grade}),27,18)
                expected=render(source,q=0,sat=sat,grade=grade,crop=crop,matrix=matrix)
                assert max(abs(a-b) for a,b in zip(actual,expected))<=1,"textured bypass equivalence"
# Exercise the independent AMD FSR1 path, EASU then RCAS.
easu=program((path/"FSR_EASU.frag").read_text())
rcas=program((path/"FSR_RCAS.frag").read_text())
def fsr(pixels,sw=18,sh=12,dw=27,dh=18,strength=1.,sat=1.,grade=0,crop=ident,matrix=ident):
    original=texture(sw,sh,pixels)
    args={"uMatrix":matrix,"uCrop":crop}
    if strength>0 and dw>=sw*crop[0] and dh>=sh*crop[5] and (dw>sw*crop[0] or dh>sh*crop[5]):
        original=draw(easu,dw,dh,{"image":original},(1/sw,1/sh),matrices=args,floats={"uQuality":strength})
        sw,sh=dw,dh
        args={"uMatrix":ident,"uCrop":ident}
        crop=ident
    return read(draw(rcas,dw,dh,{"image":original},(1/sw,1/sh),extra={"uOutputStep":(crop[0]/dw,crop[5]/dh)},matrices=args,floats={"uQuality":strength,"uSat":sat,"uPost":grade}),dw,dh)
for rgb in ((65,120,190),(175,145,85),(32,32,32),(192,192,192)):
    pixels=bytes((*rgb,255))*18*12
    expected=bytes((*grade_pixel(rgb),255))*27*18
    for strength in (.25,1.):
        assert max(abs(a-b) for a,b in zip(fsr(pixels,strength=strength,grade=6),expected))<=1,"ReShade with FSR1"
for rgb in [(0,0,0,255),(255,255,255,255),(40,120,200,255),(255,0,128,255)]:
    for s in (0.,.01,.5,1.):
        assert max(abs(a-b) for a,b in zip(fsr(bytes(rgb)*18*12,strength=s),bytes(rgb)*27*18))<=1,"FSR flat field"
assert fsr(source,dw=18,dh=12,strength=0)==source,"FSR zero bypass"
for dw,dh in ((72,48),(108,72)):
    neutral=fsr(texels,72,48,dw,dh,strength=0)
    levels=[fsr(texels,72,48,dw,dh,strength=i/5) for i in range(1,6)]
    assert len(set(levels))==5 and levels[-1]!=neutral,"FSR strength isolation"
    assert max(abs(a-b) for a,b in zip(neutral,render(texels,72,48,dw,dh,q=0)))<=1,"FSR neutral equals normal off"
    assert levels[-1]!=render(texels,72,48,dw,dh,q=5),"FSR differs from normal"
for iw,ih,ox,oy in ((12,8,2,4),(12,10,2,0)):
    pixels=bytes(v for y in range(12) for x in range(18) for v in ((40,120,200,255) if ox<=x<ox+iw and oy<=y<oy+ih else (0,0,0,255)))
    crop=[iw/18,0,0,0,0,ih/12,0,0,0,0,1,0,ox/18,oy/12,0,1]
    for s in (.25,1.):
        assert max(abs(a-b) for a,b in zip(fsr(pixels,strength=s,crop=crop),bytes((40,120,200,255))*27*18))<=1,"FSR cropped edges"
for s in (0.,.25,1.):
    assert max(abs(a-b) for a,b in zip(fsr(source,strength=s,matrix=flip),fsr(flipped,strength=s)))<=2,"FSR orientation"
    assert fsr(color,sat=1.2,strength=s)!=fsr(color,strength=s),"FSR independent saturation"
print("Normal and FSR1 quality, color, crop and orientation regressions passed")

version=g("GetString",C.c_char_p,U)(0x1F02)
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
print("Packed border readback passed")

# Phone capture has 1303 visible RGBA pixels in a 5376-byte row. Padding
# is magenta to make any leak into the grayscale motion pair obvious.
if version and version.startswith(b"OpenGL ES 3"):
    w,h,stride=1303,600,5376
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

# The exact production cut/HUD guard is independent of proprietary LSFG modules.
scene=program((path/"LSFG_SCENE.frag").read_text())
sw,sh=64,64
dark=bytes((15,15,15,255))*sw*sh
bright=bytes((235,235,235,255))*sw*sh
mild=bytes((35,35,35,255))*sw*sh
hud=bytearray(dark)
for y in range(29,35):
    for x in range(29,35):
        hud[(y*sw+x)*4:(y*sw+x)*4+4]=bytes((235,235,235,255))
def cut(a,b):
    return read(draw(scene,1,1,{"a":texture(sw,sh,a),"b":texture(sw,sh,b)},(0,0),clear=True),1,1)[0]!=0
assert not cut(dark,dark),"static image must not be a cut"
assert not cut(dark,mild),"small exposure change is not a cut"
assert cut(dark,bright),"hard cut"
assert cut(dark,hud),"abrupt spatially supported center/HUD risk"
point=bytearray(dark)
for y in (31,32):
    for x in (31,32):
        point[(y*sw+x)*4:(y*sw+x)*4+4]=bytes((235,235,235,255))
assert not cut(dark,point),"isolated center point must not veto an otherwise continuous pair"
# Alternating high-contrast strips model a large distributed image displacement.
fast_pan=bytearray(dark)
for y in range(sh):
    for x in range(sw):
        if (x//8)%2==0:
            fast_pan[(y*sw+x)*4:(y*sw+x)*4+4]=bytes((235,235,235,255))
assert cut(dark,fast_pan),"large distributed change must not expose speculative interpolation"
print("LSFG scene discontinuity and center risk guards passed")
# Same-size independent RGBA8 FBOs as LSFG original/native input.
for bw,bh in ((19,13),(64,37)):
    pixels=bytes(v for y in range(bh) for x in range(bw) for v in ((x*13+y*3)%256,(x*7+y*17)%256,(x*19+y*11)%256,(x+y*11)%256))
    src=texture(bw,bh,pixels); dst=texture(bw,bh)
    pair=(U*2)();g("GenFramebuffers",None,I,C.POINTER(U))(2,pair)
    for slot,tex in zip(pair,(src,dst)):
        g("BindFramebuffer",None,U,U)(0x8D40,slot)
        g("FramebufferTexture2D",None,U,U,U,U,I)(0x8D40,0x8CE0,0x0DE1,tex,0)
        assert g("CheckFramebufferStatus",U,U)(0x8D40)==0x8CD5
    g("Disable",None,U)(0x0C11);g("Disable",None,U)(0x0BD0)
    g("BindFramebuffer",None,U,U)(0x8CA8,pair[0]);g("BindFramebuffer",None,U,U)(0x8CA9,pair[1])
    g("BlitFramebuffer",None,I,I,I,I,I,I,I,I,U,U)(0,0,bw,bh,0,0,bw,bh,0x4000,0x2600)
    g("BindFramebuffer",None,U,U)(0x8D40,0)
    assert g("GetError",U)()==0 and read(dst,bw,bh)==pixels,"exact RGBA blit preserves orientation and all channels"
    g("DeleteFramebuffers",None,I,C.POINTER(U))(2,pair)
print("LSFG same-size RGBA framebuffer copy passed")
