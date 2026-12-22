# WMD Plotter — CloudTAK plugin

Shows the live hazard overlays of a [WMD Plotter](https://github.com/dwhit6605-bit/WMD-PLOTTER)
server on the CloudTAK map, so a command post sees the same zones as the ATAK and WinTAK users.

- An administrator can **share one feed with everyone** on the CloudTAK server. Anyone can use their
  own feed instead.
- The map refreshes every 30 seconds, with the panel open or closed.
- **Old zones look old.** After 90 seconds without an update, or when WMD Plotter says it has no
  overlays, the zones fade, get a dashed outline and the menu shows a `!`. They stay on the map until
  the operator takes them off, because WMD Plotter also forgets its results when it restarts.
- Each model can be hidden, and each zone lists its details and zooms the map.
- The zones are map layers in this browser only. Nothing is sent to the TAK Server as CoT.

Needs **CloudTAK 14.7 or later**. It is a runtime bundle: CloudTAK is not rebuilt.

## Install

1. Build the bundle (Node 24):

   ```sh
   cd CloudTAK
   npm install
   npm run build        # → dist/cloudtak-plugin-wmd-plotter-<version>.tar.gz
   ```

2. Allow CloudTAK pages to call your WMD Plotter server. CloudTAK blocks other hosts by default. Set
   this on the `api` service in a compose file next to CloudTAK's `docker-compose.yml`
   (`docker-compose.override.yml`, or `docker-compose.custom.yml` on infra-TAK), then run
   `docker compose up -d api`:

   ```yaml
   services:
     api:
       environment:
         NGINX_CSP_CONNECT_SRC: "https://wmd.example.com"
   ```

   Separate several hosts with commas, not spaces, and add to the value if you already set one.
   Setting it in `.env` alone does nothing.

3. In CloudTAK, go to **Admin → Plugins**, upload the `.tar.gz` and enable it. Each user then turns
   it on once under **Settings → Plugins**.

The WMD Plotter server needs `https` with a certificate the browsers trust. A browser has no
equivalent of the ATAK plugin's certificate pinning.

## Use

1. Sign in to WMD Plotter in the browser and open `https://<your server>/kml/network.kml`. It
   downloads a small file that holds your feed address. (The **Network Link** button copies that same
   page's address, not the feed itself.)
2. In CloudTAK, open **WMD Plotter → Feed settings** and choose the file.
3. Pick **Use this feed** (only you), or as an administrator **Share with everyone**.

The feed address works like a password for that WMD Plotter user's overlays, and it does not expire.
A shared one is readable by every signed-in CloudTAK user, so use a WMD Plotter account made for this.
Your own is kept for the browser tab only, unless you tick **Remember on this device**. To revoke an
address, the WMD Plotter server's `JWT_SECRET` has to change, which signs everyone out.

## Develop

```sh
npm run check   # vue-tsc
npm test        # vitest; all feed data in test/ is synthetic
npm run build
```

`npm run upload` sends the bundle to a server (`CLOUDTAK_URL`, `CLOUDTAK_TOKEN`). CloudTAK refuses a
version it already has, so raise `version` in `package.json` first.

| File | What it does |
|---|---|
| `index.ts` | CloudTAK plugin class: route, menu item, start and stop |
| `lib/overlays.ts` | Which feed is in use, refresh timer, out-of-date rules |
| `lib/feed.ts` | Reads a feed address from pasted text or a file, fetches it, explains failures |
| `lib/kml.ts` | WMD Plotter KML → GeoJSON |
| `lib/map-layers.ts` | The map layers |
| `lib/WmdPlotterPanel.vue` | The panel |
