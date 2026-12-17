package com.josywtf.aiscaler;
interface IEngineSession {
    int uid() = 0;
    String foreground() = 1;
    void destroy() = 16777114;
}
