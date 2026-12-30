# WMD Plotter for TAK

See chemical, blast and radiation hazard areas on your team's TAK map, kept up to date.

[WMD Plotter](https://github.com/dwhit6605-bit/WMD-PLOTTER) is a separate web app that works out where a hazard
will spread: chemical plumes, explosions, radiation, tank fires, dense gas, smoke and ERG 2024 zones. The plugins
here connect to **your WMD Plotter server** and draw its current zones on the map in ATAK, WinTAK or CloudTAK, so
nobody has to pass files around.

## What it looks like

![An ATAK map with a chemical plume in yellow, orange and red and a round blast zone, next to the WMD Plotter panel with the server address, feed token, Fetch and plot overlays, Remove zones and Auto-refresh](docs/images/atak-zones.png)

*ATAK, simulated: the plugin's real panel with a made-up map, server and hazard zones.*

![A CloudTAK map with the same zones, next to the WMD Plotter panel, which lists each zone with a color and a checkbox for each group](docs/images/cloudtak-zones.png)

*CloudTAK, made-up data: the panel lists every zone and lets you hide a group.*

**New to TAK?** TAK (Team Awareness Kit) is a family of map apps that show a team where everyone is. **ATAK** is the
Android app, **WinTAK** the Windows one and **CloudTAK** the one that runs in a web browser. A **plugin** is an add-on that runs inside them.

> **Status:** there are no ready-made downloads yet, so you or a developer must build the plugin first. The zones
> are computed by WMD Plotter. These plugins only display them.

## What you need

- A running **WMD Plotter server** and an account on it
- Your **feed token**, which works like a password for your zones. While signed in to WMD Plotter, open
  `https://<your server>/kml/network.kml`. That downloads a small file. Open it in a text editor: the token is the
  part after `/kml/live/` and before `.kml`
- **ATAK-CIV** or **WinTAK-CIV**, version 5.6 or 5.7, or a **CloudTAK** server you administer

## Get the plugin

Pick the folder that matches your app and version exactly. A plugin built for one version won't load in another.

| Your app | Folder | You need to build it |
|---|---|---|
| ATAK 5.6 | [`ATAK5.6/`](ATAK5.6/README.md) | JDK 17, Android SDK, ATAK-CIV 5.6.0 SDK |
| ATAK 5.7 | [`ATAK5.7/`](ATAK5.7/README.md) | JDK 17, Android SDK, ATAK-CIV 5.7.0 SDK |
| WinTAK 5.6 | [`WinTAK5.6/`](WinTAK5.6/README.md) | Visual Studio 2022, Python 3, WinTAK 5.6.0.151 installed |
| WinTAK 5.7 | [`WinTAK5.7/`](WinTAK5.7/README.md) | Visual Studio 2022, Python 3, WinTAK 5.7.0.144 installed |
| CloudTAK 14 | [`CloudTAK/`](CloudTAK/README.md) | Node.js 24 |

The ATAK SDK is a free download from [tak.gov](https://tak.gov) with an account. Each folder's README has the full
set-up. In short:

```bash
# ATAK (Android)
cd ATAK5.6      # or ATAK5.7
./gradlew assembleCivDebug
```

```powershell
# WinTAK (Windows): first copy the WinTAK DLLs into libs\, as the folder's README lists
cd WinTAK5.6    # or WinTAK5.7
msbuild WMDPlotter.sln /p:Configuration=Release /p:Platform=x64
```

Then install the result:

- **ATAK:** copy the APK from `app/build/outputs/apk/` to the device, open it to install, then turn on
  **WMD Plotter** in ATAK's menu (☰) under **Plugins**. An APK you build is signed with a developer key, so it loads
  in the developer ATAK that comes with the SDK, not in ATAK from Google Play.
- **CloudTAK:** a CloudTAK admin uploads the built file under **Admin → Plugins**. [`CloudTAK/`](CloudTAK/README.md)
  has the steps.
- **WinTAK:** import the `.wpk` from `bin\Release\` in WinTAK's **Plugin Manager** and restart WinTAK.

WinTAK is end of life. For a new desktop set-up, consider TAKX instead. There is no TAKX version of this plugin yet.

None of these builds has been checked on a real device or server yet. [`docs/VERIFY.md`](docs/VERIFY.md) lists the
checks to run.

## Use it

1. Open **WMD Plotter** from ATAK's toolbar, or in WinTAK from **Home → Tools**.
2. Enter your **server URL** and **feed token**.
3. Tap **Test connection**.
4. Tap **Fetch & plot overlays**. The hazard zones appear on the map.
5. Turn on **Auto-refresh** to keep them current while the scenario changes (every 15 seconds at the fastest).

## If something goes wrong

| Problem | What to do |
|---|---|
| **Test connection** fails | Check the address, including `https://`, and that this device can reach the server |
| Certificate error | For your own server with a self-signed certificate, tick **Trust this server's certificate**, and compare the fingerprint it shows with your server admin before accepting |
| Connected, but no zones | Make sure WMD Plotter has an active scenario for the account the token belongs to |
| "Not a valid Plugin" in WinTAK | The plugin was built for another WinTAK version |

## How it works (developers)

All the plugins read the live feed at `/kml/live/{token}.kml`. The ATAK plugin hands it to ATAK's own KML importer.
The WinTAK plugin reads the KML and redraws each zone as a drawing shape. The CloudTAK plugin reads it in the browser
and draws the zones as map layers. Each folder is complete by itself and
shares no files with the others. The two versions for each app differ only in their SDK version settings. The layout
follows the [FeatureLink](https://github.com/jpat-12/TAK-PluginSuite-FeatureLink) plugin suite.
