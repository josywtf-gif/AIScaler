package com.josywtf.aiscaler;

/** Routing and source-texture ownership decisions shared by the player and renderer. */
final class PlayerPolicy {
    private PlayerPolicy(){}
    static final int PANEL=0,GAME=1,IGNORE=2,EXIT=3;
    static int backTarget(boolean panelOpen,boolean inputReady,boolean sessionOpened){
        return panelOpen?PANEL:inputReady?GAME:sessionOpened?IGNORE:EXIT;
    }
    static boolean captureRead(int selectedKind,boolean copied,boolean diagnosticRead){
        return selectedKind<0||copied||diagnosticRead;
    }
}
