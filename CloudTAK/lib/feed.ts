// The WMD Plotter live feed: working out a feed's address from what the user pastes, and
// fetching it. GET <server>/kml/live/<token>.kml — the token is the credential, so the address
// is a secret: never log it.

export interface Feed {
    base: string;
    token: string;
}

export type FeedProblem = 'address' | 'blocked' | 'cleared' | 'token' | 'server' | 'unreadable';

export class FeedError extends Error {
    constructor(public problem: FeedProblem, message: string) {
        super(message);
    }
}

const TIMEOUT_MS = 20_000;
export const MAX_KML_CHARS = 10_000_000;

/**
 * Accepts the feed address itself, or the whole network-link file WMD Plotter downloads from
 * /kml/network.kml (the web app never shows the token, so that file is where people find it).
 */
export function parseFeed(text: string): Feed | null {
    const match = /https?:\/\/[^\s<>"']+?\/kml\/live\/([A-Za-z0-9._~-]+)\.kml(?![A-Za-z0-9._~/-])/i.exec(text);
    if (!match) return null;
    try {
        const url = new URL(match[0]);
        if (url.username || url.password) return null;
        return {
            base: url.origin + url.pathname.slice(0, url.pathname.toLowerCase().lastIndexOf('/kml/live/')),
            token: match[1],
        };
    } catch {
        return null;
    }
}

export function feedUrl(feed: Feed): string {
    return `${feed.base}/kml/live/${feed.token}.kml`;
}

/** Why the browser refused the request. It gives scripts no reason, so this names the likely ones. */
function blockedMessage(feed: Feed): string {
    if (feed.base.startsWith('http://') && globalThis.location?.protocol === 'https:') {
        return 'The WMD Plotter server uses http, and browsers block that from an https page. It needs https.';
    }
    return `The browser could not reach ${feed.base}. Either the server is down, its certificate is not `
        + 'trusted, or CloudTAK\'s security policy does not allow it yet (NGINX_CSP_CONNECT_SRC, see the README).';
}

export async function fetchFeed(feed: Feed, signal: AbortSignal): Promise<string> {
    let res: Response;
    let text: string;
    try {
        res = await fetch(feedUrl(feed), {
            signal: AbortSignal.any([signal, AbortSignal.timeout(TIMEOUT_MS)]),
            cache: 'no-store',
            credentials: 'omit',
            referrerPolicy: 'no-referrer',
        });
        text = await res.text();
    } catch (err) {
        if (signal.aborted) throw err;
        if (err instanceof DOMException && err.name === 'TimeoutError') {
            throw new FeedError('server', 'The WMD Plotter server did not answer in time.');
        }
        throw new FeedError('blocked', blockedMessage(feed));
    }
    if (res.status === 404) {
        // Same status for both; only the text tells a cleared scenario from a bad token.
        if (/no overlays/i.test(text)) {
            throw new FeedError('cleared', 'WMD Plotter has no overlays for this feed now: the scenario was cleared, or the server restarted.');
        }
        throw new FeedError('token', 'WMD Plotter does not recognise this feed. Get a new network link from it.');
    }
    if (res.status === 410) throw new FeedError('token', 'WMD Plotter retired this feed address. Get a new network link from it.');
    if (!res.ok) throw new FeedError('server', `The WMD Plotter server answered HTTP ${res.status}.`);
    if (text.length > MAX_KML_CHARS) throw new FeedError('unreadable', 'The feed is too large to draw.');
    return text;
}
