package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class FrameGeneration {
    static int mode(SharedPreferences p){
        return normalize(p.getInt("frameMode",0));
    }
    // Preserve a useful setting when upgrading from the removed modes.
    static int normalize(int v){return v==2||v==3||v==4?2:v==60||v==120?60:0;}
    static boolean fixed(int mode){return mode==60;}
    static int cap(int mode,int displayHz){return Math.max(1,fixed(mode)?Math.min(mode,displayHz):displayHz);}
}
