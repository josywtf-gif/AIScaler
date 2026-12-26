package com.josywtf.aiscaler;
public final class FrameTimingTest {
    private static void check(boolean value,String what){if(!value)throw new AssertionError(what);}
    public static void main(String[] args){
        check(FrameTiming.target(1)==45&&FrameTiming.target(121)==120&&FrameTiming.target(73)==73,"target bounds");
        check(FrameTiming.cap(120,90,60)==60&&FrameTiming.cap(45,120,0)==45&&FrameTiming.cap(0,120,50)==50,"combined cap");
        check(FrameTiming.cap(120,60,0)==60&&FrameTiming.cap(0,90,0)==90,"display cap");
        check(FrameTiming.dimension(321,100)==321&&FrameTiming.dimension(320,25)==80&&FrameTiming.dimension(321,50)==161&&FrameTiming.dimension(1,25)==1,"motion resolution");
        long start=1_000_000_000L,p=FrameTiming.period(60);
        check(FrameTiming.nextDeadline(0,start+1_000_000L,start,60)==start+p,"vsync anchor");
        check(FrameTiming.nextDeadline(start,start+3*p+5,0,60)==start+4*p,"skip missed deadlines");
        check(FrameTiming.nextDeadline(start,start+500,0,60)==start+p,"no drift");
        check(FrameTiming.nextDeadline(start,start-500,0,60)==start+p,"early wake");
        long due=start;int count=0;long period=FrameTiming.period(60);
        for(int i=0;i<60;i++){long v=start+i*period;if(v+500_000L>=due){count++;due=FrameTiming.nextDeadline(due,v,0,45);}}
        check(count==45||count==46,"45fps on 60Hz: "+count);
        System.out.println("Frame timing, limiter and motion resolution policy passed");
    }
}
