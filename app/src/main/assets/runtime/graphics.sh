#!/bin/bash
# Sourced by GNOME and GPU app launchers; verify rendering, not just device nodes.
unset LIBGL_ALWAYS_SOFTWARE GALLIUM_DRIVER MESA_LOADER_DRIVER_OVERRIDE VK_ICD_FILENAMES VK_DRIVER_FILES TU_DEBUG MESA_VK_WSI_DEBUG LIBGL_KOPPER_DRI2 LIBGL_KOPPER_DISABLE GALLIUM_THREAD mesa_glthread ZINK_DESCRIPTORS
export MESA_SHADER_CACHE_MAX_SIZE=256M
GPU_OK=0
if [ "${ANDROIX_GPU_FALLBACK:-0}" != 1 ] && [ "$(cat /run/androix/graphics 2>/dev/null)" = auto ]; then
    if [ -r /dev/kgsl-3d0 ] && [ -w /dev/kgsl-3d0 ] && [ -f /opt/androix-gpu/turnip-v1 ]; then
        # Sysmem avoids tile resolve corruption seen with some Adreno drivers.
        export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink TU_DEBUG=noconform,sysmem
        # Stock Debian Zink cannot import this Android X server's buffers.
        # Turnip still renders on the GPU; only X11 presentation uses a copy.
        export MESA_VK_WSI_DEBUG=sw LIBGL_KOPPER_DRI2=1
        # Serialize GL submissions for the compatible KGSL presentation path.
        export GALLIUM_THREAD=0 mesa_glthread=false ZINK_DESCRIPTORS=lazy
        export VK_ICD_FILENAMES=/opt/androix-gpu/freedreno_icd.aarch64.json
        export VK_DRIVER_FILES="$VK_ICD_FILENAMES"
    fi
    if [ -r /dev/kgsl-3d0 ] || [ -r /dev/dri/renderD128 ]; then
        if GL_REPORT=$(timeout -k 2 20 glxinfo -B 2>&1); then
            RENDERER=$(printf '%s\n' "$GL_REPORT" | sed -n 's/^OpenGL renderer string: //p' | head -1)
            if [ -n "$RENDERER" ] && ! printf '%s' "$RENDERER" | grep -Eiq 'llvmpipe|softpipe|lavapipe|software'; then
                if timeout -k 2 20 glmark2 --off-screen --size 64x64 --benchmark build:duration=1.0 >/tmp/androix-gpu-probe.log 2>&1; then
                    GPU_OK=1
                    echo "ANDROIX_RENDERER=GPU · $RENDERER"
                else
                    echo 'GPU context opened but the render test failed; using software.'
                    tail -n 12 /tmp/androix-gpu-probe.log
                fi
            else
                echo "Graphics probe selected ${RENDERER:-an unknown renderer}; using software."
            fi
        else
            echo 'GPU driver could not open a working GL context; using software.'
            printf '%s\n' "$GL_REPORT" | tail -n 8
        fi
    fi
fi
export ANDROIX_GPU_ACTIVE="$GPU_OK"
if [ "$GPU_OK" != 1 ]; then
    unset MESA_LOADER_DRIVER_OVERRIDE VK_ICD_FILENAMES VK_DRIVER_FILES TU_DEBUG MESA_VK_WSI_DEBUG LIBGL_KOPPER_DRI2 LIBGL_KOPPER_DISABLE GALLIUM_THREAD mesa_glthread ZINK_DESCRIPTORS
    export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe
    echo 'ANDROIX_RENDERER=Software · llvmpipe'
fi
