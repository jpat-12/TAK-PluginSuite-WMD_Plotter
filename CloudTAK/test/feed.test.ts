import { afterEach, describe, expect, it, vi } from 'vitest';
import { feedUrl, fetchFeed, parseFeed, type FeedError } from '../lib/feed.ts';

const URL_ = 'https://wmd.example.com/kml/live/7.ab12.kml';
const feed = parseFeed(URL_)!;

afterEach(() => vi.unstubAllGlobals());

describe('parseFeed', () => {
    it('reads a pasted address', () => {
        expect(Object.values(feed).sort()).toEqual(['7.ab12', 'https://wmd.example.com']);
        expect(feedUrl(feed)).toBe(URL_);
    });

    it('reads the network link file WMD Plotter downloads', () => {
        const file = `<?xml version="1.0"?><kml xmlns="http://www.opengis.net/kml/2.2"><NetworkLink><Link>
            <href>${URL_}</href><refreshInterval>30</refreshInterval></Link></NetworkLink></kml>`;
        expect(parseFeed(file)).toEqual(feed);
    });

    it('keeps a port and a sub-path', () => {
        expect(parseFeed('http://10.0.0.5:8000/wmd/kml/live/1.ab.kml')?.base).toBe('http://10.0.0.5:8000/wmd');
    });

    it.each(['', '7.0123', 'https://wmd.example.com/kml/network.kml', 'https://wmd.example.com/kml/live.kml',
        'javascript:/kml/live/1.ab.kml', 'https://user:pw@wmd.example.com/kml/live/1.ab.kml',
        'https://wmd.example.com/kml/live/1.ab.kml/../../x'])('refuses %j', (text) => {
        expect(parseFeed(text)).toBeNull();
    });
});

describe('fetchFeed', () => {
    const reply = (status: number, body: string) => vi.stubGlobal('fetch', vi.fn(async () => new Response(body, { status })));
    const problem = () => fetchFeed(feed, new AbortController().signal).then(() => 'none', (e: FeedError) => e.problem);

    it('sends no cookies or referrer and skips the cache', async () => {
        reply(200, '<kml/>');
        await expect(fetchFeed(feed, new AbortController().signal)).resolves.toBe('<kml/>');
        expect(fetch).toHaveBeenCalledWith(URL_, expect.objectContaining({
            credentials: 'omit', referrerPolicy: 'no-referrer', cache: 'no-store',
        }));
    });

    // Response texts as in WMD Plotter's backend/main.py: both are 404s.
    it('tells a cleared scenario from a bad token', async () => {
        reply(404, '{"detail":"No overlays computed yet. Run a scenario first."}');
        expect(await problem()).toBe('cleared');
        reply(404, '{"detail":"Invalid or expired feed link."}');
        expect(await problem()).toBe('token');
    });

    it('reports other failures', async () => {
        reply(410, '');
        expect(await problem()).toBe('token');
        reply(502, 'Bad gateway');
        expect(await problem()).toBe('server');
        vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch'); }));
        expect(await problem()).toBe('blocked');
    });

    it('never puts the token in an error message', async () => {
        vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch'); }));
        const err = await fetchFeed(feed, new AbortController().signal).catch((e: Error) => e) as Error;
        expect(err.message).toContain('wmd.example.com');
        expect(err.message).not.toContain(feed.token);
    });
});
