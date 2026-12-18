package com.josywtf.aiscaler;

/** Policy for an ordered source ring. Never replace a due original with interpolation. */
final class OriginalCadence {
    static final long MAX_PAIR_NS=85_000_000L;
    static final int HOLD=0, ORIGINAL=1, SYNTH=2;
    static int choose(long a,long b,long target,long slot,boolean alreadyGenerated,boolean fixed,boolean nearDouble){
        long gap=b-a;
        if(gap<=0)return HOLD;
        // An original is eligible when its timestamp is within half a display slot.
        // On a stable 2x stream the first intermediate always precedes the next original.
        if(target>=b-slot/2||gap>MAX_PAIR_NS&&target>=b-slot/2)return ORIGINAL;
        if(gap>MAX_PAIR_NS||alreadyGenerated&&!fixed)return HOLD;
        if(target<=a)return HOLD;
        // Do not generate essentially identical copies of the previous original.
        if(target-a<slot/4&&!nearDouble)return HOLD;
        return SYNTH;
    }
    static float phase(long a,long b,long target,boolean nearDouble){
        if(nearDouble)return .5f;
        return Math.max(.12f,Math.min(.88f,(float)((double)(target-a)/(b-a))));
    }
}
