# Sourced by the Android supervisor only inside its private mount namespace.
# Match the Linux node to the Android device that was selected. Never expose
# the full input directory, hidraw, host storage, hubs or USB root buses.
is_gamepad() {
    local KEY ABS LOW BUTTONS
    read -r KEY < "$1/capabilities/key" || return 1
    read -r ABS < "$1/capabilities/abs" || return 1
    # Android arm64 sysfs outputs unsigned long bitmaps, high word first.
    set -- $KEY
    if [ "$#" -ge 6 ]; then
        while [ "$#" -gt 6 ]; do shift; done
        [ $((0x$1 & 0x400)) -eq 0 ] || return 1
    fi
    while [ "$#" -gt 5 ]; do shift; done
    [ "$#" -eq 5 ] || return 1
    # Android mksh arithmetic can be limited to 32 bits. Extract the high
    # half as text rather than shifting a 64-bit number.
    [ "${#1}" -gt 8 ] || return 1
    BUTTONS=${1%????????}
    LOW=$((0x$5))
    # BTN_JOYSTICK or BTN_GAMEPAD, no BTN_TOUCH/keyboard, and two axes.
    [ "$((0x$BUTTONS))" -ne 0 ] &&
        [ $((LOW & 0x7ffffc00)) -eq 0 ] || return 1
    set -- $ABS
    while [ "$#" -gt 1 ]; do shift; done
    [ "$#" -eq 1 ] && [ $((0x$1 & 3)) -eq 3 ]
}

# Android creates a private, short-lived FIFO only for a focused rooted
# desktop. Pass a single read-only descriptor, never a host input directory.
sync_keyboard() {
    local PIPE ID IDS VENDOR PRODUCT SYS V P BUS
    for PIPE in "$CONTROL"/key-focus-*; do
        [ -p "$PIPE" ] && [ ! -L "$PIPE" ] || continue
        ID=${PIPE##*/}
        IDS=${ID#key-focus-}
        VENDOR=${IDS%%-*}
        IDS=${IDS#*-}
        PRODUCT=${IDS%%-*}
        case "$VENDOR$PRODUCT" in *[!0-9]*|'') continue;; esac
        [ "$ID" != "${KEYBOARD_LEASE:-}" ] || continue
        KEYBOARD_LEASE=$ID
        for SYS in /sys/class/input/event*; do
            read -r BUS < "$SYS/device/id/bustype" || continue
            case "$BUS" in 0003|0005) ;; *) continue;; esac
            read -r V < "$SYS/device/id/vendor" || continue
            read -r P < "$SYS/device/id/product" || continue
            [ "$((0x$V))" = "$VENDOR" ] && [ "$((0x$P))" = "$PRODUCT" ] || continue
            chroot "${KEYBOARD_ROOT:-$ROOT}" /usr/bin/python3 -I /run/androix/keyboard-grab.py "$ID" 7<"/dev/input/${SYS##*/}" &
        done
    done
    return 0
}

sync_devices() {
    local KIND A B C NODE ID DEV BUS ADDR SYS PRODUCT VENDOR PAD TARGET NUM
    mkdir -p "$ROOT/dev/input" "$ROOT/dev/bus/usb" "$ROOT/run/udev/data"
    for NODE in "$ROOT"/dev/input/event* "$ROOT"/dev/bus/usb/*/*; do
        [ -c "$NODE" ] || continue
        chmod 000 "$NODE"
        rm -f "$NODE"
    done
    while read -r KIND A B C; do
        case "$KIND" in
            pad)
                for NODE in /sys/class/input/event*; do
                    [ -f "$NODE/device/id/vendor" ] || continue
                    ID=${NODE##*/}
                    PAD="$NODE/device"
                    read -r VENDOR < "$PAD/id/vendor" || continue
                    read -r PRODUCT < "$PAD/id/product" || continue
                    [ "$((0x$VENDOR))" = "$A" ] && [ "$((0x$PRODUCT))" = "$B" ] || continue
                    is_gamepad "$PAD" || continue
                    TARGET="$ROOT/dev/input/$ID"
                    [ ! -e "$TARGET" ] || continue
                    copy_device "/dev/input/$ID" "$TARGET" || continue
                    chmod 400 "$TARGET"
                    chown 1000:1000 "$TARGET"
                    read -r NUM < "$NODE/dev" || continue
                    printf 'E:ID_INPUT=1\nE:ID_INPUT_JOYSTICK=1\nG:seat\n' > "$ROOT/run/udev/data/c$NUM"
                    echo "Game controller connected: $ID"
                done ;;
            usb)
                case "$A" in /dev/bus/usb/[0-9][0-9][0-9]/[0-9][0-9][0-9]) ;; *) continue;; esac
                [ -c "$A" ] || continue
                for SYS in /sys/bus/usb/devices/*-*; do
                    [ -f "$SYS/busnum" ] && [ -f "$SYS/devnum" ] || continue
                    read -r BUS < "$SYS/busnum" || continue
                    read -r ADDR < "$SYS/devnum" || continue
                    [ "$(printf '/dev/bus/usb/%03d/%03d' "$BUS" "$ADDR")" = "$A" ] || continue
                    read -r VENDOR < "$SYS/idVendor" || continue
                    read -r PRODUCT < "$SYS/idProduct" || continue
                    [ "$((0x$VENDOR))" = "$B" ] && [ "$((0x$PRODUCT))" = "$C" ] || continue
                    mkdir -p "$ROOT${A%/*}"
                    copy_device "$A" "$ROOT$A" || continue
                    chmod 600 "$ROOT$A"
                    chown 1000:1000 "$ROOT$A"
                    echo "Authorized USB accessory connected: $A"
                    break
                done ;;
        esac
    done < "$CONTROL/devices"
}
