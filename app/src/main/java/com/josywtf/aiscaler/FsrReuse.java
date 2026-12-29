package com.josywtf.aiscaler;
import java.util.Arrays;

/** Cache the intermediate EASU image only for the same immutable real LSFG slot. */
final class FsrReuse {
    private long id=-1;
    private int input,w,h;
    private float px,py,strength;
    private final float[] matrix=new float[16],crop=new float[16];
    void invalidate(){id=-1;}
    boolean matches(long id,int input,int w,int h,float px,float py,float strength,float[] matrix,float[] crop){
        return id>=0&&this.id==id&&this.input==input&&this.w==w&&this.h==h&&this.px==px&&this.py==py&&this.strength==strength
            &&Arrays.equals(this.matrix,matrix)&&Arrays.equals(this.crop,crop);
    }
    void record(long id,int input,int w,int h,float px,float py,float strength,float[] matrix,float[] crop){
        if(id<0){invalidate();return;}
        this.id=id;this.input=input;this.w=w;this.h=h;this.px=px;this.py=py;this.strength=strength;
        System.arraycopy(matrix,0,this.matrix,0,16);System.arraycopy(crop,0,this.crop,0,16);
    }
}
