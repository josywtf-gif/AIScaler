package com.josywtf.aiscaler;

// The crop probe uses normalized margins, independent of source/output resolution.
final class ContentCropPolicy {
    // Four consecutive brightness samples packed into RGBA; preserve the
    // 512x256 detection grid while transferring one byte instead of four.
    static final String PACKED_FRAGMENT="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform highp samplerExternalOES image;uniform mat4 m;"+
        "float value(vec2 p){vec3 c=texture2D(image,(m*vec4(p,0.,1.)).xy).rgb;return max(c.r,max(c.g,c.b));}"+
        "void main(){float d=1./512.;vec2 p=vUV-vec2(1.5*d,0.);gl_FragColor=vec4(value(p),value(p+vec2(d,0.)),value(p+vec2(2.*d,0.)),value(p+vec2(3.*d,0.)));}";
    private ContentCropPolicy(){}
    static boolean singleBottomInset(int[] bars,int height){
        return bars[0]>=0&&bars[0]<=2&&bars[1]>=0&&bars[1]<=2&&bars[3]>=0&&bars[3]<=2
            &&bars[2]>=height/5&&bars[2]<=height*45/100;
    }
    static boolean centeredInset(int[] bars,int width,int height){
        int left=bars[0],right=bars[1],bottom=bars[2],top=bars[3];
        if(left<width/32||right<width/32||Math.abs(left-right)>width/32||bottom<0||top<0)return false;
        // A uniformly scaled, centered image can be top-aligned. The total
        // horizontal and vertical margins then occupy the same image fraction.
        boolean proportional=Math.abs((left+right)*height-(bottom+top)*width)<=4*width;
        return proportional;
    }
    static boolean validCrop(int[] bars,int width,int height){
        for(int bar:bars)if(bar<0)return false;
        int left=bars[0],right=bars[1],bottom=bars[2],top=bars[3];
        if(left+right>width/2||bottom+top>height/2)return false;
        if(singleBottomInset(bars,height)||centeredInset(bars,width,height))return true;
        // Ordinary letterbox or pillarbox: only one axis has substantial bars.
        return (left<=2&&right<=2&&Math.abs(bottom-top)<=2)
            ||(bottom<=2&&top<=2&&Math.abs(left-right)<=2);
    }
    static int edge(java.nio.ByteBuffer pixels,int W,int H,boolean vertical,boolean reverse){
        int length=vertical?W:H,cross=vertical?H:W,limit=!vertical&&!reverse?length*45/100:length/3;
        int total=cross-2*(cross/8),allowedLight=total*4/100,requiredBright=(total*15+99)/100;
        int n=0;
        border: for(;n<=limit;n++){
            int coord=reverse?length-1-n:n;
            int light=0;
            for(int i=cross/8;i<cross-cross/8;i++){
                int x=vertical?coord:i,y=vertical?i:coord,k=y*W+x;
                int value=pixels.get(k)&255;
                if(value>8&&++light>allowedLight)break border;
            }
        }
        if(n>limit)return -1;
        // A resampled boundary can contain several intermediate dark pixels.
        // Look a few columns inside the picture rather than testing only the edge.
        for(int d=0;d<6&&n+d<length;d++){
            int coord=reverse?length-1-n-d:n+d,bright=0;
            for(int i=cross/8;i<cross-cross/8;i++){
                int x=vertical?coord:i,y=vertical?i:coord,k=y*W+x;
                int value=pixels.get(k)&255;
                if(value>=14&&++bright>=requiredBright)return n>=2?Math.min(limit,n+1):0;
            }
        }
        return -1;
    }
}
