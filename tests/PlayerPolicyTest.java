package com.josywtf.aiscaler;

public final class PlayerPolicyTest {
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        for(boolean ready:new boolean[]{false,true})for(boolean opened:new boolean[]{false,true})
            require(PlayerPolicy.backTarget(true,ready,opened)==PlayerPolicy.PANEL,"open panel owns Back");
        require(PlayerPolicy.backTarget(false,true,true)==PlayerPolicy.GAME,"closed panel forwards Back");
        require(PlayerPolicy.backTarget(false,false,true)==PlayerPolicy.IGNORE,"temporary input failure must not close game");
        require(PlayerPolicy.backTarget(false,false,false)==PlayerPolicy.EXIT,"startup/error exit");
        require(PlayerPolicy.captureRead(-1,false,false),"direct source read");
        for(int kind=0;kind<=2;kind++){
            require(!PlayerPolicy.captureRead(kind,false,false),"internal LSFG texture needs no capture fence");
            require(PlayerPolicy.captureRead(kind,true,false),"LSFG source copy needs capture fence");
            require(PlayerPolicy.captureRead(kind,false,true),"diagnostic read needs capture fence");
        }
        System.out.println("PlayerPolicyTest passed");
    }
}
