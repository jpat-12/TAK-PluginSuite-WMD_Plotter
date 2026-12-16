# WMD Plotter — ATAK Plugin (ATAK 5.7)

An ATAK plugin that pulls live CBRN hazard overlays from a
[WMD Plotter](https://github.com/dwhit6605-bit/WMD-PLOTTER) server and renders them on the
ATAK map. Point the plugin at your WMD Plotter deployment, paste a feed token, and the current
plume / blast / radiation / dense-gas / ERG zones are fetched as KML and imported as a map
overlay — kept current on an optional refresh interval.

> This folder builds the **ATAK 5.7** variant. The identical plugin for ATAK 5.6 lives in
> [`../ATAK5.6`](../ATAK5.6). The two folders are self-contained and share no files.

---

## Features

- **Live overlay fetch** — Downloads the caller's live overlay feed from
  `GET /kml/live/{token}.kml` and imports it through ATAK's native KML importer, so hazard
  zones appear on the map and in Overlay Manager like any other KML.
- **Feed-token auth** — Uses the per-user feed token issued by the web app
  (Export → Google Earth). The token is the credential, so no session cookie is required —
  the same mechanism Google Earth uses.
- **Auto-refresh** — Optional background refresh on a configurable interval (≥ 15 s) to keep
  a running scenario current on the map. Each refresh replaces the previous WMD overlay so
  zones don't stack.
- **TAK Data Package import** — One-shot import of the server's `GET /export/tak-dp` package
  for deployments that expose it.
- **Per-server certificate pinning** — Normal certificate validation is always on. For your
  own server with a self-signed certificate (common on field VPS / TAK-server deployments),
  tick **Trust this server's certificate**: the plugin shows the SHA-256 fingerprint the server
  presents and pins it for that host only after you confirm it. Off by default; untick to remove
  the pin. Check the fingerprint with your server admin before trusting it.
- **Connection test** — Probes `GET /api/health` and reports reachability and active-overlay
  count.

---

## Requirements

| Item | Version |
|---|---|
| ATAK-CIV | 5.7.0 |
| Android Min SDK | 21 (Android 5.0) |
| Android Target SDK | 34 |
| Compile SDK | 36 |
| Java | 17 |

---

## Build

The build mirrors the TAK plugin-suite convention (`atak-gradle-takdev`):

1. Install Android Studio + the `android-36` platform and `build-tools;34.0.0`.
2. Provide the ATAK SDK. Either:
   - set `takrepo.url` / `takrepo.user` / `takrepo.password` in `local.properties` (TAK Maven
     repo), **or**
   - drop the ATAK-CIV **5.7.0** SDK `main.jar` somewhere and point `atak.sdk.path` at its
     directory in `local.properties`.
3. `atak-gradle-takdev.jar` is bundled at `buildtools/atak-gradle-takdev.jar`; override with
   `takdev.plugin` in `local.properties` if needed.

```bash
# debug APK
./gradlew assembleCivDebug

# signed civ release APK
./gradlew assembleCivRelease

# unit tests (certificate pinning; plain JVM, no device needed)
./gradlew testCivDebugUnitTest
```

Output APKs are named `ATAK-Plugin-WMDPlotter-<version>-ATAK-5.7-<buildType>.apk` under
`app/build/outputs/apk/`.

A GitHub Actions workflow that builds the CIV debug APK is provided in
[`workflows/build.yml`](workflows/build.yml); it expects the SDK `main.jar` attached to a
`sdk-artifacts` release (see the workflow comments).

---

## Usage

1. Open ATAK → toolbar → **WMD Plotter**.
2. Enter your WMD Plotter **server URL** and **feed token** (in the web app: Export → Google
   Earth → copy the link; the token is the `…/kml/live/<token>.kml` segment).
3. **Test connection** to confirm reachability.
4. **Fetch & plot overlays** to import the current hazard zones. Toggle **Auto-refresh** to
   keep them updating.

The signing keystore committed here (`app/wmdplotter.keystore`) is a throwaway debug key,
matching the plugin-suite convention — replace it for any real distribution.
