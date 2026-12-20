package com.josywtf.aiscaler;

// The crop probe uses normalized margins, independent of source/output resolution.
final class ContentCropPolicy {
    // Four consecutive brightness samples packed into RGBA; preserve the
    // 512x256 detection grid while transferring one byte instead of four.
    static final String PACKED_FRAGMENT="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform highp samplerExternalOES image;uniform mat4 m;"+
        "float value(vec2 p){vec3 c=texture2D(image,(m*vec4(p,0.,1.)).xy).rgb;return max(c.r,max(c.g,c.b));}"+
        "void main(){float d=1./512.;vec2 p=vUV-vec2(1.5*d,0.);gl_FragColor=vec4(value(p),value(p+vec2(d,0.)),value(p+vec2(2.*d,0.)),value(p+vec2(3.*d,0.)));}";
    private ContentCropPolicy(){}
    static boolean centeredInset(int[] bars,int width,int height){
        int left=bars[0],right=bars[1],bottom=bars[2],top=bars[3];
        if(left<width/32||right<width/32||Math.abs(left-right)>width/32||bottom<0||top<0)return false;
        // A uniformly scaled, centered image can be top-aligned. The total
        // horizontal and vertical margins then occupy the same image fraction.
        boolean proportional=Math.abs((left+right)*height-(bottom+top)*width)<=4*width;
        return proportional||(left>=width/16&&right>=width/16);
    }
}
