using System.ComponentModel.Composition;
using Prism.Mef.Modularity;
using Prism.Modularity;

namespace WMDPlotter
{
    /// <summary>
    /// MEF module entry point for the WMD Plotter plugin. WinTAK calls <see cref="Initialize"/>
    /// once at startup. This mirrors the ATAK side's WmdPlotterLifecycle/WmdPlotterMapComponent
    /// role (plugin registration, no per-tick behavior of its own) — all real work happens in
    /// <see cref="ViewModels.WmdPlotterDockPane"/>, wired via MEF/[Export] instead of ATAK's
    /// DropDownMapComponent.onCreate().
    /// </summary>
    [ModuleExport(typeof(WMDPlotterModule), InitializationMode = InitializationMode.WhenAvailable)]
    public class WMDPlotterModule : IModule
    {
        public void Initialize()
        {
            // Nothing to do at module init time — the dock pane loads persisted settings lazily
            // on first construction (see WmdPlotterDockPane's constructor), matching MEF's
            // on-demand pane instantiation.
        }
    }
}
