package com.atakmap.android.wmdplotter;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import android.util.Log;

import com.atakmap.android.dropdown.DropDown;
import com.atakmap.android.dropdown.DropDownReceiver;
import com.atakmap.android.ipc.AtakBroadcast;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.wmdplotter.plugin.R;

import java.io.File;
import java.io.FileWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The WMD Plotter panel. Lets an ATAK operator point at a WMD Plotter server, pull the live
 * CBRN hazard overlay (plume, blast, radiation, ERG, dense-gas, fire/smoke zones) as KML and
 * render it on the map, optionally refreshing on an interval. Also offers a one-shot TAK Data
 * Package download for servers that expose it.
 *
 * <p>Data path: WMD Plotter serves a per-user live feed at
 * {@code /kml/live/{token}.kml}. That token is the credential (the same link Google Earth
 * uses), so the plugin needs only the server URL and the token — both pasted from the web app.
 * Fetched KML is written to the ATAK tools directory and handed to ATAK's import framework,
 * which renders it exactly like any other KML overlay and lists it in Overlay Manager.
 */
public class WmdPlotterDropDownReceiver extends DropDownReceiver
        implements DropDown.OnStateListener {

    public static final String TAG = "WmdPlotterDropDown";

    public static final String SHOW_PLUGIN = "com.atakmap.android.wmdplotter.SHOW_PLUGIN";

    private static final String PREFS_NAME        = "wmdplotter_prefs";
    private static final String PREF_SERVER_URL   = "server_url";
    private static final String PREF_FEED_TOKEN   = "feed_token";
    private static final String PREF_SELF_SIGNED  = "allow_self_signed";
    private static final String PREF_AUTO_REFRESH = "auto_refresh";
    private static final String PREF_INTERVAL_SEC = "interval_sec";

    private static final int MIN_INTERVAL_SEC = 15;
    private static final int DEFAULT_INTERVAL_SEC = 60;

    /** ATAK import framework contract (values mirror
     *  com.atakmap.android.importexport.ImportReceiver's constants). Using the wire values
     *  keeps this independent of SDK class internals. */
    private static final String ACTION_IMPORT_DATA = "com.atakmap.android.importexport.IMPORT_DATA";
    private static final String EXTRA_CONTENT       = "importer_content_type";
    private static final String EXTRA_MIME_TYPE     = "importer_mime_type";
    private static final String EXTRA_URI           = "importer_uri";
    private static final String EXTRA_SHOW_NOTIFY   = "importer_show_notifications";
    private static final String EXTRA_ZAP           = "importer_zap";

    private final Context pluginContext;
    private final SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScheduledFuture<?> refreshTask;

    private final View mainView;
    private EditText etServer;
    private EditText etToken;
    private EditText etInterval;
    private CheckBox cbSelfSigned;
    private CheckBox cbAuto;
    private TextView tvStatus;

    public WmdPlotterDropDownReceiver(MapView mapView, Context context) {
        super(mapView);
        this.pluginContext = context;
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        mainView = LayoutInflater.from(context).inflate(R.layout.main_layout, null);
        bindViews();
        restorePrefs();
        wireActions();
    }

    private void bindViews() {
        etServer     = mainView.findViewById(R.id.et_server);
        etToken      = mainView.findViewById(R.id.et_token);
        etInterval   = mainView.findViewById(R.id.et_interval);
        cbSelfSigned = mainView.findViewById(R.id.cb_self_signed);
        cbAuto       = mainView.findViewById(R.id.cb_auto);
        tvStatus     = mainView.findViewById(R.id.tv_status);
    }

    private void restorePrefs() {
        etServer.setText(prefs.getString(PREF_SERVER_URL, ""));
        etToken.setText(prefs.getString(PREF_FEED_TOKEN, ""));
        cbSelfSigned.setChecked(prefs.getBoolean(PREF_SELF_SIGNED, true));
        cbAuto.setChecked(prefs.getBoolean(PREF_AUTO_REFRESH, false));
        etInterval.setText(String.valueOf(prefs.getInt(PREF_INTERVAL_SEC, DEFAULT_INTERVAL_SEC)));
    }

    private void savePrefs() {
        prefs.edit()
                .putString(PREF_SERVER_URL, WmdPlotterClient.normalizeBase(etServer.getText().toString()))
                .putString(PREF_FEED_TOKEN, etToken.getText().toString().trim())
                .putBoolean(PREF_SELF_SIGNED, cbSelfSigned.isChecked())
                .putBoolean(PREF_AUTO_REFRESH, cbAuto.isChecked())
                .putInt(PREF_INTERVAL_SEC, readInterval())
                .apply();
    }

    private void wireActions() {
        Button btnTest = mainView.findViewById(R.id.btn_test);
        Button btnFetch = mainView.findViewById(R.id.btn_fetch);
        Button btnDownload = mainView.findViewById(R.id.btn_download);

        btnTest.setOnClickListener(v -> testConnection());
        btnFetch.setOnClickListener(v -> fetchAndPlot(false));
        btnDownload.setOnClickListener(v -> downloadDataPackage());

        cbAuto.setOnCheckedChangeListener((buttonView, isChecked) -> {
            savePrefs();
            if (isChecked) startAutoRefresh(); else stopAutoRefresh();
        });
    }

    // ── Actions ──────────────────────────────────────────────────────────────

    private void testConnection() {
        savePrefs();
        String base = currentBase();
        if (base.isEmpty()) {
            setStatus("Enter a server URL first.");
            return;
        }
        setStatus("Testing " + base + " …");
        final boolean selfSigned = cbSelfSigned.isChecked();
        executor.execute(() -> {
            WmdPlotterClient client = new WmdPlotterClient(selfSigned);
            WmdPlotterClient.Health h = client.health(base);
            postStatus(h.reachable
                    ? "Connected — " + h.message
                    : "Not reachable — " + h.message);
        });
    }

    private void fetchAndPlot(boolean silent) {
        if (!silent) savePrefs();
        final String base = currentBase();
        final String token = etToken.getText().toString().trim();
        final boolean selfSigned = cbSelfSigned.isChecked();

        if (base.isEmpty()) { setStatus("Enter a server URL first."); return; }
        if (token.isEmpty()) { setStatus("Enter a feed token (Export → Google Earth in WMD Plotter)."); return; }

        if (!silent) setStatus("Fetching overlays …");
        executor.execute(() -> {
            WmdPlotterClient client = new WmdPlotterClient(selfSigned);
            try {
                String kml = client.fetchLiveKml(base, token);
                File out = writeKml(kml);
                importKml(out);
                postStatus("Plotted overlays — imported " + out.getName()
                        + " (" + kml.length() + " bytes)");
            } catch (Exception e) {
                Log.w(TAG, "fetch/plot failed", e);
                postStatus("Fetch failed — " + safeMsg(e));
                if (silent) {
                    // Auto-refresh hit an error; leave it running but surface it once.
                    postToast("WMD Plotter refresh failed: " + safeMsg(e));
                }
            }
        });
    }

    private void downloadDataPackage() {
        savePrefs();
        final String base = currentBase();
        final boolean selfSigned = cbSelfSigned.isChecked();
        if (base.isEmpty()) { setStatus("Enter a server URL first."); return; }

        setStatus("Requesting TAK Data Package …");
        executor.execute(() -> {
            WmdPlotterClient client = new WmdPlotterClient(selfSigned);
            try {
                File dir = importDir();
                File zip = new File(dir, "wmd_plotter_datapackage.zip");
                long bytes = client.downloadDataPackage(base, zip);
                importDataPackage(zip);
                postStatus("Data package imported (" + bytes + " bytes)");
            } catch (Exception e) {
                Log.w(TAG, "data package download failed", e);
                postStatus("Data package failed — " + safeMsg(e));
            }
        });
    }

    // ── Auto refresh ───────────────────────────────────────────────────────

    private void startAutoRefresh() {
        stopAutoRefresh();
        int interval = readInterval();
        setStatus("Auto-refresh on — every " + interval + "s");
        refreshTask = scheduler.scheduleWithFixedDelay(
                () -> fetchAndPlot(true), 0, interval, TimeUnit.SECONDS);
    }

    private void stopAutoRefresh() {
        if (refreshTask != null) {
            refreshTask.cancel(false);
            refreshTask = null;
        }
    }

    private int readInterval() {
        try {
            int v = Integer.parseInt(etInterval.getText().toString().trim());
            return Math.max(MIN_INTERVAL_SEC, v);
        } catch (Exception e) {
            return DEFAULT_INTERVAL_SEC;
        }
    }

    // ── KML / import plumbing ────────────────────────────────────────────────

    private File importDir() {
        File dir = new File(android.os.Environment.getExternalStorageDirectory(),
                "atak/tools/wmdplotter");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private File writeKml(String kml) throws Exception {
        File out = new File(importDir(), "wmd_overlay.kml");
        try (FileWriter w = new FileWriter(out, false)) {
            w.write(kml);
        }
        return out;
    }

    private void importKml(File file) {
        Intent i = new Intent(ACTION_IMPORT_DATA);
        i.putExtra(EXTRA_CONTENT, "KML");
        i.putExtra(EXTRA_MIME_TYPE, "application/vnd.google-earth.kml+xml");
        i.putExtra(EXTRA_URI, Uri.fromFile(file).toString());
        i.putExtra(EXTRA_SHOW_NOTIFY, false);
        // Replace the previous WMD overlay on each refresh so zones don't stack up.
        i.putExtra(EXTRA_ZAP, true);
        AtakBroadcast.getInstance().sendBroadcast(i);
    }

    private void importDataPackage(File zip) {
        Intent i = new Intent(ACTION_IMPORT_DATA);
        i.putExtra(EXTRA_CONTENT, "Mission Package");
        i.putExtra(EXTRA_MIME_TYPE, "application/zip");
        i.putExtra(EXTRA_URI, Uri.fromFile(zip).toString());
        i.putExtra(EXTRA_SHOW_NOTIFY, true);
        AtakBroadcast.getInstance().sendBroadcast(i);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private String currentBase() {
        return WmdPlotterClient.normalizeBase(etServer.getText().toString());
    }

    private void setStatus(String text) {
        if (tvStatus != null) tvStatus.setText(text);
    }

    private void postStatus(String text) {
        mainHandler.post(() -> setStatus(text));
    }

    private void postToast(String text) {
        mainHandler.post(() ->
                Toast.makeText(getMapView().getContext(), text, Toast.LENGTH_LONG).show());
    }

    private static String safeMsg(Exception e) {
        String m = e.getMessage();
        return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
    }

    // ── DropDownReceiver ──────────────────────────────────────────────────────

    @Override
    public void onReceive(Context context, Intent intent) {
        if (SHOW_PLUGIN.equals(intent.getAction())) {
            showDropDown(mainView, HALF_WIDTH, FULL_HEIGHT, FULL_WIDTH, HALF_HEIGHT, this);
        }
    }

    @Override public void onDropDownSelectionRemoved() { }
    @Override public void onDropDownClose() { }
    @Override public void onDropDownSizeChanged(double width, double height) { }
    @Override public void onDropDownVisible(boolean visible) { }

    @Override
    public void disposeImpl() {
        stopAutoRefresh();
        scheduler.shutdownNow();
        executor.shutdownNow();
    }
}
