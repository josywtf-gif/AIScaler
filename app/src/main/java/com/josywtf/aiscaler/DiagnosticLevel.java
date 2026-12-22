package com.josywtf.aiscaler;

// Pure diagnostic policy: never feeds back into frame selection or quality.
final class DiagnosticLevel {
    static final String KEY="diagnosticLevel";
    static final int OFF=0,BASIC=1,ADVANCED=2,DEEP=3;
    static final String[] LABELS={"Выключено","Обычная","Расширенная","Глубокая"};
    private DiagnosticLevel(){}
    static int normalize(int value){return value>=OFF&&value<=DEEP?value:OFF;}
    static int resolve(boolean enabled,int saved,boolean legacyTrace){
        if(!enabled)return OFF;
        return saved>=BASIC&&saved<=DEEP?saved:legacyTrace?DEEP:BASIC;
    }
    static boolean frames(int level){return level>=ADVANCED;}
    static boolean pixels(int level){return level==DEEP;}
    static int timerInterval(int level){return level==DEEP?15:31;}
    static boolean cadenceGap(long gapNs,long slotNs){return slotNs>0&&gapNs>slotNs+slotNs/2;}
}
