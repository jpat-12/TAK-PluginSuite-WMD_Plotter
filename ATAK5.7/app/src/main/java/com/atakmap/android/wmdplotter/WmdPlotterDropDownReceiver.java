package com.atakmap.android.wmdplotter;

import android.content.Context;
import android.content.Intent;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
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
import com.atakmap.android.importexport.ImportExportMapComponent;
import com.atakmap.android.importexport.ImportReceiver;
import com.atakmap.android.ipc.AtakBroadcast;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.wmdplotter.plugin.R;
import com.atakmap.spatial.file.KmlFileSpatialDb;

import java.io.File;
import java.io.FileWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The WMD Plotter panel. Lets an ATAK operator point at a WMD Plotter server, pull the live
 * CBRN hazard overlay (plume, blast, radiation, ERG, dense-gas, fire/smoke zones) as KML and
 * render it on the map, optionally refreshing on an interval. Also imports a TAK Data Package
 * from a package link, or straight from servers that expose one.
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
    private static final String PREF_FEED         = "feed_token";
    /** Legacy global trust-all toggle; removed on save and never read. */
    private static final String PREF_LEGACY_SELF_SIGNED = "allow_self_signed";
    /** Per-server pinned certificate: key prefix + lower-case host, value SHA-256 fingerprint. */
    private static final String PREF_CERT_PIN_PREFIX = "cert_pin.";
    private static final String PREF_AUTO_REFRESH = "auto_refresh";
    private static final String PREF_INTERVAL_SEC = "interval_sec";

    private static final int MIN_INTERVAL_SEC = 15;
    private static final int DEFAULT_INTERVAL_SEC = 60;

    private final Context pluginContext;
    private final SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScheduledFuture<?> refreshTask;
    /** Set while a fetch runs, so a slow server can't queue up auto-refreshes behind it. */
    private final AtomicBoolean fetching = new AtomicBoolean();

    private final View mainView;
    private EditText etServer;
    private EditText etToken;
    private EditText etInterval;
    private EditText etPackageLink;
    private CheckBox cbPinCert;
    /** Set while the code (not the operator) changes cbPinCert, so the listener ignores it. */
    private boolean syncingPinBox;
    private CheckBox cbAuto;
    private TextView tvStatus;

    public WmdPlotterDropDownReceiver(MapView mapView, Context context) {
        super(mapView);
        this.pluginContext = context;
        // ATAK's own context: this code runs in ATAK's process, which can't write to the
        // plugin package's data folder, so settings saved there are lost on restart.
        this.prefs = mapView.getContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        mainView = LayoutInflater.from(context).inflate(R.layout.main_layout, null);
        bindViews();
        restorePrefs();
        wireActions();
        // The box was restored before its listener was attached, so start the timer here.
        if (cbAuto.isChecked()) startAutoRefresh();
    }

    private void bindViews() {
        etServer     = mainView.findViewById(R.id.et_server);
        etToken      = mainView.findViewById(R.id.et_token);
        etInterval   = mainView.findViewById(R.id.et_interval);
        etPackageLink = mainView.findViewById(R.id.et_package_link);
        cbPinCert    = mainView.findViewById(R.id.cb_pin_cert);
        cbAuto       = mainView.findViewById(R.id.cb_auto);
        tvStatus     = mainView.findViewById(R.id.tv_status);
    }

    private void restorePrefs() {
        etServer.setText(prefs.getString(PREF_SERVER_URL, ""));
        etToken.setText(prefs.getString(PREF_FEED, ""));
        syncPinBox();
        cbAuto.setChecked(prefs.getBoolean(PREF_AUTO_REFRESH, false));
        etInterval.setText(String.valueOf(prefs.getInt(PREF_INTERVAL_SEC, DEFAULT_INTERVAL_SEC)));
    }

    private void savePrefs() {
        prefs.edit()
                .putString(PREF_SERVER_URL, WmdPlotterClient.normalizeBase(etServer.getText().toString()))
                .putString(PREF_FEED, etToken.getText().toString().trim())
                .remove(PREF_LEGACY_SELF_SIGNED)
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
        btnDownload.setOnClickListener(v -> importFromServer());

        cbPinCert.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncingPinBox) return;
            if (isChecked) beginPinning(); else removePin();
        });
        etServer.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { syncPinBox(); }
        });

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
        final String pin = pinFor(base);
        executor.execute(() -> {
            WmdPlotterClient client = new WmdPlotterClient(pin);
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
        final String pin = pinFor(base);

        if (base.isEmpty()) { setStatus("Enter a server URL first."); return; }
        if (token.isEmpty()) { setStatus("Enter a feed token (Export → Google Earth in WMD Plotter)."); return; }

        if (!fetching.compareAndSet(false, true)) return;
        if (!silent) setStatus("Fetching overlays …");
        executor.execute(() -> {
            WmdPlotterClient client = new WmdPlotterClient(pin);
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
            } finally {
                fetching.set(false);
            }
        });
    }

    /** Import the data package behind the pasted link, or the server's own export if no link. */
    private void importFromServer() {
        savePrefs();
        final String link = etPackageLink.getText().toString().trim();
        final String base = currentBase();
        if (!link.isEmpty() && !WmdDataPackage.isPackageLink(link)) {
            setStatus("That is not a WMD Plotter package link (…/kml/pkg/….kmz).");
            return;
        }
        if (link.isEmpty() && base.isEmpty()) { setStatus("Enter a server URL first."); return; }

        final String url = link.isEmpty() ? base + "/export/tak-dp" : link;
        final String pin = pinFor(url);
        setStatus("Requesting TAK Data Package …");
        executor.execute(() -> {
            try {
                File zip = new WmdPlotterClient(pin).downloadDataPackage(url, importDir());
                long bytes = zip.length();
                importDataPackage(zip);
                postStatus("Data package handed to ATAK — " + zip.getName() + " (" + bytes + " bytes)");
            } catch (Exception e) {
                // No stack trace: the message is enough, and the link itself is a credential.
                Log.w(TAG, "data package failed: " + e.getClass().getSimpleName());
                postStatus("Data package failed — " + safeMsg(e));
            }
        });
    }

    // ── Per-server certificate pinning ────────────────────────────────────────

    private String pinFor(String base) {
        String host = CertPinning.hostOf(base);
        return host.isEmpty() ? null : prefs.getString(PREF_CERT_PIN_PREFIX + host, null);
    }

    /** Reflect whether the server currently entered has a pinned certificate. */
    private void syncPinBox() {
        syncingPinBox = true;
        cbPinCert.setChecked(pinFor(currentBase()) != null);
        syncingPinBox = false;
    }

    private void removePin() {
        String host = CertPinning.hostOf(currentBase());
        if (!host.isEmpty()) prefs.edit().remove(PREF_CERT_PIN_PREFIX + host).apply();
        setStatus("Certificate pin removed — normal certificate validation only.");
    }

    /**
     * Read the certificate the server presents and ask the operator to confirm its fingerprint
     * before pinning it for this server only. Nothing is trusted until they confirm.
     */
    private void beginPinning() {
        final String base = currentBase();
        final String host = CertPinning.hostOf(base);
        if (host.isEmpty()) {
            syncPinBox();
            setStatus("Enter a server URL first.");
            return;
        }
        setStatus("Reading certificate from " + host + " …");
        executor.execute(() -> {
            WmdPlotterClient.CertProbe probe = WmdPlotterClient.probeCertificate(base);
            mainHandler.post(() -> {
                if (probe.error != null) {
                    syncPinBox();
                    setStatus("Could not read certificate — " + probe.error);
                } else if (probe.trustedBySystem) {
                    syncPinBox();
                    setStatus("Certificate for " + host + " is already trusted; no pin needed.");
                } else {
                    confirmPin(host, probe);
                }
            });
        });
    }

    private void confirmPin(String host, WmdPlotterClient.CertProbe probe) {
        String msg = "WARNING: " + host + " presented a certificate that this device does not "
                + "trust.\n\nOnly continue if this is your own WMD Plotter server and the "
                + "fingerprint below matches the one from your server administrator. Trusting "
                + "the wrong certificate lets someone intercept your feed token and alter the "
                + "hazard overlays.\n\nSubject: " + probe.subject
                + "\n\nSHA-256:\n" + probe.fingerprint
                + "\n\nThe pin applies to " + host + " only. If the server's certificate "
                + "changes, connections fail until you pin again.";
        new AlertDialog.Builder(getMapView().getContext())
                .setTitle("Trust this server's certificate?")
                .setMessage(msg)
                .setPositiveButton("Trust for " + host, (d, w) -> {
                    prefs.edit().putString(PREF_CERT_PIN_PREFIX + host, probe.fingerprint).apply();
                    syncPinBox();
                    setStatus("Pinned certificate for " + host + ".");
                })
                .setNegativeButton("Cancel", (d, w) -> {
                    syncPinBox();
                    setStatus("Not pinned — normal certificate validation only.");
                })
                .setOnCancelListener(d -> syncPinBox())
                .show();
    }

    // ── Auto refresh ───────────────────────────────────────────────────────

    private void startAutoRefresh() {
        stopAutoRefresh();
        int interval = readInterval();
        setStatus("Auto-refresh on — every " + interval + "s");
        refreshTask = scheduler.scheduleWithFixedDelay(
                // The inputs are read on the UI thread; skip a tick that lands after stop/dispose.
                () -> mainHandler.post(() -> { if (refreshTask != null) fetchAndPlot(true); }), 0, interval, TimeUnit.SECONDS);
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
        Intent i = new Intent(ImportExportMapComponent.ACTION_IMPORT_DATA);
        i.putExtra(ImportReceiver.EXTRA_CONTENT, KmlFileSpatialDb.KML_CONTENT_TYPE);
        i.putExtra(ImportReceiver.EXTRA_MIME_TYPE, KmlFileSpatialDb.KML_FILE_MIME_TYPE);
        // Always the same file, so ATAK updates the existing overlay and zones don't stack up.
        i.putExtra(ImportReceiver.EXTRA_URI, Uri.fromFile(file).toString());
        i.putExtra(ImportReceiver.EXTRA_SHOW_NOTIFICATIONS, false);
        AtakBroadcast.getInstance().sendBroadcast(i);
    }

    /** Same request ATAK's own Import Manager makes; ATAK recognises the package by its manifest. */
    private void importDataPackage(File zip) {
        Intent i = new Intent(ImportExportMapComponent.USER_HANDLE_IMPORT_FILE_ACTION);
        i.putExtra("filepath", zip.getAbsolutePath());
        i.putExtra("importInPlace", false);
        i.putExtra("promptOnMultipleMatch", true);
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
