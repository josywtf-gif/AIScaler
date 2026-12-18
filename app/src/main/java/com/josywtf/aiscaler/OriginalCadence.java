package com.josywtf.aiscaler;

/** Policy for an ordered source ring. Never replace a due original with interpolation. */
final class OriginalCadence {
    static final long MAX_PAIR_NS=AIFrameGen.MAX_PAIR;
    static final int HOLD=0, ORIGINAL=1, SYNTH=2;
    static boolean allowSynthesis(long a,long b,long target,double ratio){
        long gap=b-a;
        return gap>0&&gap<=MAX_PAIR_NS&&target>a&&target-a<=AIFrameGen.STALE_ORIGINAL
            &&Double.isFinite(ratio)&&ratio<=AIFrameGen.DOUBLE_MAX;
    }
    static int choose(long a,long b,long target,long slot,boolean alreadyGenerated,boolean fixed,boolean nearDouble,double ratio){
        long gap=b-a;
        if(gap<=0)return HOLD;
        // An original is eligible when its timestamp is within half a display slot.
        // On a stable 2x stream the first intermediate always precedes the next original.
        if(target>=b-slot/AIFrameGen.ORIGINAL_TOLERANCE_DIVISOR)return ORIGINAL;
        if(!allowSynthesis(a,b,target,ratio)||alreadyGenerated&&!fixed)return HOLD;
        // Do not generate essentially identical copies of the previous original.
        if(target-a<slot/AIFrameGen.SYNTH_MIN_OFFSET_DIVISOR&&!nearDouble)return HOLD;
        return SYNTH;
    }
    static float phase(long a,long b,long target,boolean nearDouble){
        if(b<=a)return 0f;
        if(nearDouble)return .5f;
        return Math.max(AIFrameGen.MIN_PHASE,Math.min(AIFrameGen.MAX_PHASE,(float)((double)(target-a)/(b-a))));
    }
}
