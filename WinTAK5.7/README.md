# WMD Plotter — WinTAK Plugin (WinTAK 5.7)

A WinTAK plugin that pulls live CBRN hazard overlays from a
[WMD Plotter](https://github.com/dwhit6605-bit/WMD-PLOTTER) server and plots them on the WinTAK
map. It is the WinTAK counterpart of the ATAK WMD Plotter plugin: point it at your WMD Plotter
deployment, paste a feed token, and the current plume / blast / radiation / dense-gas / ERG
zones are fetched as KML, converted to Cursor-on-Target drawing shapes, and drawn on the map —
kept current on an optional refresh interval.

> This folder builds the **WinTAK 5.7** variant. The identical plugin for WinTAK 5.6 lives in
> [`../WinTAK5.6`](../WinTAK5.6). The two folders are self-contained and share no files.

---

## How it works

WMD Plotter serves a per-user live overlay feed at `GET /kml/live/{token}.kml`; the token
(from the web app's **Export → Google Earth** link) is the credential, so no login is needed —
the same mechanism Google Earth uses. The plugin:

1. Fetches that KML.
2. Parses each hazard placemark (polygons, contours, points) with `KmlParser`.
3. Builds a CoT `u-d-f` closed-polyline drawing event per zone — the same CoT shape WMD
   Plotter's own backend emits (`tak_push.py` / `tak_dp.py`) — and dispatches it through
   WinTAK's `ICotMessageSender`.

**Fetch & plot** clears the previous WMD overlay and redraws, so zones don't stack.
**Auto-refresh** repeats on a configurable interval (≥ 15 s). **Clear plotted overlays**
disposes the map items this plugin created.

---

## Project layout

| File | Role |
|---|---|
| `WMDPlotterModule.cs` | MEF module entry point (plugin registration) |
| `WMDPlotterButton.cs` | Ribbon button that opens the dock pane |
| `ViewModels/WMDPlotterDockPane.cs` | Dock-pane view model — fetch, parse, CoT plotting, auto-refresh |
| `Views/WMDPlotterView.xaml(.cs)` | WPF dock-pane UI |
| `Services/WmdPlotterClient.cs` | HTTP client (`/api/health`, `/kml/live/{token}.kml`) |
| `Services/KmlParser.cs` | KML → hazard-shape parser (namespace-agnostic) |
| `Services/SettingsStore.cs` | Persisted settings (server URL, token, options) |
| `MANIFEST.xml`, `build-wpk.py` | `.wpk` package metadata + builder |

---

## Requirements

| Item | Version |
|---|---|
| WinTAK-CIV | 5.7.0.144 |
| Target framework | .NET Framework 4.8 |
| Platform | x64 |
| Build tool | Visual Studio 2022 / MSBuild (`v4.8` targeting pack), Python 3 (for `.wpk`) |

---

## Build

The WinTAK SDK DLLs are **not** committed (see `.gitignore`). Populate `libs\` from your WinTAK
5.6 install before building:

```
libs\TAK.Engine.dll
libs\WinTak.Framework.dll
libs\WinTak.Common.dll
libs\WinTak.CursorOnTarget.dll
libs\WinTak.Graphics.dll
libs\Prism.dll
libs\Prism.Mef.Wpf.dll
libs\Prism.Wpf.dll
```

Then restore NuGet (Newtonsoft.Json 13.0.3) and build:

```powershell
msbuild WMDPlotter.sln /p:Configuration=Debug   /p:Platform=x64   # local dev DLL
msbuild WMDPlotter.sln /p:Configuration=Release /p:Platform=x64   # produces the .wpk
```

- **Debug** copies the DLL into `D:\Apps57\Plugins\` (edit `PluginDir` in the `.csproj` to match
  your install) for live testing.
- **Release** runs `build-wpk.py` to emit `bin\Release\WinTAK-Plugin-WMDPlotter-1.0.3-5.7-civ-release.wpk`, which
  installs on any WinTAK 5.7 system via **Plugins → Plugin Manager → Import**.

`TakSdkVersion` in `Properties/AssemblyInfo.cs` and `sdkVersion` in `MANIFEST.xml` must match
the installed WinTAK build (5.7.0.144) or WinTAK rejects the plugin as "Not a valid Plugin".

---

## Usage

1. WinTAK ribbon → **Home → Tools → WMD Plotter** to open the dock pane.
2. Enter the **server URL** and **feed token** (web app: Export → Google Earth → copy link; the
   token is the `…/kml/live/<token>.kml` segment).
3. **Test connection**, then **Fetch & plot overlays**. Toggle **Auto-refresh** to keep them
   current.
4. Certificate validation is always on. Only if this is your own server with a self-signed
   certificate, tick **Trust this server's certificate**: WinTAK shows the SHA-256 fingerprint
   the server presents and pins it for that host only after you confirm it. Check the
   fingerprint with your server admin first. Untick to remove the pin.

Tests for the pure-logic services (KML parsing against a synthetic live-feed fixture,
certificate pinning) run on plain .NET without WinTAK: `dotnet test WMDPlotter.Tests`.

The `Assets/Large.png` / `Small.png` button icons are carried over from the plugin-suite
template — swap them for WMD Plotter branding before any real distribution.
