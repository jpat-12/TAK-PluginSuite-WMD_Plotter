# Manual verification

By-hand checks on a real device before a release. The unit tests cover downloading, checking and
parsing. This list covers what only a device or a browser can show.

**Status: not run yet.** Fill in the results table at the bottom as you go.

Use made-up scenarios only, away from real incidents, and don't push them to a live TAK Server.

## 0. Before you start (10 minutes)

- [ ] A running WMD Plotter server you can sign in to, over `https`. Note its version (it is on the
      login page, or `GET /api/version` when signed in).
- [ ] A test account on it. Not your own: anyone with its feed address can read its overlays.
- [ ] A phone or tablet with the ATAK-CIV version that matches the APK (5.6 or 5.7).
- [ ] The plugin APK from this branch installed and loaded in ATAK.
- [ ] The feed token: sign in to WMD Plotter in a browser, open `/kml/network.kml` on that server, and
      open the downloaded file in a text editor. The token is in `…/kml/live/<token>.kml`.
- [ ] Optional, to watch the import: `adb logcat -s ImportReceiver WmdPlotterDropDown ImportFileTask`

## 1. ATAK: connect

| # | Do | Expect |
|---|---|---|
| 1.1 | Open WMD Plotter, enter the server URL, tap **Test connection** | "Connected — Server reachable" |
| 1.2 | Enter a wrong address, test again | "Not reachable" with a reason. No crash |

## 2. ATAK: fetch and plot

Version 1.0.2 fixed the names the plugin uses to ask ATAK to import. Versions up to 1.0.1 said
"Plotted overlays" but ATAK ignored the request, so **2.2 is the most important check here**.

| # | Do | Expect |
|---|---|---|
| 2.1 | In the browser, run one plume at a made-up place | Zones show in WMD Plotter |
| 2.2 | In ATAK, tap **Fetch & plot overlays** and go to that place | The same zones **are on the ATAK map**. Overlay Manager lists `wmd_overlay` under KML |
| 2.3 | Tap it again twice | Still one overlay, no doubles |

## 3. ATAK: auto-refresh

| # | Do | Expect |
|---|---|---|
| 3.1 | Set 15 seconds, tick **Auto-refresh** | "Auto-refresh on — every 15s" |
| 3.2 | In the browser, change the wind direction and run the plume again | Within about 20 seconds the zones on ATAK turn. The old ones are gone |
| 3.3 | Add a blast model | It appears next to the plume |
| 3.4 | Close the panel, change the wind again | The map still updates |
| 3.5 | Turn the phone screen off for 5 minutes, then on | The next refresh works. No pile-up of requests on the server |
| 3.6 | Turn on airplane mode for a minute, then off | A "refresh failed" message, the zones stay in color, then it recovers by itself |
| 3.7 | Quit ATAK with the box ticked, start it again | The box is ticked **and** the map updates without touching it |
| 3.8 | Untick it, change the wind | Nothing changes on ATAK |
| 3.9 | Leave it on for 30 minutes | ATAK stays responsive. Note battery use |

Zones that are no longer live must never look current (version 1.0.3):

| # | Do | Expect |
|---|---|---|
| 3.10 | With a plume on the map, clear the scenario in WMD Plotter | At the next refresh the zones turn **gray**, their names start with "OLD, last update …", and the status says so |
| 3.11 | Run the scenario again | The zones get their colors and names back |
| 3.12 | Airplane mode for 3 minutes, refresh every 15 s | The zones turn gray after about 90 seconds, then recover |
| 3.13 | Enter a wrong token | "does not recognise this feed token". The zones stay, and turn gray once they are out of date |
| 3.14 | Tap **Remove zones** | They leave the map and Overlay Manager. With auto-refresh on they come back only if the server still has them |

The server gives the same answer after it restarts, so old zones are never taken off by themselves.

## 4. ATAK: data package

| # | Do | Expect |
|---|---|---|
| 4.1 | Leave the link box empty, tap **Import TAK data package** | A stock server: "This server needs a login…" |
| 4.2 | In WMD Plotter use **Push to TAK** with a test TAK Server profile, copy the download URL from the message, paste it in ATAK, import | "Data package handed to ATAK". The package is in ATAK's Data Packages list and its zones are on the map |
| 4.3 | Import the same link again | ATAK updates or asks. No crash |
| 4.4 | Use the link after more than an hour | "This package link has expired" |
| 4.5 | Paste any other web address | "That is not a WMD Plotter package link" |

## 5. ATAK: self-signed certificate (only if you use one)

| # | Do | Expect |
|---|---|---|
| 5.1 | Test connection without pinning | Refused, "TLS certificate not trusted" |
| 5.2 | Tick **Trust this server's certificate**, compare the fingerprint with `openssl x509 -noout -fingerprint -sha256 -in <cert>` on the server | They match. After you confirm, 1.1 and 2.2 work |
| 5.3 | Untick it | Refused again |

## 6. WinTAK

WinTAK is end of life, so check only what you still ship.

| # | Do | Expect |
|---|---|---|
| 6.1 | Fetch with a valid token | Zones are drawn |
| 6.2 | Auto-refresh, change the wind | Zones move, no doubles |

## 7. CloudTAK (14.7 or later)

| # | Do | Expect |
|---|---|---|
| 7.1 | Upload the bundle under **Admin → Plugins**, turn it on under **Settings → Plugins** | **WMD Plotter** is in the menu |
| 7.2 | Before setting `NGINX_CSP_CONNECT_SRC`, use a feed | "The browser could not reach…" and it names that setting |
| 7.3 | Set it, recreate the `api` container, reload | Zones are on the map, under the CoT markers |
| 7.4 | As an administrator, **Share with everyone**. Sign in as a normal user in another browser with the plugin on | The zones appear there within 5 minutes, or at once after a reload. No share button for that user |
| 7.5 | Change the wind in WMD Plotter | The zones move within 30 seconds, also with the panel closed |
| 7.6 | Stop the WMD Plotter server for 2 minutes | Zones fade and get dashed outlines, the menu shows `!` |
| 7.7 | Switch the basemap | The zones are still there, at the latest after 30 seconds |
| 7.8 | Turn the plugin off | Zones and menu item are gone |

## Results

| Date | Tester | Device / ATAK | Plugin | WMD Plotter | Sections passed | Problems |
|---|---|---|---|---|---|---|
| | | | | | | |
