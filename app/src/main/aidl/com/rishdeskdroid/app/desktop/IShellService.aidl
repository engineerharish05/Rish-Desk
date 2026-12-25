package com.rishdeskdroid.app.desktop;

import android.view.MotionEvent;
import android.view.KeyEvent;

interface IShellService {
    void destroy() = 16777114;
    boolean injectMotion(in MotionEvent event, int displayId) = 1;
    boolean injectKey(in KeyEvent event, int displayId) = 2;
    boolean startOnDisplay(String component, int displayId, boolean freeform) = 3;
    boolean allowOverlay(String packageName) = 4;
}
