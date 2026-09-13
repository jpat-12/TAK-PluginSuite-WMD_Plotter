using System.ComponentModel.Composition;
using WinTak.Framework.Docking;
using WinTak.Framework.Tools;
using WinTak.Framework.Tools.Attributes;
using WMDPlotter.ViewModels;

namespace WMDPlotter
{
    /// <summary>
    /// Ribbon toolbar button that opens (or focuses) the WMD Plotter dock pane — the WinTAK
    /// equivalent of the ATAK plugin's WmdPlotterTool / SHOW_PLUGIN intent
    /// (com.atakmap.android.wmdplotter.SHOW_PLUGIN), wired declaratively via MEF instead of
    /// AbstractPluginTool + a broadcast action.
    /// </summary>
    [Button(
        ID,
        "WMD Plotter",
        LargeImage = "pack://application:,,,/WMDPlotter;component/Assets/Large.png",
        SmallImage = "pack://application:,,,/WMDPlotter;component/Assets/Small.png",
        ToolTip    = "Pull live CBRN hazard overlays from a WMD Plotter server onto the map",
        Tab        = "Home",
        TabGroup   = "Tools")]
    [Export(typeof(Button))]
    public class WMDPlotterButton : Button
    {
        internal const string ID = "WMDPlotter_WMDPlotterButton";

        private readonly IDockingManager _dockingManager;

        [ImportingConstructor]
        public WMDPlotterButton(IDockingManager dockingManager)
        {
            _dockingManager = dockingManager;
        }

        protected override void OnClick()
        {
            _dockingManager.GetDockPane(WmdPlotterDockPane.ID)?.Activate();
        }
    }
}
