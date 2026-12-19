import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

export default class DroidDeskGrid extends Extension {
    enable() {
        this.grid = Main.overview._overview.controls.appDisplay._grid;
        this.original = this.grid._gridModes;
        this.currentSize = this.grid.layout_manager.fixed_icon_size;
        this.changed = Main.layoutManager.connect('monitors-changed', () => this.update());
        this.update();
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
        this.grid._currentMode = -1;
        this.grid.setGridModes(this.original);
        this.grid.layout_manager.fixed_icon_size = this.currentSize;
        this.grid = null;
    }
}
