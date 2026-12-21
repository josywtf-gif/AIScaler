package com.josywtf.aiscaler;

import java.nio.ByteBuffer;

// Center strip in GLES bottom-up order. No pixels are retained in the log.
final class FrameStrip {
    static final int W=64,H=8;
    static String cpu(ByteBuffer src,int width,int height,int stride){
        if(width<W||height<H)return "na";
        int x=(width-W)/2,y=height-1-(height-H)/2;
        return summary(src,src.position()+y*stride+4*x,-stride);
    }
    static String summary(ByteBuffer src,int base,int pitch){
        int hash=0x811c9dc5,tint=0,bright=0;
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            int p=base+y*pitch+4*x;
            int r=src.get(p)&255,g=src.get(p+1)&255,b=src.get(p+2)&255;
            for(int i=0;i<3;i++)hash=(hash^(src.get(p+i)&255))*0x01000193;
            if(Math.abs(2*g-r-b)>=128)tint++;
            if(Math.min(r,Math.min(g,b))>=240)bright++;
        }
        return Integer.toHexString(hash)+"/"+tint+"/"+bright;
    }

    // Only the upload worker writes. The renderer looks up the exact source PTS.
    private final long[] pts=new long[8];
    private final String[] summaries=new String[8];
    private int index;
    synchronized void record(long stamp,String value){
        pts[index]=stamp;summaries[index]=value;index=(index+1)%pts.length;
    }
    synchronized String lookup(long stamp){
        for(int i=1;i<=pts.length;i++){
            int j=(index+pts.length-i)%pts.length;
            if(pts[j]==stamp&&summaries[j]!=null)return summaries[j];
        }
        return "na";
    }
}
