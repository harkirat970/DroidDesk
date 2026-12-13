package dev.androix.app.runtime;
import android.os.ParcelFileDescriptor;
import android.view.Surface;
interface IX11Service {
    boolean initialize(String temporary, String keyboard, String authority, boolean gpu);
    ParcelFileDescriptor connect();
    void surface(in Surface surface, boolean cursor);
    void shutdown();
}
