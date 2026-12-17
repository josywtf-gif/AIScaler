package com.josywtf.aiscaler;
import android.content.Context;
final class SessionErrors {
    static void record(Context c,String message){
        if(message==null)return;
        c.getSharedPreferences("session_error",0).edit().putString("last",message.substring(0,Math.min(6000,message.length()))).commit();
    }
    static String last(Context c){return c.getSharedPreferences("session_error",0).getString("last","");}
    static void clear(Context c){c.getSharedPreferences("session_error",0).edit().clear().apply();}
}
