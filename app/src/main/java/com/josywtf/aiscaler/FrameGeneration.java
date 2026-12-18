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
    static int nativeMultiplier(int mode,double period,int cap){if(!fixed(mode))return Math.max(2,Math.min(4,mode));
        double ratio=period*cap/1_000_000_000.0;
        int ceiling=fixed(mode)?4:Math.max(2,Math.min(4,mode));
        return Math.max(2,Math.min(ceiling,(int)Math.ceil(ratio-.12)));}
    // Fractional target ratios alternate adjacent counts rather than imposing a multiplier.
    static final class Cadence {
        private double carry=.5;
        void reset(){carry=.5;}
        int slots(int mode,double period,int cap){
            double ratio=period*cap/1_000_000_000.0;
            double desired=Math.max(1.,Math.min(fixed(mode)?4.:Math.max(1,mode),ratio));
            double total=desired+carry;
            int slots=(int)Math.floor(total+1e-8);
            carry=Math.max(0.,Math.min(.999999,total-slots));
            return Math.max(1,slots);
        }
    }
}
