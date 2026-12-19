package com.josywtf.aiscaler;

// The crop probe uses normalized margins, independent of source/output resolution.
final class ContentCropPolicy {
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
