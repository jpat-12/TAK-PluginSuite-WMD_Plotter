package com.atakmap.android.wmdplotter.plugin;

import android.content.Context;
import com.atak.plugins.impl.AbstractPluginTool;

/**
 * Toolbar entry for the plugin. Tapping it broadcasts SHOW_PLUGIN, which
 * {@link com.atakmap.android.wmdplotter.WmdPlotterMapComponent} registers to open the
 * drop-down panel.
 */
public class WmdPlotterTool extends AbstractPluginTool {

    public WmdPlotterTool(Context context) {
        super(context,
                context.getString(R.string.app_name),
                context.getString(R.string.app_name),
                context.getResources().getDrawable(R.drawable.ic_launcher),
                "com.atakmap.android.wmdplotter.SHOW_PLUGIN");
    }
}
