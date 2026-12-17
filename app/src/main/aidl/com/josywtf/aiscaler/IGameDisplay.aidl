package com.josywtf.aiscaler;
import android.view.Surface;
import android.view.MotionEvent;
import android.view.KeyEvent;
interface IGameDisplay {
    String open(in Surface surface, String component, int width, int height, int density) = 0;
    oneway void touch(in MotionEvent event) = 1;
    oneway void key(in KeyEvent event) = 2;
    void close() = 3;
    void destroy() = 16777114;
}
