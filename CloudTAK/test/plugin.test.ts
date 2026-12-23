// The plugin as CloudTAK runs it: install → disable → enable, against a stand-in for the
// PluginAPI and the map, with WMD Plotter's replies faked at fetch().
import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { App } from 'vue';
import type { MenuItemConfig, PluginAPI } from '@tak-ps/cloudtak';
import WmdPlotterPlugin from '../index.ts';
import WmdPlotterPanel from '../lib/WmdPlotterPanel.vue';
import LIVE from './fixtures/live-feed.kml?raw';
import { clear, overlayState, OUT_OF_DATE_MS, outOfDate, REFRESH_MS, shareFeed, stopOwnFeed, toggleGroup, useOwnFeed } from '../lib/overlays.ts';

vi.mock('@tak-ps/vue-tabler', () => ({ TablerIconButton: { template: '<button><slot/></button>' } }));
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }));

const OWN = 'https://own.example.com/kml/live/1.aa.kml';
const SHARED = 'https://shared.example.com/kml/live/2.bb.kml';
const CLEARED = '{"detail":"No overlays computed yet. Run a scenario first."}';

function fakeMap() {
    const sources = new Map<string, { features: unknown[] }>();
    const layers: { id: string; type: string }[] = [{ id: 'base', type: 'raster' }, { id: 'cots', type: 'symbol' }];
    const paint: Record<string, unknown> = {};
    return {
        layers, paint,
        drawn: () => sources.get('plugin-wmd-plotter')?.features.length ?? 0,
        getStyle: () => ({ layers }),
        getSource: (id: string) => sources.has(id)
            ? { setData: (d: { features: unknown[] }) => { sources.set(id, structuredClone(d)); } } : undefined,
        addSource: (id: string, s: { data: { features: unknown[] } }) => { sources.set(id, structuredClone(s.data)); },
        removeSource: (id: string) => sources.delete(id),
        getLayer: (id: string) => layers.find((l) => l.id === id),
        addLayer: (layer: { id: string; type: string }, before?: string) => {
            layers.splice(before ? layers.findIndex((l) => l.id === before) : layers.length, 0, layer);
        },
        removeLayer: (id: string) => { layers.splice(layers.findIndex((l) => l.id === id), 1); },
        setPaintProperty: (id: string, name: string, value: unknown) => { paint[`${id}/${name}`] = value; },
        fitBounds: vi.fn(),
    };
}

let map: ReturnType<typeof fakeMap>;
let mapReady: boolean;
let shared: Record<string, unknown>;
let menu: Map<string, MenuItemConfig>;
let isAdmin: boolean;
let plugin: WmdPlotterPlugin;
let replies: Record<string, () => Response>;

const badge = () => (menu.get('plugin-wmd-plotter')?.badge as () => string | undefined)();

beforeEach(async () => {
    vi.useFakeTimers();
    sessionStorage.clear();
    localStorage.clear();
    map = fakeMap();
    mapReady = false;
    shared = {};
    menu = new Map();
    isAdmin = false;
    replies = { 'own.example.com': () => new Response(LIVE), 'shared.example.com': () => new Response(LIVE) };
    vi.stubGlobal('fetch', vi.fn(async (url: string) => replies[new URL(url).host]()));

    const refuse = () => { if (!isAdmin) throw new Error('User must be a System Administrator'); };
    const api = {
        get map() {
            if (!mapReady) throw new Error('Map has not been initialised');
            return map;
        },
        routes: { add: vi.fn() },
        menu: { add: (i: MenuItemConfig) => menu.set(i.key, i), remove: (k: string) => menu.delete(k) },
        profile: { get: async () => isAdmin },
        settings: {
            get: async (k: string) => shared[k],
            set: async (k: string, v: unknown) => { refuse(); shared[k] = v; },
            delete: async (k: string) => { refuse(); delete shared[k]; },
        },
    } as unknown as PluginAPI;
    plugin = await WmdPlotterPlugin.install({} as App, api);
    await plugin.disable(); // CloudTAK may do this first, before the map exists
    mapReady = true;
});

afterEach(async () => {
    await plugin.disable();
    vi.useRealTimers();
    vi.unstubAllGlobals();
});

const enable = async () => { await plugin.enable(); await flushPromises(); };
const pass = async (ms: number) => { await vi.advanceTimersByTimeAsync(ms); await flushPromises(); };

describe('feeds', () => {
    it('does nothing without one', async () => {
        await enable();
        expect(fetch).not.toHaveBeenCalled();
        expect([map.drawn(), badge(), overlayState.source]).toEqual([0, undefined, null]);
    });

    it('draws the shared feed for everyone, under CloudTAK\'s markers', async () => {
        shared.feed = SHARED;
        await enable();
        expect(overlayState).toMatchObject({ source: 'shared', server: 'shared.example.com', problem: null });
        expect(map.drawn()).toBe(5);
        expect(badge()).toBe('5');
        expect(map.layers.at(-1)?.id).toBe('cots');
        expect(map.layers).toHaveLength(5);
    });

    it('prefers the user\'s own feed, and goes back when they forget it', async () => {
        shared.feed = SHARED;
        await enable();
        expect(useOwnFeed('nonsense', false)).toBe(false);
        expect(useOwnFeed(OWN, false)).toBe(true);
        await flushPromises();
        expect(overlayState.server).toBe('own.example.com');
        await stopOwnFeed();
        await flushPromises();
        expect(overlayState.server).toBe('shared.example.com');
    });

    it('keeps the address for this tab only unless asked to remember it', () => {
        useOwnFeed(OWN, false);
        expect([sessionStorage.length, localStorage.length]).toEqual([1, 0]);
        useOwnFeed(OWN, true);
        expect([sessionStorage.length, localStorage.length]).toEqual([0, 1]);
    });

    it('lets only an administrator share', async () => {
        await enable();
        await expect(shareFeed(SHARED)).rejects.toThrow('System Administrator');
        isAdmin = true;
        await shareFeed(SHARED);
        expect(shared.feed).toBe(SHARED);
        await flushPromises();
        expect(map.drawn()).toBe(5);
        await shareFeed(null);
        expect(shared).toEqual({});
        expect([map.drawn(), overlayState.source]).toEqual([0, null]);
    });

    it('picks up a feed shared, changed or withdrawn while running', async () => {
        await enable();
        shared.feed = SHARED;
        await pass(REFRESH_MS * 10);
        expect(overlayState.server).toBe('shared.example.com');
        shared.feed = OWN;
        await pass(REFRESH_MS * 10);
        expect(overlayState.server).toBe('own.example.com');
        delete shared.feed;
        await pass(REFRESH_MS * 10);
        expect([map.drawn(), overlayState.source]).toEqual([0, null]);
    });
});

describe('keeping up to date', () => {
    beforeEach(async () => {
        shared.feed = SHARED;
        await enable();
    });

    it('refreshes on a timer and draws what changed', async () => {
        replies['shared.example.com'] = () => new Response(LIVE.replace(/<Folder>\s*<name>Blast[^]*<\/Folder>/, ''));
        await pass(REFRESH_MS);
        expect(fetch).toHaveBeenCalledTimes(2);
        expect(map.drawn()).toBe(3);
    });

    it('keeps the last zones through an outage, then marks them out of date', async () => {
        const opacity = () => map.paint['plugin-wmd-plotter-line/line-dasharray'];
        replies['shared.example.com'] = () => new Response('', { status: 502 });
        await pass(REFRESH_MS);
        expect([map.drawn(), outOfDate.value, badge(), opacity()]).toEqual([5, false, '!', undefined]);
        await pass(OUT_OF_DATE_MS);
        expect([map.drawn(), outOfDate.value, opacity()]).toEqual([5, true, [2, 2]]);

        replies['shared.example.com'] = () => new Response(LIVE);
        await pass(REFRESH_MS);
        expect([outOfDate.value, badge(), opacity(), overlayState.problem]).toEqual([false, '5', undefined, null]);
    });

    it('never takes a zone off the map by itself when the server has none', async () => {
        replies['shared.example.com'] = () => new Response(CLEARED, { status: 404 });
        await pass(REFRESH_MS);
        expect([map.drawn(), outOfDate.value]).toEqual([5, true]);
        expect(overlayState.problem).toMatch(/cleared, or the server restarted/);
        clear();
        expect(map.drawn()).toBe(0);
        await pass(REFRESH_MS);
        expect(map.drawn()).toBe(0);
    });

    it('ignores a reply that arrives after the feed was changed', async () => {
        let answer!: (r: Response) => void;
        vi.stubGlobal('fetch', vi.fn((url: string) => url === SHARED
            ? new Promise<Response>((resolve) => { answer = resolve; })
            : Promise.resolve(new Response(CLEARED, { status: 404 }))));
        await pass(REFRESH_MS);
        useOwnFeed(OWN, false);
        answer(new Response(LIVE));
        await flushPromises();
        expect([overlayState.server, map.drawn()]).toEqual(['own.example.com', 0]);
    });

    it('waits for the map if it is not ready', async () => {
        await plugin.disable();
        mapReady = false;
        await enable();
        expect(map.drawn()).toBe(0);
        mapReady = true;
        await pass(1000);
        expect(map.drawn()).toBe(5);
    });

    it('hides and shows one model', () => {
        toggleGroup('Chemical Plume — Testium');
        expect(map.drawn()).toBe(2);
        toggleGroup('Chemical Plume — Testium');
        expect(map.drawn()).toBe(5);
    });

    it('leaves nothing behind when disabled', async () => {
        await plugin.disable();
        expect(map.layers.map((l) => l.id)).toEqual(['base', 'cots']);
        expect(menu.size).toBe(0);
        const calls = vi.mocked(fetch).mock.calls.length;
        await pass(REFRESH_MS * 3);
        expect(fetch).toHaveBeenCalledTimes(calls);
    });
});

describe('panel', () => {
    it('lists the overlays as text and zooms to one', async () => {
        shared.feed = SHARED;
        await enable();
        const panel = mount(WmdPlotterPanel);
        await flushPromises();
        expect(panel.text()).toContain('shared by your administrator');
        expect(panel.text()).toContain('Threshold: 1 ppm');
        expect(panel.find('img').exists()).toBe(false);
        await panel.findAll('button').find((b) => b.text() === 'Road')!.trigger('click');
        expect(map.fitBounds).toHaveBeenCalledWith([[-100, 40], [-99.95, 40.05]], expect.anything());
        expect(panel.html()).not.toContain('2.bb');
        expect(panel.text()).not.toContain('Share with everyone');
    });

    it('takes a pasted address and says when it is not one', async () => {
        await enable();
        const panel = mount(WmdPlotterPanel);
        const use = () => panel.findAll('button').find((b) => b.text() === 'Use this feed')!.trigger('click');
        await panel.find('input[type=password]').setValue('https://own.example.com/');
        await use();
        expect(panel.text()).toContain('holds no WMD Plotter feed address');
        await panel.find('input[type=password]').setValue(OWN);
        await use();
        await flushPromises();
        expect(panel.text()).toContain('own.example.com');
    });
});
