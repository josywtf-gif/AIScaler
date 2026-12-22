package com.josywtf.aiscaler;
public final class DiagnosticLevelTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        check(DiagnosticLevel.resolve(false,3,true)==0);
        check(DiagnosticLevel.resolve(true,-1,false)==1);
        check(DiagnosticLevel.resolve(true,-1,true)==3);
        for(int i=1;i<=3;i++)check(DiagnosticLevel.resolve(true,i,true)==i);
        check(!DiagnosticLevel.frames(0)&&!DiagnosticLevel.frames(1)&&DiagnosticLevel.frames(2)&&DiagnosticLevel.frames(3));
        check(!DiagnosticLevel.pixels(2)&&DiagnosticLevel.pixels(3));
        check(DiagnosticLevel.timerInterval(3)<DiagnosticLevel.timerInterval(2));
        check(!DiagnosticLevel.cadenceGap(16_666_667L,16_666_667L));
        check(DiagnosticLevel.cadenceGap(33_333_334L,16_666_667L));
    }
}
