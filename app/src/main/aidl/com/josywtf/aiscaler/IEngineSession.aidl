package com.josywtf.aiscaler;
import android.os.Bundle;
interface IEngineSession {
    int uid() = 0;
    String foreground() = 1;
    Bundle directProbe(String task) = 2;
    void releaseDirectProbe() = 3;
    void destroy() = 16777114;
}
