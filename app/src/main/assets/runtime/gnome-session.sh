#!/bin/bash
unset SESSION_MANAGER DBUS_SESSION_BUS_ADDRESS
export XDG_SESSION_TYPE=x11
export XDG_CURRENT_DESKTOP=GNOME
export XDG_SESSION_DESKTOP=gnome
export GNOME_SHELL_SESSION_MODE=user
export GDK_BACKEND=x11 QT_QPA_PLATFORM=xcb
export MOZ_USE_XINPUT2=1
export SDL_JOYSTICK_HIDAPI=0
export SDL_JOYSTICK_DISABLE_UDEV=1
for pad in /dev/input/event*; do
    [ -r "$pad" ] || continue
    export SDL_JOYSTICK_DEVICE="${SDL_JOYSTICK_DEVICE:+$SDL_JOYSTICK_DEVICE:}$pad"
done
export XDG_DATA_DIRS=/usr/local/share:/usr/share
export GSETTINGS_BACKEND=dconf GTK_USE_PORTAL=0
# Validate hardware acceleration for GNOME itself. The supervisor retries in
# software only when the driver or compositor fails.
unset CLUTTER_PAINT glx_extension_override MESA_LOADER_DRIVER_OVERRIDE VK_ICD_FILENAMES VK_DRIVER_FILES TU_DEBUG MESA_VK_WSI_DEBUG LIBGL_KOPPER_DRI2 LIBGL_KOPPER_DISABLE GALLIUM_THREAD mesa_glthread ZINK_DESCRIPTORS
. /run/androix/graphics.sh
if [ "$ANDROIX_GPU_ACTIVE" = 1 ]; then
    # Zink's texture-from-pixmap path tries DRI3 import on our copy-based X11
    # server. XCB closes the shared connection with EXT_NOTSUPPORTED (2), and
    # Mutter exits in dri_set_tex_buffer2 -> XGetGeometry -> _XIOError.
    # Cogl already has an XImage-to-GL-texture fallback. Use it while keeping
    # Zink/Turnip for the actual compositor, shaders and framebuffer rendering.
    export glx_extension_override="-GLX_EXT_texture_from_pixmap -GLX_OML_sync_control"
    if [ "${GALLIUM_DRIVER:-}" = zink ]; then
        # GTK 4.8's GL renderer on this KGSL/X11 copy path presents transparent
        # or stale widget buffers. Cairo draws GTK widgets only. Mutter, WebGL,
        # GL areas, Vulkan and other clients keep their hardware contexts.
        export GSK_RENDERER=cairo
        # Android already schedules presentation. Avoid a second wait in
        # Mesa on the copy-based X11 path. Keep the tested serial GL path.
        export MESA_VK_WSI_PRESENT_MODE=immediate vblank_mode=0
    fi
    echo 'GNOME GPU composition: compatible window texture uploads enabled.'
fi
# Follow the GNOME monitor scale through XSettings, including live changes.
unset GDK_SCALE GDK_DPI_SCALE QT_SCALE_FACTOR
export QT_AUTO_SCREEN_SCALE_FACTOR=1
# Bundles with both GTK styles must not load the GTK 3 theme and then
# initialize GTK 2 during style enumeration. Qt falls back if the plugin
# isn't present. Respect an explicit platform theme supplied by the user.
export QT_QPA_PLATFORMTHEME="${QT_QPA_PLATFORMTHEME:-gtk2}"
export NO_AT_BRIDGE=1
export XDG_RUNTIME_DIR=/run/user/1000
. /run/androix/video-acceleration.sh
export PATH="$XDG_RUNTIME_DIR/drioddesk/bin:$PATH"
export XDG_DATA_DIRS="$XDG_RUNTIME_DIR/drioddesk:/usr/local/share:/usr/share"
exec dbus-run-session -- /bin/bash /run/androix/gnome-ready.sh
