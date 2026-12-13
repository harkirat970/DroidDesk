package com.termux.x11;

import androidx.annotation.Keep;

/** Names required by the upstream native ABI; Androix owns the actual Activity. */
@Keep
public final class MainActivity {
    public long lastServerHeartbeat;
    public void clientConnectedStateChanged() { }
    private static native void nativeSetLaunchWindowingModeFreeform(Object options);
}
