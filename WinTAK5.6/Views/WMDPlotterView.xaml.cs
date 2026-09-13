using System.ComponentModel.Composition;
using System.Windows.Controls;

namespace WMDPlotter.Views
{
    /// <summary>
    /// Code-behind for the WMD Plotter dock-pane view. All logic lives in
    /// <see cref="ViewModels.WmdPlotterDockPane"/>; this class exists only so MEF can
    /// construct/export the XAML UserControl. WinTAK's docking framework sets the view's
    /// DataContext to the dock pane instance.
    /// </summary>
    [Export]
    public partial class WmdPlotterView : UserControl
    {
        public WmdPlotterView()
        {
            InitializeComponent();
        }
    }
}
