package com.atakmap.android.wmdplotter.plugin;

import com.atak.plugins.impl.AbstractPlugin;
import com.atak.plugins.impl.PluginContextProvider;
import com.atakmap.android.wmdplotter.WmdPlotterMapComponent;
import gov.tak.api.plugin.IServiceController;

/**
 * Plugin entry point. Wires the plugin tool (toolbar button) to the map component that
 * hosts the WMD Plotter drop-down panel. Mirrors the AbstractPlugin pattern used across
 * the TAK plugin suite.
 */
public class WmdPlotterLifecycle extends AbstractPlugin {

    public WmdPlotterLifecycle(IServiceController serviceController) {
        super(serviceController,
                new WmdPlotterTool(serviceController
                        .getService(PluginContextProvider.class)
                        .getPluginContext()),
                new WmdPlotterMapComponent());
    }
}
