package com.josywtf.aiscaler;
public final class FrameTimingTest {
    private static void check(boolean value,String what){if(!value)throw new AssertionError(what);}
    public static void main(String[] args){
        check(FrameTiming.sourceRefresh(33,true)==0&&FrameTiming.sourceRefresh(34,true)==30&&FrameTiming.sourceRefresh(37,true)==30,"producer refresh API gate");
        check(FrameTiming.sourceRefresh(34,false)==0&&FrameTiming.sourceRefresh(37,false)==0,"FG off preserves native producer");
        check(FrameTiming.target(1)==45&&FrameTiming.target(121)==120&&FrameTiming.target(73)==73,"target bounds");
        check(FrameTiming.cap(120,90,60)==60&&FrameTiming.cap(45,120,0)==45&&FrameTiming.cap(0,120,50)==50,"combined cap");
        check(FrameTiming.cap(120,60,0)==60&&FrameTiming.cap(0,90,0)==90,"display cap");
        check(FrameTiming.dimension(321,100)==321&&FrameTiming.dimension(320,25)==80&&FrameTiming.dimension(321,50)==161&&FrameTiming.dimension(1,25)==1,"motion resolution");
        check(FrameTiming.flowDivisor(1168,540,100)==2f&&FrameTiming.flowDivisor(1168,540,50)==4f&&FrameTiming.flowDivisor(1168,540,25)==8f,"half flow extent");
        for(int w:new int[]{256,320,360,480,540,600,720,1080})for(int scale:new int[]{25,50,75,100})
            check(((int)(w/FrameTiming.flowDivisor(w,w,scale))>>6)>=1,"all seven mip levels exist");
        long start=1_000_000_000L,p=FrameTiming.period(60);
        check(FrameTiming.nextDeadline(0,start+1_000_000L,start,60)==start+p,"vsync anchor");
        check(FrameTiming.nextDeadline(start,start+3*p+5,0,60)==start+4*p,"skip missed deadlines");
        check(FrameTiming.nextDeadline(start,start+500,0,60)==start+p,"no drift");
        check(FrameTiming.nextDeadline(start,start-500,0,60)==start+p,"early wake");
        long due=start;int count=0;long period=FrameTiming.period(60);
        for(int i=0;i<60;i++){long v=start+i*period;if(v+500_000L>=due){count++;due=FrameTiming.nextDeadline(due,v,0,45);}}
        check(count==45||count==46,"45fps on 60Hz: "+count);
        FrameTiming.Pacer pacer=new FrameTiming.Pacer();
        int claimed=0;
        for(int i=0;i<120;i++){long v=start+i*p;if(pacer.claim(v,45))claimed++;check(!pacer.claim(v,45),"one request per vsync");}
        check(claimed==90,"45 on 60 without render-thread sleeps: "+claimed);
        pacer.reset();check(pacer.claim(start,60)&&pacer.claim(start+p,60),"each 60Hz tick");
        check(pacer.claim(start+5*p,60)&&!pacer.claim(start+5*p,60),"skip missed slots, never burst");
        check(FrameTiming.evenRefresh(59.94f,60)&&FrameTiming.evenRefresh(120,60)&&!FrameTiming.evenRefresh(90,60),"60 FPS display compatibility");
        for(long physical:new long[]{16_600_000L,16_630_000L,16_683_350L}){
            pacer.reset();for(int i=0;i<18000;i++){long v=start+i*physical;check(pacer.claim(v,60,60),"no nominal-clock drift "+i);check(!pacer.claim(v,60,60),"duplicate vsync");}
        }
        pacer.reset();int divided=0;
        for(int i=0;i<36000;i++)if(pacer.claim(start+i*8_315_000L,60,120))divided++;
        check(divided==18000,"120 Hz integer divider without drift");
        pacer.reset();check(pacer.claim(start,60,60)&&pacer.claim(start+3*p,60,60)&&!pacer.claim(start+3*p,60,60),"missed callbacks never burst");
        pacer.reset();int even=0;long last=-1;
        for(int i=0;i<180;i++)if(pacer.claim(start+i*FrameTiming.period(90),45)){if(last>=0)check(i-last==2,"even 45 FPS on 90 Hz");last=i;even++;}
        check(even==90,"45 FPS at 90 Hz");
        for(int hz:new int[]{45,60,90,120})for(int target:new int[]{45,60,90,120}){
            int cap=FrameTiming.cap(target,hz,0),frames=0;
            pacer.reset();
            for(int i=0;i<2*hz;i++)if(pacer.claim(start+i*FrameTiming.period(hz),cap))frames++;
            check(Math.abs(frames-2*cap)<=1,"display cadence "+target+" on "+hz+": "+frames);
        }
        System.out.println("Frame timing, limiter and motion resolution policy passed");
    }
}
