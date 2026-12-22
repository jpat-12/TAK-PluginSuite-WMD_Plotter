// The overlays on the CloudTAK map. They are plain MapLibre layers, not CoT features: putting
// them in CloudTAK's feature database would send them out to everyone on the TAK Server.
import type { GeoJSONSource, LayerSpecification, Map as MapLibreMap } from 'maplibre-gl';
import type { PluginAPI } from '@tak-ps/cloudtak';
import type { Bounds, Overlay } from './kml.ts';

const SOURCE = 'plugin-wmd-plotter';
const LAYERS = { fill: `${SOURCE}-fill`, line: `${SOURCE}-line`, point: `${SOURCE}-point` };

function definitions(): LayerSpecification[] {
    return [
        { id: LAYERS.fill, type: 'fill', source: SOURCE, filter: ['==', ['geometry-type'], 'Polygon'],
            layout: { 'fill-sort-key': ['get', 'index'] },
            paint: { 'fill-color': ['get', 'fill'] } },
        { id: LAYERS.line, type: 'line', source: SOURCE, filter: ['!=', ['geometry-type'], 'Point'],
            paint: { 'line-color': ['get', 'color'], 'line-width': 2 } },
        { id: LAYERS.point, type: 'circle', source: SOURCE, filter: ['==', ['geometry-type'], 'Point'],
            paint: { 'circle-radius': 6, 'circle-color': ['get', 'color'],
                'circle-stroke-color': '#ffffff', 'circle-stroke-width': 2 } },
    ];
}

/** CloudTAK's markers and labels stay readable on top of the zones. */
function firstMarkerLayer(map: MapLibreMap): string | undefined {
    return map.getStyle().layers.find((l) => l.type === 'symbol' || l.type === 'circle')?.id;
}

/**
 * Draws exactly these overlays. Out-of-date ones are faded with a dashed outline, so an old
 * plume can't pass for the current one. Throws while the map isn't ready.
 */
export function draw(api: PluginAPI, overlays: Overlay[], outOfDate: boolean): void {
    const map = api.map;
    const data = { type: 'FeatureCollection' as const, features: overlays };
    const source = map.getSource(SOURCE) as GeoJSONSource | undefined;
    if (source) source.setData(data);
    else map.addSource(SOURCE, { type: 'geojson', data });

    const before = firstMarkerLayer(map);
    for (const layer of definitions()) {
        if (!map.getLayer(layer.id)) map.addLayer(layer, before);
    }
    map.setPaintProperty(LAYERS.fill, 'fill-opacity', ['*', ['get', 'fillOpacity'], outOfDate ? 0.35 : 1]);
    map.setPaintProperty(LAYERS.line, 'line-opacity', outOfDate ? 0.6 : 1);
    map.setPaintProperty(LAYERS.line, 'line-dasharray', outOfDate ? [2, 2] : undefined);
    map.setPaintProperty(LAYERS.point, 'circle-opacity', outOfDate ? 0.5 : 1);
}

/** Safe to call when the map isn't loaded or nothing was drawn. */
export function erase(api: PluginAPI): void {
    try {
        const map = api.map;
        for (const id of Object.values(LAYERS)) if (map.getLayer(id)) map.removeLayer(id);
        if (map.getSource(SOURCE)) map.removeSource(SOURCE);
    } catch {
        /* map not loaded: nothing of ours is on it */
    }
}

export function zoomTo(api: PluginAPI, [west, south, east, north]: Bounds): void {
    api.map.fitBounds([[west, south], [east, north]], { padding: 80, maxZoom: 16 });
}
