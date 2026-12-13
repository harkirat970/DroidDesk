package com.termux.x11;

import android.os.ParcelFileDescriptor;
import android.view.Surface;
import androidx.annotation.Keep;

/** JNI ABI bridge to the pinned Xlorie engine. No companion application is used. */
@Keep
public final class CmdEntryPoint {
    public native boolean start(String[] args);
    public native void windowChanged(Surface surface);
    public native void cursorWindowChanged(Surface surface);
    public native ParcelFileDescriptor getXConnection();
    public native ParcelFileDescriptor getLogcatOutput();
    public native void reportFatalError(String message);
    private static native boolean connected();
    private void sendBroadcast() { }
    private void sendBroadcastDelayed() { }
    private void setDocumentTag(String tag) { }
}
