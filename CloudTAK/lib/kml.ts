// Turns WMD Plotter's KML (Document → Styles + one Folder per model → Placemarks) into plain
// GeoJSON for the map. Feed text comes from another server: descriptions are reduced to plain
// text and nothing from it is ever used as HTML.
import type { Feature, Geometry, Position } from 'geojson';

export interface OverlayProps {
    index: number;
    group: string;
    name: string;
    detail: string;
    color: string;
    fill: string;
    fillOpacity: number;
}

export type Overlay = Feature<Geometry, OverlayProps>;
export type Bounds = [number, number, number, number];

const DEFAULT_COLOR = 'ff0088ff'; // KML order, aabbggrr: opaque orange
const MAX_OVERLAYS = 2000;

function all(parent: Element | Document, name: string): Element[] {
    return Array.from(parent.getElementsByTagNameNS('*', name));
}

function child(parent: Element, name: string): Element | undefined {
    return Array.from(parent.children).find((el) => el.localName === name);
}

function text(parent: Element | undefined, name: string): string {
    return (parent && child(parent, name)?.textContent?.trim()) || '';
}

/** KML aabbggrr → CSS #rrggbb and an opacity. */
export function kmlColor(value: string): { color: string; opacity: number } {
    const [, a, b, g, r] = /^#?([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(value)
        ?? /^(..)(..)(..)(..)$/.exec(DEFAULT_COLOR)!;
    return { color: `#${r}${g}${b}`.toLowerCase(), opacity: parseInt(a, 16) / 255 };
}

function plainText(html: string): string {
    const doc = new DOMParser().parseFromString(html.replace(/<br\s*\/?>/gi, '\n'), 'text/html');
    doc.querySelectorAll('script, style').forEach((el) => el.remove());
    return (doc.body.textContent ?? '').split('\n').map((line) => line.trim()).filter(Boolean).join('\n');
}

function positions(el: Element | undefined): Position[] {
    return text(el, 'coordinates').split(/\s+/).flatMap((tuple) => {
        const [lon, lat] = tuple.split(',').map((n) => (n === '' ? NaN : Number(n)));
        return Math.abs(lon) <= 180 && Math.abs(lat) <= 90 ? [[lon, lat]] : [];
    });
}

function ring(boundary: Element): Position[] {
    const points = positions(all(boundary, 'LinearRing')[0]);
    if (points.length < 3) return [];
    const [first, last] = [points[0], points[points.length - 1]];
    if (first[0] !== last[0] || first[1] !== last[1]) points.push(first);
    return points.length < 4 ? [] : points;
}

function geometries(placemark: Element): Geometry[] {
    const out: Geometry[] = [];
    for (const polygon of all(placemark, 'Polygon')) {
        const outer = child(polygon, 'outerBoundaryIs');
        const shell = outer ? ring(outer) : [];
        if (!shell.length) continue;
        const holes = Array.from(polygon.children).filter((el) => el.localName === 'innerBoundaryIs').map(ring);
        out.push({ type: 'Polygon', coordinates: [shell, ...holes.filter((h) => h.length)] });
    }
    for (const line of all(placemark, 'LineString')) {
        const points = positions(line);
        if (points.length >= 2) out.push({ type: 'LineString', coordinates: points });
    }
    for (const point of all(placemark, 'Point')) {
        const [at] = positions(point);
        if (at) out.push({ type: 'Point', coordinates: at });
    }
    return out;
}

function folderName(placemark: Element): string {
    for (let el = placemark.parentElement; el; el = el.parentElement) {
        if (el.localName === 'Folder') return text(el, 'name') || 'Overlays';
    }
    return 'Overlays';
}

/** Throws if the text is not KML. Placemarks without a usable shape are skipped. */
export function parseKml(source: string): Overlay[] {
    // A DTD has no place in this feed, and entity expansion is a classic way to hang a parser.
    if (/<!DOCTYPE/i.test(source)) throw new Error('Not a WMD Plotter feed.');
    const doc = new DOMParser().parseFromString(source, 'text/xml');
    if (doc.documentElement?.localName !== 'kml' || all(doc, 'parsererror').length) {
        throw new Error('Not a WMD Plotter feed.');
    }

    const styles = new Map(all(doc, 'Style').flatMap((el) => (el.id ? [[el.id, el] as const] : [])));
    const overlays: Overlay[] = [];
    for (const placemark of all(doc, 'Placemark')) {
        const style = styles.get(text(placemark, 'styleUrl').replace(/^#/, '')) ?? child(placemark, 'Style');
        const colorOf = (kind: string) => text(style && child(style, kind), 'color');
        const line = kmlColor(colorOf('LineStyle') || colorOf('IconStyle') || DEFAULT_COLOR);
        const fill = kmlColor(colorOf('PolyStyle') || `40${(colorOf('LineStyle') || DEFAULT_COLOR).slice(-6)}`);
        for (const geometry of geometries(placemark)) {
            if (overlays.length >= MAX_OVERLAYS) return overlays;
            overlays.push({
                type: 'Feature',
                geometry,
                properties: {
                    index: overlays.length,
                    group: folderName(placemark),
                    name: text(placemark, 'name') || 'Unnamed',
                    detail: plainText(text(placemark, 'description')),
                    color: line.color,
                    fill: fill.color,
                    fillOpacity: fill.opacity,
                },
            });
        }
    }
    return overlays;
}

export function boundsOf(overlays: Overlay[]): Bounds | null {
    let box: Bounds | null = null;
    const visit = (value: unknown): void => {
        if (!Array.isArray(value)) return;
        if (typeof value[0] !== 'number') return value.forEach(visit);
        const [lon, lat] = value as number[];
        box = box
            ? [Math.min(box[0], lon), Math.min(box[1], lat), Math.max(box[2], lon), Math.max(box[3], lat)]
            : [lon, lat, lon, lat];
    };
    for (const { geometry } of overlays) if ('coordinates' in geometry) visit(geometry.coordinates);
    return box;
}
