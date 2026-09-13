package com.atakmap.android.wmdplotter;

import android.content.Context;
import android.content.Intent;

import com.atakmap.android.dropdown.DropDownMapComponent;
import com.atakmap.android.ipc.AtakBroadcast.DocumentedIntentFilter;
import com.atakmap.android.maps.MapView;
import android.util.Log;

/**
 * Map component for the WMD Plotter plugin. Registers the drop-down receiver that renders
 * the panel and drives fetching of CBRN hazard overlays from a WMD Plotter server.
 */
public class WmdPlotterMapComponent extends DropDownMapComponent {

    public static final String TAG = "WmdPlotterMapComponent";

    private WmdPlotterDropDownReceiver dropDown;

    @Override
    public void onCreate(final Context context, Intent intent, final MapView view) {
        context.setTheme(com.atakmap.android.wmdplotter.plugin.R.style.ATAKPluginTheme);
        super.onCreate(context, intent, view);

        dropDown = new WmdPlotterDropDownReceiver(view, context);

        DocumentedIntentFilter filter = new DocumentedIntentFilter();
        filter.addAction(WmdPlotterDropDownReceiver.SHOW_PLUGIN,
                "Show the WMD Plotter panel");
        registerDropDownReceiver(dropDown, filter);

        Log.d(TAG, "WMD Plotter component created");
    }

    @Override
    protected void onDestroyImpl(Context context, MapView view) {
        Log.d(TAG, "WMD Plotter component destroying");
        if (dropDown != null) dropDown.dispose();
        super.onDestroyImpl(context, view);
    }
}
