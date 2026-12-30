# CLAUDE.md: TAK-PluginSuite-WMD_Plotter

Facts the code can't show. Layout and usage: README.md and each folder's README.

## Framework
Plugin work follows the TAK-Template-AgentWorkspace framework: its root CLAUDE.md, plus
`templates/claude/CLAUDE.atak.md` (ATAK5.x/), `CLAUDE.wintak.md` (WinTAK5.x/) and
`CLAUDE.infra.md` (CloudTAK/).
Run the template's secret-scan preflight and stage files by name before every commit.

## Shape
- Five self-contained folders, no shared files: `ATAK5.6/`, `ATAK5.7/` (Gradle + takdev),
  `WinTAK5.6/` (WinTAK-CIV 5.6.0.151), `WinTAK5.7/` (5.7.0.144), both .NET Framework 4.8 x64;
  `CloudTAK/` (Vue + TS, built as a runtime bundle, so CloudTAK is not rebuilt).
- Each pair is near-identical: ATAK differs only in `ATAK_VERSION` and
  `.takdev/plugin.properties`; WinTAK only in the SDK version in `MANIFEST.xml`,
  `AssemblyInfo.cs` and the `.csproj`. A fix to one goes in its pair too.

## Build environment
- ATAK: `local.properties` (gitignored) sets `atak.sdk.path` (folder holding the SDK's
  `main.jar` and `atak-gradle-takdev.jar`) or the `takrepo.*` Maven settings. The SDK's files are
  never committed; set `takdev.plugin` if the jar is somewhere else.
  `cd ATAK5.x && ./gradlew assembleCivDebug testCivDebugUnitTest`
- WinTAK: put WinTAK SDK DLLs in `libs\` (gitignored), then
  `msbuild WMDPlotter.sln /p:Configuration=Release /p:Platform=x64` (emits the `.wpk`).
  Logic tests run without WinTAK: `dotnet test WMDPlotter.Tests` (net8.0).
- CloudTAK (Node 24): `cd CloudTAK && npm install && npm run check && npm test && npm run build`.
- ATAK imports: use the SDK's own constants (`ImportReceiver.EXTRA_*`) for import intents. Wrong
  extra names fail silently: ATAK just ignores the broadcast.
- `app/wmdplotter.keystore` is a committed throwaway debug key; a release key never is.

## Versioning
- ATAK `PLUGIN_VERSION` (`app/build.gradle`); WinTAK `WpkVersion` (`.csproj`). Keep each
  pair in step. CloudTAK: `version` in `CloudTAK/package.json` (CloudTAK refuses a repeated one). Bump PATCH only (1.0.1 -> 1.0.2) unless Jon asks otherwise.

## Never run without Jon asking
- Anything that pushes, tags, or creates a release (the `workflows/release.yml` path).
- Never commit `local.properties`, `main.jar`, `libs\`, a release keystore, real feed
  tokens or server URLs, or built `.apk`/`.wpk` files.

## Done means
- `assembleCivDebug` + `testCivDebugUnitTest` pass in every touched ATAK folder.
- Release x64 build emits the `.wpk` and `dotnet test WMDPlotter.Tests` passes in every
  touched WinTAK folder.
- `npm run check`, `npm test` and `npm run build` pass if `CloudTAK/` is touched.
- Device behaviour is checked with docs/VERIFY.md before a release, or listed as unverified.
- Secret-scan preflight clean.
