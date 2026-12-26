package com.josywtf.aiscaler;
import android.view.Surface;
import android.view.MotionEvent;
import android.view.KeyEvent;
interface IGameDisplay {
    String open(in Surface surface, String component, int width, int height, int density) = 0;
    oneway void touch(in MotionEvent event) = 1;
    oneway void key(in KeyEvent event) = 2;
    void close() = 3;
    String reconfigure(in Surface surface, int width, int height, int density, boolean replaceSurface) = 4;
    String cpuTemperature() = 5;
    String gpuStats() = 6;
    String[] temperatures() = 7;
    int[] windowFrame() = 8;
    void destroy() = 16777114;
}
