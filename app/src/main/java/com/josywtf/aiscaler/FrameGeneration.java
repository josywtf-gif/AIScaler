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
    // Fractional target ratios alternate adjacent counts rather than imposing a multiplier.
    static final class Cadence {
        private double carry=.5;
        void reset(){carry=.5;}
        int slots(int mode,double period,int cap){
            double ratio=period*cap/1_000_000_000.0;
            double desired=Math.max(1.,Math.min(fixed(mode)?4.:Math.max(1,mode),ratio));
            // Stable 30 -> 60 and 60 -> 120 should not oscillate between counts
            // because of small capture timestamp variations.
            double nearest=Math.rint(desired);
            if(Math.abs(desired-nearest)<.16){carry=.5;return Math.max(1,(int)nearest);}
            double total=desired+carry;
            int slots=(int)Math.floor(total+1e-8);
            carry=Math.max(0.,Math.min(.999999,total-slots));
            return Math.max(1,slots);
        }
    }
}
