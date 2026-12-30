// The plugin's one piece of state: which feed is in use, what it last returned and how old that
// is. Lives outside the panel so the map keeps updating while the panel is closed.
import { computed, reactive, readonly } from 'vue';
import type { PluginAPI } from '@tak-ps/cloudtak';
import { FeedError, feedUrl, fetchFeed, parseFeed, type Feed } from './feed.ts';
import { parseKml, type Overlay } from './kml.ts';
import { draw, erase } from './map-layers.ts';

const SHARED_KEY = 'feed';
const OWN_KEY = 'plugin-wmd-plotter:feed';
export const REFRESH_MS = 30_000;
/** Two refreshes missed: say so and fade the zones, whatever the reason. */
export const OUT_OF_DATE_MS = 90_000;
const MAP_RETRY_MS = 1000;
/** How many refreshes between looks at the shared feed (5 minutes). */
const SHARED_EVERY = 10;

const state = reactive({
    source: null as 'own' | 'shared' | null,
    server: '',
    overlays: [] as Overlay[],
    hiddenGroups: [] as string[],
    updatedAt: null as number | null,
    problem: null as string | null,
    cleared: false,
    loading: false,
    now: Date.now(),
});

export const overlayState = readonly(state) as typeof state;
export const outOfDate = computed(() => state.overlays.length > 0
    && (state.cleared || state.updatedAt === null || state.now - state.updatedAt > OUT_OF_DATE_MS));

let api: PluginAPI | null = null;
let feed: Feed | null = null;
let request: AbortController | null = null;
let timer: ReturnType<typeof setInterval> | null = null;
let mapRetry: ReturnType<typeof setTimeout> | null = null;
let running = false;
let ticks = 0;

export function setApi(value: PluginAPI): void {
    api = value;
}

export function pluginApi(): PluginAPI {
    if (!api) throw new Error('[plugin-wmd-plotter] used before install()');
    return api;
}

function redraw(): void {
    if (mapRetry) clearTimeout(mapRetry);
    mapRetry = null;
    if (!running) return;
    const shown = state.overlays.filter((o) => !state.hiddenGroups.includes(o.properties.group));
    if (!shown.length) return erase(pluginApi());
    try {
        // Copies out of Vue's proxies: MapLibre posts these to its worker, which can't clone them.
        draw(pluginApi(), JSON.parse(JSON.stringify(shown)) as Overlay[], outOfDate.value);
    } catch {
        mapRetry = setTimeout(redraw, MAP_RETRY_MS);
    }
}

function reset(): void {
    request?.abort();
    request = null;
    Object.assign(state, { overlays: [], hiddenGroups: [], updatedAt: null, problem: null, cleared: false, loading: false });
    redraw();
}

export async function refresh(): Promise<void> {
    if (!feed || request) return;
    const mine = request = new AbortController();
    state.loading = true;
    try {
        const kml = await fetchFeed(feed, mine.signal);
        if (mine.signal.aborted) return;
        try {
            state.overlays = parseKml(kml);
        } catch (err) {
            throw new FeedError('unreadable', (err as Error).message);
        }
        Object.assign(state, { updatedAt: Date.now(), problem: null, cleared: false });
    } catch (err) {
        if (mine.signal.aborted) return;
        // The last zones stay on the map, marked out of date. WMD Plotter keeps results in memory
        // only, so "no overlays" can mean a server restart: taking a hazard zone off the map is
        // left to the operator (clear()).
        state.problem = err instanceof FeedError ? err.message : 'The feed could not be read.';
        state.cleared = err instanceof FeedError && err.problem === 'cleared';
    } finally {
        if (request === mine) {
            request = null;
            state.loading = false;
            state.now = Date.now();
            redraw();
        }
    }
}

/** Take the last zones off the map. The next refresh draws whatever the server has then. */
export function clear(): void {
    reset();
}

export function toggleGroup(group: string): void {
    state.hiddenGroups = state.hiddenGroups.includes(group)
        ? state.hiddenGroups.filter((g) => g !== group)
        : [...state.hiddenGroups, group];
    redraw();
}

function use(next: Feed | null, source: 'own' | 'shared' | null): void {
    reset();
    feed = next;
    state.source = next ? source : null;
    state.server = next ? new URL(next.base).host : '';
    if (running && next) void refresh();
}

function readOwn(): Feed | null {
    for (const store of [sessionStorage, localStorage]) {
        const saved = parseFeed(store.getItem(OWN_KEY) ?? '');
        if (saved) return saved;
    }
    return null;
}

function forgetOwn(): void {
    sessionStorage.removeItem(OWN_KEY);
    localStorage.removeItem(OWN_KEY);
}

async function readShared(): Promise<Feed | null> {
    const saved = await pluginApi().settings.get<string>(SHARED_KEY);
    return typeof saved === 'string' ? parseFeed(saved) : null;
}

/** This user's own feed if they set one, else the one an administrator shared. */
export async function chooseFeed(): Promise<void> {
    const own = readOwn();
    let next = own;
    if (!own) {
        try {
            next = await readShared();
        } catch (err) {
            if (!feed) state.problem = `Could not read the shared feed: ${(err as Error).message}`;
            return;
        }
        if (readOwn()) return; // set while we were asking
    }
    const source = own ? 'own' : 'shared';
    if (next && feed && feedUrl(next) === feedUrl(feed)) state.source = source;
    else if (next || feed) use(next, source);
}

/** Returns false if the text holds no feed address. */
export function useOwnFeed(text: string, remember: boolean): boolean {
    const parsed = parseFeed(text);
    if (!parsed) return false;
    forgetOwn();
    (remember ? localStorage : sessionStorage).setItem(OWN_KEY, feedUrl(parsed));
    use(parsed, 'own');
    return true;
}

export async function stopOwnFeed(): Promise<void> {
    forgetOwn();
    await chooseFeed();
}

/** Administrators only; the server refuses anyone else. Null stops sharing. */
export async function shareFeed(text: string | null): Promise<boolean> {
    if (text === null) {
        await pluginApi().settings.delete(SHARED_KEY);
    } else {
        const parsed = parseFeed(text);
        if (!parsed) return false;
        await pluginApi().settings.set(SHARED_KEY, feedUrl(parsed));
        forgetOwn();
    }
    await chooseFeed();
    return true;
}

export async function start(): Promise<void> {
    if (running) return;
    running = true;
    ticks = 0;
    timer = setInterval(() => void tick(), REFRESH_MS);
    await chooseFeed();
}

async function tick(): Promise<void> {
    const was = outOfDate.value;
    state.now = Date.now();
    if (outOfDate.value !== was) redraw();
    // An administrator can share, change or withdraw the feed while this client runs.
    if (state.source !== 'own' && ++ticks % SHARED_EVERY === 0) await chooseFeed();
    await refresh();
}

export function stop(): void {
    if (timer) clearInterval(timer);
    timer = null;
    use(null, null);
    running = false;
    erase(pluginApi());
}
