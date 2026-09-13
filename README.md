# TAK Plugin Suite — WMD Plotter

ATAK plugins for [WMD Plotter](https://github.com/dwhit6605-bit/WMD-PLOTTER), a browser-based
CBRN hazard-modeling tool (chemical plume, blast, radiation/RDD, BLEVE, dense gas, fire/smoke,
and ERG 2024 zones).

The plugin lets an ATAK operator pull the **live hazard overlays** computed on a WMD Plotter
server and render them directly on the ATAK map — no manual file shuffling. It fetches the
per-user live KML feed (`/kml/live/{token}.kml`), imports it through ATAK's native KML
importer, and can auto-refresh so a running scenario stays current on the map. Servers that
expose it can also hand over a full TAK Data Package.

## Layout

Self-contained plugin projects, one folder per platform + version. **No folder shares files
with any other** — each builds directly on its own:

| Folder | Platform | Target | Toolchain |
|---|---|---|---|
| [`ATAK5.6/`](ATAK5.6) | ATAK (Android) | ATAK-CIV 5.6.0 | Gradle + `atak-gradle-takdev` |
| [`ATAK5.7/`](ATAK5.7) | ATAK (Android) | ATAK-CIV 5.7.0 | Gradle + `atak-gradle-takdev` |
| [`WinTAK5.6/`](WinTAK5.6) | WinTAK (Windows) | WinTAK-CIV 5.6.0.151 | MSBuild / .NET Framework 4.8 → `.wpk` |
| [`WinTAK5.7/`](WinTAK5.7) | WinTAK (Windows) | WinTAK-CIV 5.7.0.144 | MSBuild / .NET Framework 4.8 → `.wpk` |

Within a platform the two version folders are near-identical: the ATAK pair differs only in
`ATAK_VERSION` (`app/build.gradle`) and the per-SDK API hash (`.takdev/plugin.properties`); the
WinTAK pair differs only in the SDK version stamped into `MANIFEST.xml` / `AssemblyInfo.cs` /
`.csproj` (and the project GUID + local deploy path).

## Build

```bash
# ATAK (Android)
cd ATAK5.6      # or ATAK5.7
./gradlew assembleCivDebug
```

```powershell
# WinTAK (Windows) — populate libs\ with the WinTAK SDK DLLs first (see the folder README)
cd WinTAK5.6    # or WinTAK5.7
msbuild WMDPlotter.sln /p:Configuration=Release /p:Platform=x64   # emits the .wpk
```

See each folder's own `README.md` for SDK setup, signing/packaging, usage, and (ATAK) the
bundled GitHub Actions workflow. The folder architecture and build tooling follow the
[FeatureLink](https://github.com/jpat-12/TAK-PluginSuite-FeatureLink) plugin-suite convention.

Both platforms consume the same WMD Plotter live feed (`/kml/live/{token}.kml`): the ATAK
plugin imports it through ATAK's native KML importer; the WinTAK plugin parses the KML and
redraws each hazard zone as a Cursor-on-Target drawing shape.
