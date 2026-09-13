using System.Reflection;
using System.Runtime.InteropServices;

[assembly: AssemblyTitle("WMDPlotter")]
[assembly: AssemblyDescription("Pull live CBRN hazard overlays from a WMD Plotter server onto the WinTAK map")]
[assembly: AssemblyCompany("")]
[assembly: AssemblyProduct("WMDPlotter")]
[assembly: AssemblyCopyright("Copyright © 2026")]
[assembly: ComVisible(false)]
[assembly: AssemblyVersion("1.0.0.0")]
[assembly: AssemblyFileVersion("1.0.0.0")]

// ── WinTAK plugin identity attributes ────────────────────────────────────────
// These are what WinTAK reads to validate and display the plugin.
// TakSdkVersion MUST match the installed WinTAK version or the plugin
// will be rejected as "Not a valid Plugin".
[assembly: WinTak.Framework.TakSdkVersion("5.6.0.151")]
[assembly: WinTak.Framework.PluginName("WMD Plotter")]
[assembly: WinTak.Framework.PluginDescription("Pull live CBRN hazard overlays (plume, blast, radiation, dense gas, ERG zones) from a WMD Plotter server and plot them on the map as CoT drawing shapes. Companion to the ATAK WMD Plotter plugin (com.atakmap.android.wmdplotter.plugin).")]
