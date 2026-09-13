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

Two self-contained plugin projects, one per supported ATAK version. **They share no files** —
each folder builds directly on its own:

| Folder | Target |
|---|---|
| [`ATAK5.6/`](ATAK5.6) | ATAK-CIV 5.6.0 |
| [`ATAK5.7/`](ATAK5.7) | ATAK-CIV 5.7.0 |

The only differences between the two are the `ATAK_VERSION` in `app/build.gradle` and the
per-SDK API hash in `.takdev/plugin.properties`. Everything else — Java sources, resources,
manifest — is identical.

## Build

```bash
cd ATAK5.6      # or ATAK5.7
./gradlew assembleCivDebug
```

See each folder's own `README.md` for SDK setup, signing, usage, and the bundled GitHub
Actions build workflow. The folder architecture and build tooling follow the
[FeatureLink](https://github.com/jpat-12/TAK-PluginSuite-FeatureLink) plugin-suite convention.
