package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class FrameGeneration {
    static int multiplier(SharedPreferences p){int v=p.getInt("frameMultiplier",0);return v>=2&&v<=4?v:0;}
    static int target(SharedPreferences p){return p.getInt("frameTarget",60)==120?120:60;}
    static int slots(int multiplier,double period,int cap){
        return Math.max(1,Math.min(multiplier,(int)Math.round(period*cap/1_000_000_000.0)));
    }
}
