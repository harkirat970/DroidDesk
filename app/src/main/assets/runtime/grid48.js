import {Extension, InjectionManager} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

export default class DroidDeskGrid extends Extension {
    enable() {
        this.grid = Main.overview._overview.controls.appDisplay._grid;
        this.original = this.grid._gridModes;
        this.currentSize = this.grid.layout_manager.fixed_icon_size;
        // Anland also announces a monitor change when adaptive refresh changes.
        // GNOME 48's Overview._relayout unconditionally hides the app drawer.
        // Keep all monitor notifications, suppress just the synchronous hide
        // for an unchanged single-screen layout. Never reopen a dismissed drawer.
        this.injections = new InjectionManager();
        this.geometry = this.layoutKey();
        this.keepOverview = false;
        const extension = this;
        this.injections.overrideMethod(Main.layoutManager, 'emit', original => function (name, ...args) {
            if (name !== 'monitors-changed')
                return original.call(this, name, ...args);
            const next = extension.layoutKey();
            const previous = extension.keepOverview;
            extension.keepOverview = next !== null && next === extension.geometry;
            extension.geometry = next;
            try {
                return original.call(this, name, ...args);
            } finally {
                extension.keepOverview = previous;
            }
        });
        this.injections.overrideMethod(Main.overview, 'hide', original => function (...args) {
            if (!extension.keepOverview)
                return original.apply(this, args);
        });
        this.changed = Main.layoutManager.connect('monitors-changed', () => {
            if (!this.keepOverview)
                this.update();
        });
        this.update();
    }

    layoutKey() {
        const m = Main.layoutManager.primaryMonitor;
        if (!m || Main.layoutManager.monitors.length !== 1)
            return null;
        return [m.index, m.x, m.y, m.width, m.height, m.geometry_scale].join(':');
    }

    update() {
        const monitor = Main.layoutManager.primaryMonitor;
        if (!monitor)
            return;
        const landscape = monitor.width >= monitor.height;
        const height = monitor.height;
        const compact = height < 760;
        const rows = compact ? 2 : Math.min(5, Math.floor(height / 250));
        const columns = Math.min(landscape ? 7 : 4, Math.max(3, Math.floor(monitor.width / 175)));
        // Reflow the grid, letting GNOME paginate and preserve folder membership.
        this.grid._currentMode = -1;
        this.grid.setGridModes([{rows, columns}]);
        this.grid.layout_manager.fixed_icon_size = compact ? 48 : 64;
    }

    disable() {
        Main.layoutManager.disconnect(this.changed);
        this.injections.clear();
        this.grid._currentMode = -1;
        this.grid.setGridModes(this.original);
        this.grid.layout_manager.fixed_icon_size = this.currentSize;
        this.grid = null;
    }
}
