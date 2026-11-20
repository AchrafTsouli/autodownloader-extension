// One place for WitAnime's address. WitAnime has moved before
// (witanime.you → witanime.site); when it moves again, the user changes the
// address in Settings and every check below follows it.
// Loaded by the background worker, extension pages and content scripts.
const DEFAULT_SITE_ORIGIN = 'https://witanime.site';
const SITE_ORIGIN_KEY = 'animeOrbitSiteOrigin';
let currentSiteOrigin = DEFAULT_SITE_ORIGIN;

function siteOrigin() { return currentSiteOrigin; }
function siteHost() { return new URL(currentSiteOrigin).hostname; }

// Accepts "witanime.example", "https://witanime.example/anything".
function normalizeSiteOrigin(value) {
    const text = String(value || '').trim();
    const url = new URL(/^[a-z]+:\/\//i.test(text) ? text : `https://${text}`);
    if (url.protocol !== 'https:' || !url.hostname.includes('.')) throw new Error('Enter an https address such as witanime.site');
    return url.origin;
}

function isSiteUrl(value) {
    try { return new URL(value).origin === currentSiteOrigin; } catch { return false; }
}

// Poster images live on a sub-domain such as images.witanime.site.
function isSiteImage(value) {
    try {
        const url = new URL(value);
        const base = siteHost().replace(/^www\./, '');
        return url.protocol === 'https:' && (url.hostname === base || url.hostname.endsWith(`.${base}`));
    } catch { return false; }
}

function sitePosterPattern() {
    const base = siteHost().replace(/^www\./, '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return new RegExp(`https://images\\.${base}/posters/[^"'\\s)]+`);
}

const animeUrlFor = slug => `${currentSiteOrigin}/anime/${slug}`;
const watchUrlFor = (slug, number) => `${currentSiteOrigin}/watch/${slug}/${number}`;

// Keep the address current in every context.
if (typeof chrome !== 'undefined' && typeof chrome.storage?.local?.get === 'function') {
    Promise.resolve(chrome.storage.local.get(SITE_ORIGIN_KEY)).then(stored => {
        if (stored?.[SITE_ORIGIN_KEY]) currentSiteOrigin = stored[SITE_ORIGIN_KEY];
    }).catch(() => {});
    chrome.storage.onChanged?.addListener((changes, area) => {
        if (area === 'local' && changes[SITE_ORIGIN_KEY]) currentSiteOrigin = changes[SITE_ORIGIN_KEY].newValue || DEFAULT_SITE_ORIGIN;
    });
}
