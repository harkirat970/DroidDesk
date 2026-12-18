// GNOME 43 phone layout and window controls.
const Main = imports.ui.main;
const St = imports.gi.St;
const Pango = imports.gi.Pango;
const Meta = imports.gi.Meta;
const GLib = imports.gi.GLib;

class PhoneGrid {
    enable() {
        // On GNOME 43 a touchscreen can activate the OSK even when the
        // accessibility switch is off. Let that switch be the sole authority.
        const keyboard = Main.keyboard;
        this.steam = false;
        this.mouse = false;
        this.dragEnded = global.display.connect('grab-op-end', () => this.clearPreview());
        this.focusChanged = global.display.connect('notify::focus-window', () => this.syncInput());
        this.syncInput();
        if (keyboard && keyboard._lastDeviceIsTouchscreen && keyboard._syncEnabled) {
            this.touchDetector = keyboard._lastDeviceIsTouchscreen;
            this.manualOnly = () => false;
            keyboard._lastDeviceIsTouchscreen = this.manualOnly;
            keyboard._syncEnabled();
        }
        // Steam's Chromium fields request an OSK as soon as they get focus,
        // including when accessibility typing is enabled for other apps.
        if (keyboard) {
            this.keyboardChanged = keyboard.connect('visibility-changed', () => {
                if (this.steam && keyboard.visible)
                    keyboard.close();
            });
        }
        this.grid = Main.overview._overview.controls.appDisplay._grid;
        this.childAdded = this.grid.connect('actor-added', (_, item) => this.wrapName(item, this.wrapNames));
        this.previousSize = this.grid.layout_manager.fixed_icon_size;
        this.previousModes = this.grid._gridModes;
        this.context = St.ThemeContext.get_for_stage(global.stage);
        this.scaleChanged = this.context.connect('notify::scale-factor', () => this.update());
        this.monitorsChanged = Main.layoutManager.connect('monitors-changed', () => this.update());
        this.update();
    }

    clearPreview() {
        // A cancelled client-side move can leave GNOME 43's blue snap overlay
        // above the entire desktop, even after focus moves to another app.
        const preview = Main.wm._tilePreview;
        if (preview?.visible) {
            Main.wm._hideTilePreview();
            preview.hide();
        }
    }

    fitRestoredWindow() {
        if (this.fitTimer)
            GLib.source_remove(this.fitTimer);
        // Let Qt finish restoring its saved bounds and X11 apply the hints.
        this.fitTimer = GLib.timeout_add(GLib.PRIORITY_DEFAULT, 350, () => {
            this.fitTimer = 0;
            const win = this.window;
            if (!win || win.get_window_type() !== Meta.WindowType.NORMAL ||
                win.is_fullscreen() || win.get_maximized() || win.minimized || !win.allows_resize())
                return GLib.SOURCE_REMOVE;
            const area = win.get_work_area_current_monitor();
            const frame = win.get_frame_rect();
            if (frame.height >= area.height || frame.width >= area.width ||
                frame.y < area.y || frame.x + frame.width < area.x + 96 ||
                frame.x > area.x + area.width - 96) {
                const width = Math.min(frame.width, Math.floor(area.width * .9));
                const height = Math.min(frame.height, Math.floor(area.height * .86));
                win.move_resize_frame(false, area.x + Math.floor((area.width - width) / 2),
                    area.y + Math.floor((area.height - height) / 2), width, height);
            }
            return GLib.SOURCE_REMOVE;
        });
    }

    syncInput() {
        this.clearPreview();
        const win = global.display.focus_window;
        this.windowSignals?.forEach(id => this.window.disconnect(id));
        this.window = win;
        this.windowSignals = win ? ['maximized-horizontally', 'maximized-vertically', 'fullscreen']
            .map(prop => win.connect('notify::' + prop, () => this.fitRestoredWindow())) : [];
        this.fitRestoredWindow();
        const steam = !!win && [win.get_wm_class(), win.get_wm_class_instance()]
            .some(name => /^steam(?:webhelper)?(?:\.exe)?$/i.test(name || ''));
        if (steam && Main.keyboard)
            Main.keyboard.close();
        const mouse = steam || (!!win && [win.get_wm_class(), win.get_wm_class_instance()]
            .some(name => /^(?:org\.telegram\.desktop|telegram[-_]?desktop|telegram|blender|obsidian|chatgpt)$/i.test(name || '')));
        if (this.mouse !== mouse)
            print(mouse ? 'ANDROIX_POINTER=mouse' : 'ANDROIX_POINTER=default');
        this.mouse = mouse;
        this.steam = steam;
    }

    wrapName(item, enabled) {
        const text = item.icon?.label?.clutter_text;
        if (!text)
            return;
        if (enabled && !item._droiddeskLabel) {
            item._droiddeskLabel = { hover: item._expandTitleOnHover, wrap: text.line_wrap,
                mode: text.line_wrap_mode, alignment: text.line_alignment, ellipsize: text.ellipsize };
            item._expandTitleOnHover = false;
            text.set({ line_wrap: true, line_wrap_mode: Pango.WrapMode.WORD_CHAR,
                line_alignment: Pango.Alignment.CENTER, ellipsize: Pango.EllipsizeMode.END });
        } else if (!enabled && item._droiddeskLabel) {
            const original = item._droiddeskLabel;
            item._expandTitleOnHover = original.hover;
            text.set({ line_wrap: original.wrap, line_wrap_mode: original.mode,
                line_alignment: original.alignment, ellipsize: original.ellipsize });
            delete item._droiddeskLabel;
        }
    }

    update() {
        const monitor = Main.layoutManager.primaryMonitor;
        if (!monitor)
            return;
        const width = monitor.width / this.context.scale_factor;
        const height = monitor.height / this.context.scale_factor;
        const landscape = width >= height;
        this.wrapNames = height >= 520 && width >= 500;
        if (this.wrapNames)
            this.grid.add_style_class_name('droiddesk-grid');
        else
            this.grid.remove_style_class_name('droiddesk-grid');
        this.grid.get_children().forEach(item => this.wrapName(item, this.wrapNames));
        const rows = landscape ? 2 : 4;
        const columns = landscape ? (width >= 1440 ? 6 : width >= 1024 ? 5 : 4) : 3;
        // Leave space for the search field, workspace previews and dock.
        // Fall back to GNOME sizing for very small custom displays.
        const size = Math.min(128, Math.floor(Math.min(width * .68 / columns - 48,
            height * .46 / rows - 64) / 8) * 8);
        this.apply([{rows, columns}], size >= 48 ? size : -1);
    }

    apply(modes, size) {
        this.grid._setGridMode(-1);
        this.grid.layout_manager.fixed_icon_size = size;
        this.grid.setGridModes(modes);
        if (modes.length === 1)
            this.grid._setGridMode(0);
        // GNOME 43 caches the last allocation. A changed row count or
        // fixed-icon-size alone does not invalidate previously created icons.
        const layout = this.grid.layout_manager;
        // Changing the mode after GNOME populated the drawer doesn't move
        // existing icons. Repack overflow before the next allocation.
        if (modes.length === 1 && layout.nPages > 0)
            layout._updatePages();
        if (layout._pageWidth > 0 && layout._pageHeight > 0) {
            const width = layout._pageWidth;
            layout._pageWidth = 0;
            layout.adaptToSize(width, layout._pageHeight);
        }
        this.grid.queue_relayout();
    }

    disable() {
        global.display.disconnect(this.dragEnded);
        if (this.fitTimer)
            GLib.source_remove(this.fitTimer);
        this.fitTimer = 0;
        global.display.disconnect(this.focusChanged);
        this.windowSignals.forEach(id => this.window.disconnect(id));
        this.windowSignals = [];
        this.window = null;
        if (this.keyboardChanged)
            Main.keyboard.disconnect(this.keyboardChanged);
        print('ANDROIX_POINTER=default');
        if (this.touchDetector && Main.keyboard._lastDeviceIsTouchscreen === this.manualOnly) {
            Main.keyboard._lastDeviceIsTouchscreen = this.touchDetector;
            Main.keyboard._syncEnabled();
        }
        this.context.disconnect(this.scaleChanged);
        Main.layoutManager.disconnect(this.monitorsChanged);
        this.grid.disconnect(this.childAdded);
        this.grid.get_children().forEach(item => this.wrapName(item, false));
        this.grid.remove_style_class_name('droiddesk-grid');
        this.apply(this.previousModes, this.previousSize);
        this.grid = null;
    }
}

function init() {
    return new PhoneGrid();
}
