package com.termux.x11;

import android.content.Context;
import android.graphics.PixelFormat;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.FrameLayout;
import androidx.annotation.Keep;
import dev.androix.app.runtime.IX11Service;
import dev.androix.app.runtime.DesktopResolution;
import java.nio.charset.StandardCharsets;

/** Androix surface/input adapter. Native signatures retain the upstream Xlorie ABI. */
@Keep
public final class LorieView extends FrameLayout {
    public MainActivity activity; // Optional native callbacks, unused by the Androix Activity.
    private long pointer;
    private IX11Service server;
    private final SurfaceView picture;
    private final SurfaceView cursor;
    private int desktopWidth = 1280, desktopHeight = 720;
    private boolean clipboardSharing;
    private long ignoreClipboardUntil;
    private final android.content.ClipboardManager clipboard;
    private final android.content.ClipboardManager.OnPrimaryClipChangedListener clipboardListener = this::announceClipboard;
    private boolean nativeResolution;
    private boolean directTouch;
    private boolean nextDirectTouch;
    private int sentWidth, sentHeight, sentRate, refreshRate, zoom = 100;
    private int queuedWidth, queuedHeight, queuedRate;
    private boolean pictureVisible;
    private float panX, panY, panLeft, panTop;
    private boolean panning, outside;
    private boolean navigating;
    private int pressedButton;
    // Xlorie converts 120 units to one XInput2 scroll increment.
    private static final float WHEEL_STEP = 120f;
    private float swipeX, swipeY;
    private MotionEvent pendingDown;
    private final Runnable beginDrag = this::flushDown;
    private final android.util.SparseBooleanArray touches = new android.util.SparseBooleanArray();
    private final Runnable resizeDesktop = () -> {
        queuedWidth = 0;
        if (pointer != 0 && server != null && (sentWidth != desktopWidth || sentHeight != desktopHeight || sentRate != refreshRate)) {
            sendWindowChange(pointer, desktopWidth, desktopHeight, refreshRate == 0 ? 60 : refreshRate, "Androix");
            sentWidth = desktopWidth; sentHeight = desktopHeight; sentRate = refreshRate;
        }
    };
    private int shownX, shownY, shownWidth, shownHeight;
    private final PointerIcon hiddenPointer;
    private float sourceLeft, sourceTop, sourceWidth = 1280, sourceHeight = 720;
    private final int[] cursorState = new int[6];
    private final Runnable placeCursor = new Runnable() {
        public void run() {
            if (pointer == 0 || !pictureVisible) return;
            if (getCursorState(pointer, cursorState) && shownWidth > 0 && sourceWidth > 0) {
                float sx = shownWidth / sourceWidth, sy = shownHeight / sourceHeight;
                cursor.setX(shownX + (cursorState[0] - cursorState[2] - sourceLeft) * sx);
                cursor.setY(shownY + (cursorState[1] - cursorState[3] - sourceTop) * sy);
                LayoutParams params = (LayoutParams) cursor.getLayoutParams();
                int w = Math.max(1, Math.round(cursorState[4] * sx));
                int h = Math.max(1, Math.round(cursorState[5] * sy));
                if (params.width != w || params.height != h) {
                    params.width = w; params.height = h; cursor.setLayoutParams(params);
                }
            }
            postOnAnimation(this);
        }
    };

    public LorieView(Context context) {
        super(context);
        hiddenPointer = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL);
        clipboard = context.getSystemService(android.content.ClipboardManager.class);
        clipboard.addPrimaryClipChangedListener(clipboardListener);
        setFocusable(true); setFocusableInTouchMode(true);
        picture = new SurfaceView(context);
        cursor = new SurfaceView(context);
        cursor.getHolder().setFormat(PixelFormat.TRANSLUCENT);
        cursor.setZOrderMediaOverlay(true);
        addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(cursor, new LayoutParams(32, 32));
        picture.getHolder().addCallback(callback(false));
        cursor.getHolder().addCallback(callback(true));
        pointer = nativeInit();
        setFiltering(pointer, android.opengl.GLES20.GL_LINEAR);
        setClipboardSyncEnabled(pointer, false, false);
    }

    private SurfaceHolder.Callback callback(boolean isCursor) {
        return new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder holder) {
                if (!isCursor && pointer != 0 && !pictureVisible) {
                    pictureVisible = true;
                    postOnAnimation(placeCursor);
                }
            }
            public void surfaceChanged(SurfaceHolder holder, int f, int w, int h) {
                sendSurface(holder.getSurface(), isCursor);
                if (!isCursor) { hintFrameRate(); updateViewport(); }
            }
            public void surfaceDestroyed(SurfaceHolder holder) {
                if (!isCursor) {
                    pictureVisible = false;
                    removeCallbacks(placeCursor);
                    resetGesture();
                }
                sendSurface(null, isCursor);
            }
        };
    }

    private void sendSurface(Surface surface, boolean isCursor) {
        try { if (server != null) server.surface(surface, isCursor); }
        catch (android.os.RemoteException ignored) { server = null; }
    }

    private void hintFrameRate() {
        Surface surface = picture.getHolder().getSurface();
        if (android.os.Build.VERSION.SDK_INT >= 30 && surface.isValid()) {
            try { surface.setFrameRate(refreshRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
            catch (IllegalStateException | IllegalArgumentException ignored) { /* Optional display hint. */ }
        }
    }

    public void setDisplayOptions(int percent, int rate) {
        if (pointer == 0) return;
        if (zoom != percent) {
            zoom = percent;
            clearZoomAnchor(pointer);
            setRendererZoom(pointer, percent);
        }
        if (refreshRate != rate) {
            refreshRate = rate;
            hintFrameRate();
            updateViewport();
        }
    }

    public void setResolution(int width, int height, boolean followView) {
        // Real display layout changes arrive via onSizeChanged/surfaceChanged.
        if (nativeResolution == followView && (followView || (width == desktopWidth && height == desktopHeight))) return;
        nativeResolution = followView;
        if (!followView) { desktopWidth = width; desktopHeight = height; }
        updateViewport();
    }
    public void initializeResolution(int width, int height, IX11Service api) {
        nativeResolution = false; desktopWidth = width; desktopHeight = height;
        attachServer(api);
        removeCallbacks(resizeDesktop);
        resizeDesktop.run();
    }
    public void attachServer(IX11Service next) {
        if (pointer == 0 || next == null || next == server) return;
        try {
            server = next;
            try (android.os.ParcelFileDescriptor fd = next.connect()) { connect(pointer, fd.detachFd()); }
            sentWidth = 0; sentHeight = 0;
            updateViewport();
            if (picture.getHolder().getSurface().isValid()) sendSurface(picture.getHolder().getSurface(), false);
            if (cursor.getHolder().getSurface().isValid()) sendSurface(cursor.getHolder().getSurface(), true);
            requestFocus();
        } catch (Exception e) { server = null; android.util.Log.e("AndroixX11", "Display connection failed", e); }
    }

    private void updateViewport() {
        if (nativeResolution && getWidth() > 0 && getHeight() > 0) {
            // Native means the physical display. Dock/keyboard/fullscreen layout
            // changes scale the viewport instead of repeatedly reallocating the
            // guest compositor's swapchain at intermediate animation sizes.
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            android.view.WindowManager wm = (android.view.WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(metrics);
            desktopWidth = Math.max(320, Math.min(4096, Math.max(metrics.widthPixels, metrics.heightPixels)));
            desktopHeight = Math.max(240, Math.min(4096, Math.min(metrics.widthPixels, metrics.heightPixels)));
            if ((long) desktopWidth * desktopHeight > 8388608) desktopHeight = 8388608 / desktopWidth;
        }
        // Pointer, keyboard and dock layout updates can be much more frequent
        // than guest resizes. Don't let them postpone an identical request.
        if (server != null && pointer != 0 &&
                (desktopWidth != sentWidth || desktopHeight != sentHeight || refreshRate != sentRate) &&
                (desktopWidth != queuedWidth || desktopHeight != queuedHeight || refreshRate != queuedRate)) {
            removeCallbacks(resizeDesktop);
            queuedWidth = desktopWidth;
            queuedHeight = desktopHeight;
            queuedRate = refreshRate;
            postDelayed(resizeDesktop, 250);
        }
        if (pointer != 0 && getWidth() > 0 && getHeight() > 0) {
            int[] rect = DesktopResolution.Companion.viewport(getWidth(), getHeight(), desktopWidth, desktopHeight);
            setViewport(pointer, rect[0], rect[1], rect[2], rect[3], desktopWidth, desktopHeight, 0);
        }
    }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        resetGesture();
        super.onSizeChanged(w, h, oldw, oldh); updateViewport();
    }
    public void dispose() {
        pictureVisible = false;
        setKeyboardCapture(false);
        resetGesture();
        clipboard.removePrimaryClipChangedListener(clipboardListener);
        removeCallbacks(placeCursor);
        removeCallbacks(resizeDesktop);
        sendSurface(null, false); sendSurface(null, true);
        server = null;
        if (pointer != 0) { nativeDestroy(pointer); pointer = 0; }
    }

    // Native callbacks run on this View's main-thread looper.
    private void resetIme() { }
    private void setRendererViewport(int x, int y, int w, int h, float left, float top, float sw, float sh) {
        shownX = x; shownY = y; shownWidth = w; shownHeight = h;
        sourceLeft = left; sourceTop = top; sourceWidth = sw; sourceHeight = sh;
    }
    private void onSyncReply(int serial) { }
    public void setClipboardSharing(boolean enabled) {
        if (clipboardSharing == enabled) return;
        clipboardSharing = enabled;
        if (pointer != 0) setClipboardSyncEnabled(pointer, enabled, enabled);
        if (enabled) announceClipboard();
    }
    private void announceClipboard() {
        if (pointer != 0 && clipboardSharing && hasWindowFocus() && System.currentTimeMillis() > ignoreClipboardUntil)
            sendClipboardAnnounce(pointer);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) announceClipboard();
        else { releaseExternalKeys(); resetGesture(); }
    }
    private void setClipboardText(String text) {
        if (!clipboardSharing || !hasWindowFocus()) return;
        ignoreClipboardUntil = System.currentTimeMillis() + 250;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Debian", text));
    }
    private void requestClipboard() {
        String text = "";
        if (clipboardSharing && hasWindowFocus()) {
            android.content.ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null)
                text = clip.getItemAt(0).getText().toString();
        }
        if (text.length() > 1048576) text = text.substring(0, 1048576);
        if (pointer != 0) sendClipboardEvent(pointer, text.getBytes(StandardCharsets.UTF_8));
    }

    private void movePointer(MotionEvent e) {
        float x = sourceLeft + (e.getX() - shownX) * sourceWidth / Math.max(1, shownWidth);
        float y = sourceTop + (e.getY() - shownY) * sourceHeight / Math.max(1, shownHeight);
        sendMouseEvent(pointer, Math.max(0, Math.min(desktopWidth - 1, x)),
            Math.max(0, Math.min(desktopHeight - 1, y)), 0, false, false);
    }
    private void cancelDown() {
        removeCallbacks(beginDrag);
        if (pendingDown != null) { pendingDown.recycle(); pendingDown = null; }
    }
    private void flushDown() {
        if (pendingDown != null) dispatchGuestTouch(pendingDown);
        cancelDown();
    }
    private void resetGesture() {
        cancelDown();
        releaseTouches();
        if (pointer != 0 && pressedButton != 0)
            sendMouseEvent(pointer, 0, 0, pressedButton, false, true);
        pressedButton = 0;
        panning = navigating = false;
        outside = true; // Ignore late move/up events until a fresh down.
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) { resetGesture(); return true; }
        if (pointer == 0 || shownWidth <= 0 || shownHeight <= 0) return false;
        if (action == MotionEvent.ACTION_DOWN) {
            resetGesture();
            // Focusing a window can switch its input mode mid-drag.
            // Keep this contact on the same X11 input device until release.
            directTouch = nextDirectTouch;
            outside = e.getX() < shownX || e.getX() >= shownX + shownWidth ||
                      e.getY() < shownY || e.getY() >= shownY + shownHeight;
        }
        if (outside) return true;
        if (directTouch && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
            if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 3) {
                cancelDown();
                releaseTouches();
                navigating = true;
                swipeX = (e.getX(0) + e.getX(1) + e.getX(2)) / 3;
                swipeY = (e.getY(0) + e.getY(1) + e.getY(2)) / 3;
            }
            if (navigating) {
                if (action == MotionEvent.ACTION_POINTER_UP && e.getPointerCount() == 3) {
                    float dx = (e.getX(0) + e.getX(1) + e.getX(2)) / 3 - swipeX;
                    float dy = (e.getY(0) + e.getY(1) + e.getY(2)) / 3 - swipeY;
                    if (Math.max(Math.abs(dx), Math.abs(dy)) >= 48 * getResources().getDisplayMetrics().density) {
                        if (Math.abs(dx) > Math.abs(dy)) {
                            sendKeyEvent(pointer, 125, KeyEvent.KEYCODE_META_LEFT, true);
                            if (dx < 0) tapKey(109, KeyEvent.KEYCODE_PAGE_DOWN);
                            else tapKey(104, KeyEvent.KEYCODE_PAGE_UP);
                            sendKeyEvent(pointer, 125, KeyEvent.KEYCODE_META_LEFT, false);
                        } else if (dy < 0) tapKey(125, KeyEvent.KEYCODE_META_LEFT);
                        else tapKey(1, KeyEvent.KEYCODE_ESCAPE);
                    }
                }
                return true;
            }
        }
        if (zoom > 100 && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
            // Give the second finger time to arrive without clicking through.
            if (action == MotionEvent.ACTION_DOWN) {
                pendingDown = MotionEvent.obtain(e);
                postDelayed(beginDrag, ViewConfiguration.getTapTimeout());
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
                if (pendingDown == null && !panning) {
                    if (directTouch) releaseTouches();
                    else if (pressedButton != 0) {
                        sendMouseEvent(pointer, 0, 0, pressedButton, false, true);
                        pressedButton = 0;
                    }
                }
                cancelDown();
                panning = true;
                panX = (e.getX(0) + e.getX(1)) / 2;
                panY = (e.getY(0) + e.getY(1)) / 2;
                panLeft = sourceLeft; panTop = sourceTop;
            }
            if (panning) {
                if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() == 2) {
                    float dx = panX - (e.getX(0) + e.getX(1)) / 2;
                    float dy = panY - (e.getY(0) + e.getY(1)) / 2;
                    setZoomAnchor(pointer, Math.max(0, panLeft + dx * sourceWidth / shownWidth),
                        Math.max(0, panTop + dy * sourceHeight / shownHeight), 0, 0);
                }
                return true;
            }
            if (pendingDown != null) {
                if (action == MotionEvent.ACTION_MOVE && Math.hypot(pendingDown.getX() - e.getX(),
                    pendingDown.getY() - e.getY()) < ViewConfiguration.get(getContext()).getScaledTouchSlop()) return true;
                flushDown();
            }
        }
        return dispatchGuestTouch(e);
    }
    private void tapKey(int scanCode, int keyCode) {
        sendKeyEvent(pointer, scanCode, keyCode, true);
        sendKeyEvent(pointer, scanCode, keyCode, false);
    }
    private boolean dispatchGuestTouch(MotionEvent e) {
        if (pointer == 0) return false;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !hasFocus()) requestFocus();
        if (directTouch && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < e.getPointerCount(); i++) touch(e, i, 19);
            } else if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                touch(e, e.getActionIndex(), 18);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                touch(e, e.getActionIndex(), 19);
                touch(e, e.getActionIndex(), 20);
                performClick();
            }
            return true;
        }
        movePointer(e);
        int action = e.getActionMasked();
        int button = (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0 ? 3 :
                (e.getButtonState() & MotionEvent.BUTTON_TERTIARY) != 0 ? 2 : 1;
        if (action == MotionEvent.ACTION_DOWN) {
            pressedButton = button;
            sendMouseEvent(pointer, 0, 0, button, true, true);
        }
        if (action == MotionEvent.ACTION_UP) {
            resetGesture();
            performClick();
        }
        return true;
    }
    public void setDirectTouch(boolean enabled) {
        nextDirectTouch = enabled;
    }
    private void touch(MotionEvent event, int index, int action) {
        int id = event.getPointerId(index);
        int x = Math.round(sourceLeft + (event.getX(index) - shownX) * sourceWidth / Math.max(1, shownWidth));
        int y = Math.round(sourceTop + (event.getY(index) - shownY) * sourceHeight / Math.max(1, shownHeight));
        sendTouchEvent(pointer, action, id, Math.max(0, Math.min(desktopWidth - 1, x)), Math.max(0, Math.min(desktopHeight - 1, y)));
        if (action == 20) touches.delete(id); else touches.put(id, true);
    }
    private void releaseTouches() {
        if (pointer != 0) for (int i = 0; i < touches.size(); i++) sendTouchEvent(pointer, 20, touches.keyAt(i), 0, 0);
        touches.clear();
    }
    @Override public boolean performClick() { super.performClick(); return true; }
    private boolean overDesktop(MotionEvent event, int index) {
        float x = event.getX(index), y = event.getY(index);
        return pointer != 0 && server != null && x >= shownX && x < shownX + shownWidth &&
                y >= shownY && y < shownY + shownHeight;
    }
    @Override public PointerIcon onResolvePointerIcon(MotionEvent event, int pointerIndex) {
        // Only the guest surface owns the mouse. Android still draws the
        // pointer over the toolbar, dialogs, letterboxing and other apps.
        if (event.getToolType(pointerIndex) == MotionEvent.TOOL_TYPE_MOUSE && overDesktop(event, pointerIndex))
            return hiddenPointer;
        return super.onResolvePointerIcon(event, pointerIndex);
    }
    @Override public boolean onHoverEvent(MotionEvent event) {
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE || !overDesktop(event, 0))
            return super.onHoverEvent(event);
        if (zoom > 100) clearZoomAnchor(pointer);
        movePointer(event);
        return true;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return true;
        if (!overDesktop(e, 0)) return false;
        if (zoom > 100 && e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) clearZoomAnchor(pointer);
        movePointer(e);
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            // Preserve fine trackpad deltas and batched wheel events without
            // queueing a separate animation on top of GTK/Firefox scrolling.
            float dx = e.getAxisValue(MotionEvent.AXIS_HSCROLL);
            float dy = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            for (int i = 0; i < e.getHistorySize(); i++) {
                dx += e.getHistoricalAxisValue(MotionEvent.AXIS_HSCROLL, i);
                dy += e.getHistoricalAxisValue(MotionEvent.AXIS_VSCROLL, i);
            }
            if (dx != 0 || dy != 0)
                sendMouseEvent(pointer, -dx * WHEEL_STEP, -dy * WHEEL_STEP, 4, false, true);
        }
        return true;
    }
    private boolean captureKeyboard;
    private final android.util.SparseIntArray heldKeys = new android.util.SparseIntArray();

    public void setKeyboardCapture(boolean enabled) {
        if (!enabled) releaseExternalKeys();
        captureKeyboard = enabled;
        if (enabled && isAttachedToWindow()) requestFocus();
    }
    private void releaseExternalKeys() {
        if (pointer != 0) {
            for (int i = 0; i < heldKeys.size(); ++i)
                sendKeyEvent(pointer, heldKeys.keyAt(i), heldKeys.valueAt(i), false);
        }
        heldKeys.clear();
    }
    public boolean routeExternalKey(KeyEvent event) {
        if (!captureKeyboard || pointer == 0 || server == null || !isShown() || !hasWindowFocus()
                || !event.isFromSource(InputDevice.SOURCE_KEYBOARD)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false;
        InputDevice keyboard = event.getDevice();
        if (keyboard == null || keyboard.isVirtual()
                || keyboard.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC
                || (android.os.Build.VERSION.SDK_INT >= 29 && !keyboard.isExternal())) return false;
        int scan = event.getScanCode(), key = event.getKeyCode();
        if (scan <= 0 || scan > 247 || key == KeyEvent.KEYCODE_POWER || key == KeyEvent.KEYCODE_HOME
                || key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE || key == KeyEvent.KEYCODE_APP_SWITCH) return false;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (!down && event.getAction() != KeyEvent.ACTION_UP) return false;
        if (down) heldKeys.put(scan, key);
        else heldKeys.delete(scan);
        sendKeyEvent(pointer, scan, key, down);
        return true;
    }
    @Override public boolean dispatchKeyEventPreIme(KeyEvent e) {
        return routeExternalKey(e) || super.dispatchKeyEventPreIme(e);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // The Linux evdev node already delivers these buttons to the game.
        if (e.isFromSource(InputDevice.SOURCE_GAMEPAD)) return true;
        if (pointer == 0 || e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP ||
            e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        return sendKeyEvent(pointer, e.getScanCode(), e.getKeyCode(), e.getAction() == KeyEvent.ACTION_DOWN);
    }
    @Override public boolean onCheckIsTextEditor() { return true; }
    @Override public InputConnection onCreateInputConnection(EditorInfo info) {
        info.inputType = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        info.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence text, int position) {
                if (pointer != 0) sendTextEvent(pointer, text.toString().getBytes(StandardCharsets.UTF_8));
                return true;
            }
            @Override public boolean deleteSurroundingText(int before, int after) {
                if (pointer == 0) return false;
                for (int i = 0; i < Math.min(before, 100); i++) {
                    LorieView.this.sendKeyEvent(pointer, 0, KeyEvent.KEYCODE_DEL, true);
                    LorieView.this.sendKeyEvent(pointer, 0, KeyEvent.KEYCODE_DEL, false);
                }
                return true;
            }
        };
    }

    private native long nativeInit();
    private native void nativeDestroy(long ptr);
    private native void setFiltering(long ptr, int filtering);
    private native void setClipboardSyncEnabled(long ptr, boolean enabled, boolean ignored);
    private native void sendClipboardAnnounce(long ptr);
    private native void sendClipboardEvent(long ptr, byte[] text);
    private native void sendWindowChange(long ptr, int width, int height, int framerate, String name);
    private native void setViewport(long ptr, int x, int y, int width, int height, int expectedWidth, int expectedHeight, int hiddenBottom);
    private native void setRendererZoom(long ptr, int percent);
    private native void setZoomAnchor(long ptr, float sourceX, float sourceY, float fracX, float fracY);
    private native void clearZoomAnchor(long ptr);
    private native void setFollowCursorPan(long ptr, boolean enabled);
    private native long getCursorPosition(long ptr);
    private native boolean getCursorState(long ptr, int[] state);
    private native void sendSync(long ptr, int serial);
    private static native void connect(long ptr, int fd);
    private static native boolean connected(long ptr);
    private static native void startLogcat(long ptr, int fd);
    private native void sendMouseEvent(long ptr, float x, float y, int whichButton, boolean buttonDown, boolean relative);
    private native void sendTouchEvent(long ptr, int action, int id, int x, int y);
    private native void sendStylusEvent(long ptr, float x, float y, int pressure, int tiltX, int tiltY, int orientation, int buttons, boolean eraser, boolean mouseMode);
    private native void requestStylusEnabled(long ptr, boolean enabled);
    private native void sendLockKeysState(long ptr, int state);
    private native boolean sendKeyEvent(long ptr, int scanCode, int keyCode, boolean keyDown);
    private native void sendTextEvent(long ptr, byte[] text);
    private static native boolean requestConnection(long ptr);
    public static native long getLastInputTimestamp();
    public static native void markUserActivity();

    static class CriticalNativeProbe { static native boolean probe(long value); }
    static { System.loadLibrary("Xlorie"); }
}
