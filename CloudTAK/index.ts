// WMD Plotter for CloudTAK: draws the live hazard overlays of a WMD Plotter server on the map.
// Built as a runtime bundle (@tak-ps/plugin), so an administrator uploads it under Admin →
// Plugins and CloudTAK itself is not rebuilt.
import type { App } from 'vue';
import { markRaw } from 'vue';
import type { MenuItemConfig, PluginAPI, PluginInstance } from '@tak-ps/cloudtak';
import { IconBiohazard } from '@tabler/icons-vue';
import WmdPlotterPanel from './lib/WmdPlotterPanel.vue';
import { outOfDate, overlayState, setApi, start, stop } from './lib/overlays.ts';

const KEY = 'plugin-wmd-plotter';
const ROUTE = 'home-menu-plugin-wmd-plotter';

export default class WmdPlotterPlugin implements PluginInstance {
    constructor(private api: PluginAPI) {}

    static async install(_app: App, api: PluginAPI): Promise<WmdPlotterPlugin> {
        setApi(api);
        api.routes.add({ path: KEY, name: ROUTE, component: markRaw(WmdPlotterPanel) }, 'home-menu');
        return new WmdPlotterPlugin(api);
    }

    async enable(): Promise<void> {
        this.api.menu.add({
            key: KEY,
            label: 'WMD Plotter',
            route: ROUTE,
            tooltip: 'CBRN hazard overlays',
            description: 'Live plume, blast, radiation and ERG zones from WMD Plotter',
            icon: markRaw(IconBiohazard) as MenuItemConfig['icon'],
            badge: () => {
                if (outOfDate.value || overlayState.problem) return '!';
                return overlayState.overlays.length ? String(overlayState.overlays.length) : undefined;
            },
        });
        // Not awaited: CloudTAK enables plugins one after another, and this one waits on a server.
        void start();
    }

    async disable(): Promise<void> {
        try {
            this.api.menu.remove(KEY);
        } catch {
            /* the map store isn't loaded yet */
        }
        stop();
    }
}
