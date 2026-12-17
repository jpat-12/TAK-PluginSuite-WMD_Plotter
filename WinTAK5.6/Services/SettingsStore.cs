using System;
using System.Collections.Generic;
using System.IO;
using Newtonsoft.Json;

namespace WMDPlotter.Services
{
    /// <summary>
    /// Persisted plugin settings — the WinTAK counterpart of the ATAK plugin's
    /// SharedPreferences ("wmdplotter_prefs"). Stored as JSON under
    /// %LOCALAPPDATA%\WMDPlotter\settings.json.
    /// </summary>
    public sealed class WmdPlotterSettings
    {
        public string ServerUrl { get; set; } = "";
        public string FeedToken { get; set; } = "";
        /// <summary>
        /// Per-server pinned certificates: lower-case host → SHA-256 fingerprint the operator
        /// confirmed. Empty by default. (The old global "AllowSelfSigned" key is ignored.)
        /// </summary>
        public Dictionary<string, string> PinnedCertificates { get; set; } =
            new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        public bool AutoRefresh { get; set; } = false;
        public int IntervalSeconds { get; set; } = 60;
    }

    public static class SettingsStore
    {
        private static string SettingsPath
        {
            get
            {
                var dir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "WMDPlotter");
                Directory.CreateDirectory(dir);
                return Path.Combine(dir, "settings.json");
            }
        }

        public static WmdPlotterSettings Load()
        {
            try
            {
                var path = SettingsPath;
                if (File.Exists(path))
                    return JsonConvert.DeserializeObject<WmdPlotterSettings>(File.ReadAllText(path))
                           ?? new WmdPlotterSettings();
            }
            catch { /* fall through to defaults */ }
            return new WmdPlotterSettings();
        }

        public static void Save(WmdPlotterSettings settings)
        {
            try
            {
                File.WriteAllText(SettingsPath, JsonConvert.SerializeObject(settings, Formatting.Indented));
            }
            catch { /* best-effort persistence */ }
        }
    }
}
