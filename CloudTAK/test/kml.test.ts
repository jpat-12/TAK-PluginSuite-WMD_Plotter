import { describe, expect, it } from 'vitest';
import { boundsOf, kmlColor, parseKml } from '../lib/kml.ts';
import LIVE from './fixtures/live-feed.kml?raw';


describe('parseKml', () => {
    const overlays = parseKml(LIVE);
    const named = (name: string) => overlays.find((o) => o.properties.name === name)!;

    it('keeps every usable shape, in order, under its model', () => {
        expect(overlays.map((o) => [o.properties.group, o.properties.name, o.geometry.type])).toEqual([
            ['Chemical Plume — Testium', '[CHEM] INCIDENT: Testium', 'Point'],
            ['Chemical Plume — Testium', 'Low zone', 'Polygon'],
            ['Chemical Plume — Testium', 'High zone', 'Polygon'],
            ['Blast Zones — Test charge', 'Severe', 'Polygon'],
            ['Blast Zones — Test charge', 'Road', 'LineString'],
        ]);
    });

    it('reads colours from shared and inline styles', () => {
        expect(named('Low zone').properties).toMatchObject({ color: '#ffff00', fill: '#ffff00' });
        expect(named('Low zone').properties.fillOpacity).toBeCloseTo(0.35, 2);
        expect(named('[CHEM] INCIDENT: Testium').properties.color).toBe('#ff0000');
        // No fill colour in the style: a light fill in the outline's colour.
        expect(named('Severe').properties).toMatchObject({ color: '#ff8800', fill: '#ff8800' });
        expect(named('Severe').properties.fillOpacity).toBeCloseTo(0.25, 2);
    });

    it('closes open rings and keeps holes', () => {
        const low = named('Low zone').geometry as { coordinates: number[][][] };
        expect(low.coordinates[0]).toHaveLength(4);
        expect(low.coordinates[0][3]).toEqual(low.coordinates[0][0]);
        expect((named('High zone').geometry as { coordinates: unknown[] }).coordinates).toHaveLength(2);
    });

    it('turns descriptions into plain text and runs nothing in them', () => {
        const { detail } = named('[CHEM] INCIDENT: Testium').properties;
        expect(detail).toBe('Chemical: Testium\nWind: 10.0 mph from 270°');
        expect((globalThis as { pwned?: boolean }).pwned).toBeUndefined();
    });

    it('refuses anything that is not a feed', () => {
        for (const bad of ['', '<html><body>Sign in</body></html>', '<kml><Document>', 'not xml',
            '<!DOCTYPE kml [<!ENTITY a "b">]><kml/>']) {
            expect(() => parseKml(bad), bad).toThrow('Not a WMD Plotter feed.');
        }
        expect(parseKml('<kml xmlns="http://www.opengis.net/kml/2.2"><Document/></kml>')).toEqual([]);
    });
});

it('converts KML colours', () => {
    expect(kmlColor('80112233')).toEqual({ color: '#332211', opacity: 128 / 255 });
    expect(kmlColor('nonsense')).toEqual({ color: '#ff8800', opacity: 1 });
});

it('finds the bounds of all shapes', () => {
    expect(boundsOf(parseKml(LIVE))).toEqual([-100.1, 39.98, -99.9, 40.2]);
    expect(boundsOf([])).toBeNull();
});
