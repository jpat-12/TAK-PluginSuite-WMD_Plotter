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
- **Old zones look old** — When WMD Plotter has no zones any more, or can't be reached for two
  refreshes (at least 90 s), the zones turn gray and their names start with "OLD, last update …".
  They stay on the map, because the server can't tell a cleared scenario from its own restart.
  **Remove zones** takes them off.
- **TAK Data Package import** — Imports a package from the link WMD Plotter shows after **Push to
  TAK** (`/kml/pkg/{token}.kmz`, good for about an hour, no login). With no link, it asks the server
  for `GET /export/tak-dp`, which only works where the administrator allows it without a login. The
  package is checked first: only overlay files (KML, KMZ, CoT, images, text) are accepted, so a
  package can't bring in connection settings, certificates or plugins.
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
   - download the ATAK-CIV **5.7.0** SDK from [tak.gov](https://tak.gov), unzip it, and set
     `atak.sdk.path` in `local.properties` to that folder.
3. The TAK build tools (`atak-gradle-takdev.jar`) come from that same SDK folder. If yours are somewhere
   else, set `takdev.plugin` in `local.properties` to the jar.

```bash
# debug APK
./gradlew assembleCivDebug

# signed civ release APK
./gradlew assembleCivRelease

# unit tests (certificate pinning, data packages; plain JVM, no device needed)
./gradlew testCivDebugUnitTest
```

Output APKs are named `ATAK-Plugin-WMDPlotter-<version>-ATAK-5.7-civ-<buildType>.apk` under
`app/build/outputs/apk/`.

A GitHub Actions workflow that builds the CIV debug APK is provided in
[`workflows/build.yml`](workflows/build.yml); it reads the SDK files from a private repository
of yours (see the workflow comments).

---

## Usage

1. Open ATAK → toolbar → **WMD Plotter**.
2. Enter your WMD Plotter **server URL** and **feed token**. The web app doesn't show the token: sign
   in, open `https://<your server>/kml/network.kml` in the same browser, and open the downloaded
   file in a text editor. The token is the `<token>` part of `…/kml/live/<token>.kml`.
3. **Test connection** to confirm reachability.
4. **Fetch & plot overlays** to import the current hazard zones. Toggle **Auto-refresh** to
   keep them updating.
5. For a data package, paste the download link WMD Plotter shows after **Push to TAK** and tap
   **Import TAK data package**.

By-hand release checks: [`docs/VERIFY.md`](../docs/VERIFY.md).

The signing keystore committed here (`app/wmdplotter.keystore`) is a throwaway debug key,
matching the plugin-suite convention — replace it for any real distribution.
