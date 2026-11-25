importScripts('../shared/site-config.js', '../shared/host-config.js', '../shared/queue-tools.js');

const STORAGE_KEY = 'autoDownloaderJob';
const HISTORY_KEY = 'autoDownloaderHistory';
const QUALITY_PRIORITY = ['4K', 'FHD', 'HD', 'SD'];
const CAPTCHA_KEY = 'autoDownloaderCaptchaHosts';
// Hosts that showed an "I'm not a robot" check recently are tried last in
// automatic fallback. Forget after a week so a host can earn its place back.
const CAPTCHA_MEMORY_MS = 7 * 24 * 60 * 60 * 1000;
// How long a host tab may wait for the user to solve a verification check.
const VERIFICATION_TIMEOUT_MS = 5 * 60 * 1000;
// Download requests made while another queue is busy (from WitAnime page
// buttons or "Download next"). They start one after another, automatically.
const WAITING_KEY = 'autoDownloaderWaiting';
const MAX_WAITING = 20;
const ORGANIZED_EXTENSIONS = /^(mp4|mkv|avi|webm|mov|m4v|ts|zip|rar|7z)$/i;

function sanitizeFilePart(value) {
    return String(value || '')
        .replace(/[<>:"/\\|?*\u0000-\u001f]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .replace(/[. ]+$/, '')
        .slice(0, 80);
}

function slugFromEpisodeUrl(episodeUrl) {
    try {
        const parts = new URL(episodeUrl).pathname.split('/').filter(Boolean);
        return parts[1] === 'movie' ? parts[2] : parts[1];
    } catch {
        return null;
    }
}

function titleFromSlug(slug) {
    return String(slug || 'anime').split('-').filter(Boolean)
        .map(word => word[0].toUpperCase() + word.slice(1)).join(' ');
}

// "Anime Orbit/One Piece/One Piece - E1100 [FHD].mp4". Returns null when the
// host's file is not a recognizable video/archive, so it keeps its own name.
function organizedFileName(plan, originalName) {
    const extension = String(originalName || '').match(/\.([A-Za-z0-9]{2,4})$/)?.[1];
    if (!plan || !extension || !ORGANIZED_EXTENSIONS.test(extension)) return null;
    const title = sanitizeFilePart(plan.title) || 'Anime';
    const label = plan.movie ? title : `${title} - E${String(plan.episode).padStart(2, '0')}`;
    return `Anime Orbit/${title}/${label}${plan.quality ? ` [${plan.quality}]` : ''}.${extension.toLowerCase()}`;
}

async function animeTitleFor(job, episodeUrl) {
    const slug = slugFromEpisodeUrl(episodeUrl);
    try {
        if (typeof watchlist === 'function' && slug) {
            const item = (await watchlist()).find(entry => entry.url.endsWith(`/anime/${slug}`));
            if (item?.title) return item.title;
        }
    } catch {}
    return job.title || titleFromSlug(slug);
}

function validateEpisodeSelection(episodes) {
    if (!Array.isArray(episodes) || !episodes.length || episodes.length > 10000) throw new Error('Choose at least one episode');
    const numbers = new Set();
    for (const episode of episodes) {
        const url = new URL(episode.url);
        if (!Number.isInteger(episode.number) || episode.number < 1 || numbers.has(episode.number)
            || !['https:', 'http:'].includes(url.protocol)
            || !isSiteUrl(url.href)) {
            throw new Error('Invalid episode selection');
        }
        numbers.add(episode.number);
    }
}

// Options for downloads started outside the popup form, from the
// preferences saved the last time the popup started a queue.
async function savedDownloadOptions(slug = null) {
    const stored = await chrome.storage.local.get(['autoDownloaderPrefs', 'animeOrbitWatchlist']);
    const prefs = validateOrbitPreferences(stored.autoDownloaderPrefs);
    // M7: a followed anime can override quality, version, language and host.
    const item = slug ? (stored.animeOrbitWatchlist || []).find(entry => entry.url === animeUrlFor(slug)) : null;
    const own = validateAnimeDownloadPrefs(item?.downloadPrefs);
    if (own.quality) prefs.quality = own.quality;
    if (own.version) prefs.version = own.version;
    if (own.lang) prefs.language = own.lang;
    if (own.host) prefs.host = own.host;
    return {
        quality: prefs.quality || 'FHD',
        host: prefs.host || 'auto',
        version: prefs.version || null,
        lang: prefs.language || null,
        downloadManager: prefs.downloadManager || 'browser',
        fallbackMode: prefs.fallbackMode || 'fallback',
        hostPriority: (prefs.hostOrder || '').split(',')
            .map(value => normalizeHostLabel(value.trim()))
            .filter(value => HOST_PRIORITY.includes(value)),
        organizeFiles: prefs.organizeFiles !== false,
        concurrency: prefs.concurrency || 1
    };
}

async function previouslyDownloaded(urls) {
    const stored = await chrome.storage.local.get([HISTORY_KEY, 'animeOrbitWatchlist']);
    const known = new Set((stored[HISTORY_KEY] || []).flatMap(job => (job.results || [])
        .filter(record => ['completed', 'external_handoff'].includes(record.status))
        .map(record => record.episodeUrl)));
    for (const item of stored.animeOrbitWatchlist || []) {
        for (const number of item.downloadedEpisodes || []) known.add(`${item.url.replace('/anime/', '/watch/')}/${number}`);
    }
    return urls.filter(url => known.has(url));
}

// Start (or queue behind the current job) a download with saved preferences.
// Used by WitAnime page buttons, "Download next", the context menu and
// keyboard shortcuts. Returns {ok, job} | {ok, waiting, position} |
// {ok:false, duplicates} when episodes were downloaded before and !force.
async function quickDownload(message, sourceTabId) {
    const episodes = (Array.isArray(message.episodes) ? message.episodes : [])
        .map(episode => ({ number: Number(episode?.number), url: String(episode?.url || '') }));
    validateEpisodeSelection(episodes);
    if (!message.force) {
        const duplicates = await previouslyDownloaded(episodes.map(episode => episode.url));
        if (duplicates.length) return { ok: false, duplicates: episodes.filter(e => duplicates.includes(e.url)).map(e => e.number) };
    }
    const request = {
        episodes,
        title: String(message.title || '').slice(0, 150),
        options: await savedDownloadOptions(slugFromEpisodeUrl(episodes[0].url)),
        sourceTabId
    };
    // Outside the download window (M5) requests wait until it opens.
    const settings = typeof orbitSettings === 'function' ? await orbitSettings() : null;
    const outsideWindow = Boolean(settings && !inDownloadWindow(settings));
    // Decide and write under the waiting lock, so a request is never lost to
    // (or started twice by) startNextWaiting changing the list at the same time.
    return withWaitingLock(async () => {
        if (outsideWindow || jobIsBusy(await getJob())) {
            const waiting = await waitingRequests();
            if (waiting.length >= MAX_WAITING) throw new Error(`The waiting list is full (${MAX_WAITING} requests)`);
            waiting.push({ ...request, queuedAt: Date.now() });
            await chrome.storage.local.set({ [WAITING_KEY]: waiting });
            return { ok: true, waiting: true, position: waiting.length,
                startsAt: outsideWindow ? nextWindowStart(settings).getTime() : null };
        }
        return { ok: true, job: await startDownloadJob(request) };
    });
}

async function waitingRequests() {
    return (await chrome.storage.local.get(WAITING_KEY))[WAITING_KEY] || [];
}

// Every read-modify-write of the waiting list goes through this lock.
let waitingLock = Promise.resolve();
function withWaitingLock(action) {
    const task = waitingLock.then(action);
    waitingLock = task.catch(() => {});
    return task;
}

// Remove one waiting request. `queuedAt` identifies the entry the popup
// showed, so a list that changed meanwhile never loses the wrong request.
function removeWaiting(index, queuedAt) {
    return withWaitingLock(async () => {
        const waiting = await waitingRequests();
        if (!Number.isInteger(index) || index < 0 || index >= waiting.length
            || (queuedAt !== undefined && waiting[index].queuedAt !== queuedAt)) {
            throw new Error('The waiting list changed; try again');
        }
        waiting.splice(index, 1);
        await chrome.storage.local.set({ [WAITING_KEY]: waiting });
    });
}

// ignoreWindow: the user pressed "Start now", so the download window is skipped.
function startNextWaiting({ ignoreWindow = false } = {}) {
    return withWaitingLock(async () => {
        if (jobIsBusy(await getJob())) return;
        if (!ignoreWindow && typeof orbitSettings === 'function' && !inDownloadWindow(await orbitSettings())) return;
        const [next, ...rest] = await waitingRequests();
        if (!next) return;
        await chrome.storage.local.set({ [WAITING_KEY]: rest });
        try {
            await startDownloadJob(next);
        } catch (error) {
            await chrome.notifications.create(`waiting-${Date.now()}`, {
                type: 'basic', iconUrl: '/assets/icons/icon128.png',
                title: 'A waiting download could not start',
                message: `${next.title || 'Episodes'}: ${error.message}`
            }).catch(() => {});
        }
    });
}
const pendingDownloadTabs = new Map();
const cancellationWaiters = new Set();
let activeJob = null;
let running = false;
let stopRequested = false;
let pauseRequested = false;
const skipRequested = new Set(); // episode numbers the user skipped
let keepAliveTimer = null;

// MV3 service workers can be terminated after ~30s with no extension-API
// activity, even mid-await on a setTimeout-based wait (e.g. mp4upload's
// 150s download-start timeout). That silently kills the whole in-flight
// job (pendingDownloadTabs, the processEpisode call) with no recovery.
// A cheap real API call every 20s resets Chrome's idle clock and keeps the
// worker alive for the whole duration a job is actually running.
function startKeepAlive() {
    if (keepAliveTimer) return;
    keepAliveTimer = setInterval(() => {
        chrome.runtime.getPlatformInfo(() => {});
    }, 20000);
}

function stopKeepAlive() {
    if (keepAliveTimer) {
        clearInterval(keepAliveTimer);
        keepAliveTimer = null;
    }
}

function now() {
    return new Date().toISOString();
}

function throwIfStopped() {
    if (stopRequested) throw new Error('Stopped by user');
}

// `episode` lets Skip cancel one episode while another keeps running (L1).
function withCancellation(promise, episode = null) {
    if (stopRequested) return Promise.reject(new Error('Stopped by user'));
    const waiter = { episode, reject: null };
    const cancellation = new Promise((resolve, reject) => {
        waiter.reject = reject;
        cancellationWaiters.add(waiter);
    });
    return Promise.race([promise, cancellation]).finally(() => {
        cancellationWaiters.delete(waiter);
    });
}

async function getJob() {
    if (activeJob) return activeJob;
    const stored = await chrome.storage.local.get(STORAGE_KEY);
    activeJob = stored[STORAGE_KEY] || null;
    return activeJob;
}

async function saveJob(job) {
    activeJob = job;
    job.updatedAt = now();
    await chrome.storage.local.set({ [STORAGE_KEY]: job });
    const completed = job.results.filter(item => item.status === 'completed').length;
    const failed = job.results.filter(item => item.status === 'failed').length;
    const terminal = completed + failed
        + job.results.filter(item =>
            ['cancelled', 'skipped', 'manual_action_required', 'external_handoff'].includes(item.status)
        ).length;
    const badgeText = ['running', 'queued', 'pausing', 'stopping'].includes(job.status)
        ? `${terminal}/${job.episodes.length}`
        : (failed ? String(failed) : '');
    await chrome.action.setBadgeBackgroundColor({ color: failed ? '#c62828' : '#1976d2' });
    await chrome.action.setBadgeText({ text: badgeText });
    // Nothing to report about downloads: show the unwatched count instead.
    if (!badgeText && typeof updateUnwatchedBadge === 'function') updateUnwatchedBadge().catch(() => {});
    chrome.runtime.sendMessage({ type: 'JOB_UPDATED', job }).catch(() => {});
}

async function archiveJob(job) {
    const stored = await chrome.storage.local.get(HISTORY_KEY);
    const history = Array.isArray(stored[HISTORY_KEY]) ? stored[HISTORY_KEY] : [];
    const snapshot = JSON.parse(JSON.stringify(job));
    delete snapshot.sourceTabId;
    for (const result of snapshot.results || []) {
        delete result.episodeTabId;
        delete result.hostTabId;
        delete result.finalHostTabId;
        delete result.redirectTabId;
        delete result.relatedHostTabIds;
    }
    const next = [snapshot, ...history.filter(item => item.id !== job.id)].slice(0, 20);
    await chrome.storage.local.set({ [HISTORY_KEY]: next });
}

function qualityOrder(requestedQuality, fallbackMode) {
    if (fallbackMode === 'strict') return [requestedQuality];
    if (fallbackMode === 'smallest') return [...QUALITY_PRIORITY].reverse();
    if (fallbackMode === 'lower') {
        const index = QUALITY_PRIORITY.indexOf(requestedQuality);
        return index === -1 ? [requestedQuality] : QUALITY_PRIORITY.slice(index);
    }
    return [requestedQuality, ...QUALITY_PRIORITY.filter(item => item !== requestedQuality)];
}

function buildDownloadChoices(downloads, options) {
    const requestedQuality = options.quality;
    const requestedHost = options.host;
    const supported = downloads.filter(item =>
        (hostIsAutomatic(item.host)
            || (item.host === requestedHost && HOST_ADAPTERS[item.host]?.manual))
        && (!options.version || item.version === options.version)
        && (!options.lang || item.lang === options.lang)
    );
    const configuredOrder = Array.isArray(options.hostPriority)
        ? options.hostPriority.filter(host => hostIsAutomatic(host))
        : [];
    const captchaHosts = new Set(options.captchaHosts || []);
    const unreliable = new Set(unreliableHosts(options.hostStats));
    const ordered = [...new Set([...configuredOrder, ...HOST_PRIORITY])].filter(host => host !== requestedHost);
    // Keep the user's order, but move hosts that keep failing (M6) below the
    // reliable ones; hosts that recently showed a captcha stay last.
    const fallbacks = [
        ...ordered.filter(host => !captchaHosts.has(host) && !unreliable.has(host)),
        ...ordered.filter(host => !captchaHosts.has(host) && unreliable.has(host)),
        ...ordered.filter(host => captchaHosts.has(host))
    ];
    const hostOrder = requestedHost !== 'auto' && options.fallbackMode === 'strict'
        ? [requestedHost]
        : [
            ...(requestedHost !== 'auto' ? [requestedHost] : []),
            // An explicitly chosen host always stays first; among the rest,
            // hosts that recently demanded a captcha move to the back.
            ...fallbacks
        ];
    const choices = [];

    for (const quality of qualityOrder(requestedQuality, options.fallbackMode)) {
        const candidates = supported.filter(item => item.quality === quality);
        for (const host of hostOrder) {
            const item = candidates.find(candidate => candidate.host === host);
            if (!item) continue;
            choices.push({
                item,
                qualityFallback: quality !== requestedQuality,
                hostFallback: requestedHost !== 'auto' && host !== requestedHost
            });
        }
        if (options.fallbackMode === 'strict' && choices.length) break;
    }
    return choices;
}

// ---- M6 Host scoreboard -----------------------------------------------------
const HOST_STATS_KEY = 'autoDownloaderHostStats';
// A host with 3+ tries that fails at least half the time is "unreliable".
function unreliableHosts(stats = {}) {
    return Object.entries(stats || {}).filter(([, s]) => {
        const tries = (s.ok || 0) + (s.fail || 0);
        return tries >= 3 && (s.ok || 0) / tries < 0.5;
    }).map(([host]) => host);
}
async function hostStatsSnapshot() {
    try { return (await chrome.storage.local.get(HOST_STATS_KEY))[HOST_STATS_KEY] || {}; } catch { return {}; }
}
let hostStatsLock = Promise.resolve();
function recordHostResult(host, ok, startMs) {
    if (!host) return;
    hostStatsLock = hostStatsLock.then(async () => {
        const stats = await hostStatsSnapshot();
        const entry = stats[host] || { ok: 0, fail: 0, totalMs: 0 };
        if (ok) { entry.ok++; entry.totalMs += Math.max(0, startMs || 0); } else entry.fail++;
        entry.lastAt = Date.now();
        entry.lastOk = ok;
        stats[host] = entry;
        await chrome.storage.local.set({ [HOST_STATS_KEY]: stats });
    }).catch(() => {});
}

async function recentCaptchaHosts() {
    try {
        const stored = (await chrome.storage.local.get(CAPTCHA_KEY))[CAPTCHA_KEY] || {};
        const cutoff = Date.now() - CAPTCHA_MEMORY_MS;
        return Object.keys(stored).filter(host => stored[host] > cutoff);
    } catch {
        return [];
    }
}

async function rememberCaptchaHost(host) {
    if (!host) return;
    try {
        const stored = (await chrome.storage.local.get(CAPTCHA_KEY))[CAPTCHA_KEY] || {};
        stored[host] = Date.now();
        await chrome.storage.local.set({ [CAPTCHA_KEY]: stored });
    } catch {}
}

function chooseDownload(downloads, requestedQuality, requestedHost, fallbackMode) {
    return buildDownloadChoices(downloads, {
        quality: requestedQuality,
        host: requestedHost,
        fallbackMode
    })[0] || null;
}

function waitForTabComplete(tabId, timeoutMs = 30000) {
    return new Promise((resolve, reject) => {
        const timeout = setTimeout(() => finish(new Error('Page load timed out')), timeoutMs);
        function listener(changedTabId, changeInfo) {
            if (changedTabId === tabId && changeInfo.status === 'complete') finish();
        }
        function finish(error) {
            clearTimeout(timeout);
            chrome.tabs.onUpdated.removeListener(listener);
            error ? reject(error) : resolve();
        }
        chrome.tabs.onUpdated.addListener(listener);
        chrome.tabs.get(tabId).then(tab => {
            if (tab.status === 'complete') finish();
        }).catch(error => finish(error));
    });
}

async function extractEpisode(tabId) {
    await chrome.scripting.executeScript({
        target: { tabId },
        world: 'MAIN',
        files: ['src/injected/site-request.js', 'src/injected/anime-content.js']
    });
    const [{ result } = {}] = await chrome.scripting.executeScript({
        target: { tabId },
        world: 'MAIN',
        func: () => window.autoDownloaderExtractEpisode()
    });
    if (!result?.downloads?.length) throw new Error('No download links were extracted');
    return result;
}

async function prepareModernDownload(tabId, token) {
    const [{ result } = {}] = await chrome.scripting.executeScript({
        target: { tabId },
        world: 'MAIN',
        func: value => window.autoDownloaderPrepareDownload(value),
        args: [token]
    });
    if (typeof result !== 'string' || !isSiteUrl(result) || !new URL(result).pathname.startsWith('/watch/download-gate/')) {
        throw new Error('WitAnime did not return a valid download gate');
    }
    return result;
}

async function openModernDownload(tabId, requested, episode = null) {
    await withCancellation(waitForTabComplete(tabId), episode);
    const extracted = await withCancellation(extractEpisode(tabId), episode);
    const source = extracted.downloads.find(item => item.host === requested.host
        && item.quality === requested.quality
        && item.version === requested.version && item.lang === requested.lang);
    if (!source) throw new Error('Selected source is no longer available on the episode page');
    const gateUrl = await withCancellation(prepareModernDownload(tabId, source.token), episode);
    // Navigate from the Witanime document that prepared the token, just as
    // the site's player does, rather than opening a gate from an extension tab.
    await chrome.scripting.executeScript({
        target:{tabId}, world:'MAIN', args:[gateUrl],
        func:url => { window.location.assign(url); }
    });
}

function waitForDownloadStart(tabId, timeoutMs, metadata = {}) {
    return new Promise((resolve, reject) => {
        const tabIds = new Set([tabId]);
        function cleanup() {
            for (const id of tabIds) pendingDownloadTabs.delete(id);
        }
        const expire = () => {
            cleanup();
            reject(new Error('Download did not start before timeout'));
        };
        let timeout = setTimeout(expire, timeoutMs);
        const pending = {
            tabIds,
            startedAt: Date.now(),
            ...metadata,
            // Restart the countdown, e.g. while the user solves a captcha.
            extendTimeout(ms) {
                clearTimeout(timeout);
                timeout = setTimeout(expire, ms);
            },
            resolve(item) {
                clearTimeout(timeout);
                const result = { ...item, relatedTabIds: [...tabIds] };
                cleanup();
                resolve(result);
            },
            reject(error) {
                clearTimeout(timeout);
                cleanup();
                reject(error);
            }
        };
        pendingDownloadTabs.set(tabId, pending);
    });
}

// Some redirect services open the final file host in a child tab rather than
// navigating in place. Associate that child with the same pending download.
chrome.tabs.onCreated.addListener(tab => {
    const pending = pendingDownloadTabs.get(tab.openerTabId);
    if (!pending || !tab.id) return;
    pending.tabIds.add(tab.id);
    pendingDownloadTabs.set(tab.id, pending);
});

chrome.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
    const pending = pendingDownloadTabs.get(tabId);
    if (!pending || changeInfo.status !== 'complete') return;
    let url;
    try { url = new URL(tab.url); } catch { return; }
    if (url.origin === siteOrigin() && url.pathname.startsWith('/watch/download-gate/')
        && /غير موجودة|not found|\b404\b/i.test(tab.title || '')) {
        pending.reject(new Error('WitAnime download gate rejected or expired (page not found); retrying requires a fresh episode session'));
    }
});

async function downloadMatchesPending(item, pending) {
    const tabs = await Promise.all([...pending.tabIds].map(id => chrome.tabs.get(id).catch(() => null)));
    const pages = tabs.flatMap(tab => {
        try { return [new URL(tab.url)]; } catch { return []; }
    });
    return [item.referrer,item.url,item.finalUrl].some(value => {
        try {
            let url = new URL(value);
            if (url.protocol === 'blob:') url = new URL(url.pathname);
            if (!['https:','http:'].includes(url.protocol)) return false;
            return detectHost(url.href) === pending.host || pages.some(page =>
                page.origin === url.origin && (page.origin !== siteOrigin() || page.pathname === url.pathname));
        } catch { return false; }
    });
}

// True when the download's referrer/URL is exactly a page open in one of the
// episode's tabs (fragment ignored). The strongest evidence available.
async function downloadFromExactTab(item, pending) {
    const strip = value => { try { const url = new URL(value); url.hash = ''; return url.href; } catch { return null; } };
    const tabs = await Promise.all([...pending.tabIds].map(id => chrome.tabs.get(id).catch(() => null)));
    const pages = new Set(tabs.map(tab => strip(tab?.url)).filter(Boolean));
    return [item.referrer, item.url, item.finalUrl].some(value => pages.has(strip(value)));
}

async function findPendingForDownload(item) {
    const direct = pendingDownloadTabs.get(item.tabId);
    if (direct) return direct;
    // Chrome's DownloadItem has no source tab ID. Match its URL/referrer to
    // the pending host or its redirect tabs instead of claiming any download
    // the user happens to start while an episode is waiting. With two
    // episodes at once (L1) several entries can be waiting.
    const live = [...new Set(pendingDownloadTabs.values())]
        .filter(candidate => [...candidate.tabIds].some(id => pendingDownloadTabs.get(id) === candidate));
    if (!live.length) return null;
    const exact = [];
    for (const candidate of live) if (await downloadFromExactTab(item, candidate)) exact.push(candidate);
    if (exact.length === 1) return exact[0];
    const loose = [];
    for (const candidate of (exact.length ? exact : live)) if (await downloadMatchesPending(item, candidate)) loose.push(candidate);
    if (loose.length <= 1) return loose[0] || null;
    // Same host, nothing else tells them apart: the longest-waiting episode.
    return loose.sort((a, b) => a.startedAt - b.startedAt)[0];
}

// onCreated and onDeterminingFilename fire for the same download in either
// order, and onCreated removes the pending entry once it resolves. Share one
// lookup per download so both always see the same episode.
const pendingLookups = new Map();
function lookupPendingForDownload(item) {
    if (!pendingLookups.has(item.id)) {
        pendingLookups.set(item.id, findPendingForDownload(item).catch(() => null));
        setTimeout(() => pendingLookups.delete(item.id), 60000);
    }
    return pendingLookups.get(item.id);
}

chrome.downloads.onCreated.addListener(async item => {
    const pending = await lookupPendingForDownload(item);
    if (pending) pending.resolve(item);
});

chrome.downloads.onDeterminingFilename?.addListener((item, suggest) => {
    // Unrelated browser downloads keep their normal name, without delay.
    if (!pendingDownloadTabs.size && !pendingLookups.has(item.id)) return;
    lookupPendingForDownload(item).then(pending => {
        const filename = organizedFileName(pending?.organize, item.filename);
        filename ? suggest({ filename, conflictAction: 'uniquify' }) : suggest();
    }).catch(() => suggest());
    return true;
});

chrome.downloads.onChanged.addListener(async delta => {
    if (!delta.state && !delta.error) return;
    const job = await getJob();
    if (!job) return;
    const record = job.results.find(result => result.downloadId === delta.id);
    if (!record) return;
    await applyDownloadState(job, record, {state:delta.state?.current,error:delta.error?.current});
});

async function applyDownloadState(job, record, download) {
    if (['cancelled','completed','external_handoff'].includes(record.status)) return;

    if (download.state === 'complete') {
        record.status = 'completed';
        record.completedAt = now();
        if(typeof confirmBrowserEpisodeDownload==='function') await serializeTracker(() => confirmBrowserEpisodeDownload(record)).catch(() => {});
        if (record.hostTabId) chrome.tabs.remove(record.hostTabId).catch(() => {});
        if (record.finalHostTabId && record.finalHostTabId !== record.hostTabId) {
            chrome.tabs.remove(record.finalHostTabId).catch(() => {});
        }
        for (const tabId of record.relatedHostTabIds || []) {
            chrome.tabs.remove(tabId).catch(() => {});
        }
    } else if (download.state === 'interrupted' || download.error) {
        const errorCode = download.error || 'Download interrupted';

        // Cancellation is only an unverified manager handoff when external
        // mode was selected. In browser mode it is an actual cancellation.
        if (errorCode === 'USER_CANCELED' && record.downloadStartedAt
            && job.options.downloadManager === 'external') {
            record.status = 'external_handoff';
            record.reason = 'Download handed to an external download manager';
            record.completedAt = now();
        } else if (errorCode === 'USER_CANCELED') {
            record.status = 'cancelled';
            record.reason = 'Browser download cancelled';
            record.completedAt = now();
        } else {
            record.status = 'failed';
            record.reason = errorCode;
            record.completedAt = now();
        }
    } else return;
    await saveJob(job);
    if (['failed','paused'].includes(job.status)) await archiveJob(job);
    await finishJobIfSettled(job);
}

async function finishJobIfSettled(job) {
    const terminal = job.results.filter(item =>
        ['completed', 'failed', 'cancelled', 'skipped', 'manual_action_required', 'external_handoff'].includes(item.status)
    );
    if (job.queueFinished && terminal.length === job.results.length) {
        job.status = stopRequested ? 'cancelled' : 'completed';
        job.finishedAt = now();
        await saveJob(job);
        await archiveJob(job);
        const completed = job.results.filter(item => item.status === 'completed').length;
        const handoffs = job.results.filter(item => item.status === 'external_handoff').length;
        const failed = job.results.filter(item => item.status === 'failed').length;
        // A finished queue hands over to the next waiting request. A queue the
        // user stopped does not: they can start the waiting list from the popup.
        if (job.status === 'completed') setTimeout(() => startNextWaiting().catch(() => {}), 1500);
        if (failed && typeof scheduleAutoRetry === 'function') await scheduleAutoRetry(job).catch(() => {});
        await chrome.notifications.create(`autodownloader-${job.id}`, {
            type: 'basic',
            iconUrl: '/assets/icons/icon128.png',
            title: 'Auto Downloader finished',
            message: `${completed} browser downloads completed, ${handoffs} sent to an external manager${failed ? `, ${failed} failed` : ''}. External completion is not verified.`
        });
    }
}

async function closeAttemptTabs(record, episodeTabId) {
    const tabs = new Set([
        record.hostTabId,
        record.finalHostTabId,
        record.redirectTabId,
        ...(record.relatedHostTabIds || [])
    ].filter(tabId => tabId && tabId !== episodeTabId));
    await Promise.all([...tabs].map(tabId => chrome.tabs.remove(tabId).catch(() => {})));
    record.hostTabId = null;
    record.finalHostTabId = null;
    record.redirectTabId = null;
    record.relatedHostTabIds = [];
}

async function attemptDownloadChoice(job, record, episodeTab, choice) {
    const routeHost = choice.item.urlHost || choice.item.host;
    const requiresManualAction = Boolean(HOST_ADAPTERS[routeHost]?.manual);
    const usesNativeSiteFlow = choice.item.flow !== 'witanime_api'
        && ['wtsrv', 'kuhaku'].includes(routeHost);
    const hostTab = usesNativeSiteFlow
        ? episodeTab
        : await chrome.tabs.create({
            url: choice.item.flow === 'witanime_api' ? record.episodeUrl : 'about:blank',
            active: requiresManualAction
        });

    record.actualQuality = choice.item.quality;
    record.actualHost = choice.item.host;
    record.version = choice.item.version || null;
    record.lang = choice.item.lang || null;
    record.routeHost = routeHost;
    record.qualityFallback = choice.qualityFallback;
    record.hostFallback = choice.hostFallback;
    record.hostTabId = hostTab.id;
    record.status = choice.item.flow === 'witanime_api' ? 'preparing_download' : 'waiting_for_download';
    await saveJob(job);

    const downloadStarted = waitForDownloadStart(hostTab.id, hostTimeout(routeHost), {
        host: routeHost,
        episode: record.episode,
        allowExternal: job.options.downloadManager === 'external',
        organize: job.options.organizeFiles === false ? null : {
            title: await animeTitleFor(job, record.episodeUrl),
            episode: record.episode,
            quality: choice.item.quality,
            movie: /\/movie\//.test(record.episodeUrl || '')
        }
    });
    // Preparation can outlast the download timeout or lose its page. Attach
    // a handler now; the awaited original promise still propagates the error.
    downloadStarted.catch(() => {});

    try {
        if (choice.item.flow === 'witanime_api') {
            record.status = 'waiting_for_download';
            await saveJob(job);
            await openModernDownload(hostTab.id, choice.item, record.episode);
            if (requiresManualAction) {
                record.status = 'waiting_for_verification';
                record.hostMessage = 'Complete the Send verification and click its download button.';
                await saveJob(job);
                await chrome.tabs.update(hostTab.id, { active: true }).catch(() => {});
                await chrome.notifications.create(`manual-${job.id}-${record.episode}`, {
                    type: 'basic',
                    iconUrl: '/assets/icons/icon128.png',
                    title: `Episode ${record.episode} needs your help`,
                    message: record.hostMessage,
                    priority: 2
                });
            }
        } else if (usesNativeSiteFlow) {
            await chrome.scripting.executeScript({
                target: { tabId: hostTab.id },
                world: 'MAIN',
                func: index => window.autoDownloaderOpenDownloadIndex(index),
                args: [choice.item.index]
            });
        } else {
            await chrome.tabs.update(hostTab.id, { url: choice.item.url });
        }
    } catch (error) {
        const pending = pendingDownloadTabs.get(hostTab.id);
        if (pending) pending.reject(error);
        await downloadStarted.catch(() => {});
        throw error;
    }

    const download = await withCancellation(downloadStarted, record.episode);
    record.downloadId = download.id || null;
    record.filename = download.filename || null;
    record.finalHostTabId = download.tabId > 0 ? download.tabId : null;
    record.relatedHostTabIds = download.relatedTabIds || [hostTab.id];
    record.status = download.external ? 'external_handoff' : 'downloading';
    record.reason = download.external
        ? 'Final download control was handed to the configured external manager'
        : null;
    record.downloadStartedAt = now();

    const relatedTabs = await Promise.all(
        (record.relatedHostTabIds || []).map(tabId => chrome.tabs.get(tabId).catch(() => null))
    );
    const usesMegaBlob = String(download.url || '').startsWith('blob:')
        || relatedTabs.some(tab => {
            try {
                return /(^|\.)mega\.nz$/i.test(new URL(tab?.url || '').hostname);
            } catch {
                return false;
            }
        });

    if (!usesMegaBlob) {
        await closeAttemptTabs(record, usesNativeSiteFlow ? hostTab.id : episodeTab.id);
        record.hostTabClosedAt = now();
    }
    await saveJob(job);
    // Completion/interruption can arrive before processEpisode has assigned
    // downloadId, especially with small files or an external download manager.
    if (record.downloadId) {
        const [current] = await chrome.downloads.search({id:record.downloadId}).catch(() => []);
        if (current) await applyDownloadState(job, record, current);
    }
    return { consumedEpisodeTab: usesNativeSiteFlow };
}

async function processEpisode(job, episode) {
    const record = {
        episode: episode.number,
        episodeUrl: episode.url,
        requestedQuality: job.options.quality,
        requestedHost: job.options.host,
        status: 'extracting',
        attempts: 1,
        startedAt: now()
    };
    job.results.push(record);
    await saveJob(job);

    let episodeTab;
    try {
        episodeTab = await chrome.tabs.create({ url: episode.url, active: false });
        record.episodeTabId = episodeTab.id;
        throwIfStopped();
        await withCancellation(waitForTabComplete(episodeTab.id), episode.number);
        throwIfStopped();
        const extracted = await withCancellation(extractEpisode(episodeTab.id), episode.number);
        throwIfStopped();
        const choiceOptions = {...job.options, captchaHosts: await recentCaptchaHosts(), hostStats: await hostStatsSnapshot()};
        let choices = buildDownloadChoices(extracted.downloads, choiceOptions);
        if (!choices.length) throw new Error('Requested quality, language, version, or host is unavailable');

        record.attemptErrors = [];
        let refreshedSession = false;
        let tabRecoveries = 0;
        for (let index = 0; index < choices.length; index++) {
            const choice = choices[index];
            record.attempts = index + 1;
            record.status = 'opening_host';
            await saveJob(job);
            const attemptStartedAt = Date.now();
            try {
                const outcome = await attemptDownloadChoice(job, record, episodeTab, choice);
                recordHostResult(choice.item.host, true, Date.now() - attemptStartedAt);
                if (outcome.consumedEpisodeTab) episodeTab = null;
                return;
            } catch (error) {
                // Stops, skips and lost tabs say nothing about the host itself.
                const userOrTab = stopRequested || skipRequested.has(episode.number)
                    || /No tab with id|Frame with ID \d+ was removed|frame (?:was )?removed|No frame with id|document (?:was )?unloaded|expired|HTTP (404|419)/i.test(error.message);
                if (!userOrTab) recordHostResult(choice.item.host, false);
                record.attemptErrors.push({
                    host: choice.item.host,
                    quality: choice.item.quality,
                    reason: error.message,
                    at: now()
                });
                await closeAttemptTabs(record, episodeTab?.id);

                if (stopRequested || skipRequested.has(episode.number)) throw error;
                const expired = /expired|HTTP (404|419)/i.test(error.message);
                const lostPage = /No tab with id|Frame with ID \d+ was removed|frame (?:was )?removed|No frame with id|document (?:was )?unloaded/i.test(error.message);
                if (lostPage && tabRecoveries >= 2) {
                    throw new Error('The episode page repeatedly closed or navigated during download preparation. Keep the episode tab open and retry.');
                }
                if (choice.item.flow === 'witanime_api'
                    && ((expired && !refreshedSession) || (lostPage && tabRecoveries < 2))) {
                    if (lostPage) {
                        tabRecoveries++;
                        // A navigation destroys the injected request; a closed tab
                        // cannot be reused by any of the remaining host choices.
                        await chrome.tabs.remove(episodeTab.id).catch(() => {});
                        episodeTab = await chrome.tabs.create({url:episode.url,active:false});
                        record.episodeTabId = episodeTab.id;
                    } else {
                        refreshedSession = true;
                        await chrome.tabs.reload(episodeTab.id);
                    }
                    await withCancellation(waitForTabComplete(episodeTab.id), episode.number);
                    const refreshed = await withCancellation(extractEpisode(episodeTab.id), episode.number);
                    const freshChoices = buildDownloadChoices(refreshed.downloads, choiceOptions);
                    const sameChoice = (a,b) => a.item.host === b.item.host
                        && a.item.quality === b.item.quality
                        && a.item.version === b.item.version && a.item.lang === b.item.lang;
                    // Every token belongs to the refreshed page/session, including
                    // tokens for hosts that have not yet been attempted.
                    const remaining = choices.slice(index + 1).map(old =>
                        freshChoices.find(fresh => sameChoice(old,fresh))).filter(Boolean);
                    const replacement = freshChoices.find(fresh => sameChoice(choice,fresh));
                    choices.splice(index + 1, choices.length, ...(replacement ? [replacement] : []), ...remaining);
                }
            }
        }
        const summary = record.attemptErrors
            .map(item => `${item.host}/${item.quality}: ${item.reason}`)
            .join('; ');
        throw new Error(`All supported hosts failed. ${summary}`);
    } catch (error) {
        const skipped = skipRequested.has(episode.number);
        record.status = stopRequested ? 'cancelled' : (skipped ? 'skipped' : 'failed');
        record.reason = skipped ? 'Skipped by user' : error.message;
        record.completedAt = now();
        if (/Encryption variables|CSRF token|sources request|no downloadable sources|No download links/i.test(error.message)) {
            record.failureCode = 'site_changed';
        }
        if (record.hostTabId) chrome.tabs.remove(record.hostTabId).catch(() => {});
        if (record.redirectTabId && record.redirectTabId !== record.hostTabId) {
            chrome.tabs.remove(record.redirectTabId).catch(() => {});
        }
        await saveJob(job);
    } finally {
        skipRequested.delete(episode.number);
        if (episodeTab?.id) chrome.tabs.remove(episodeTab.id).catch(() => {});
    }
}

async function runJob() {
    if (running) return;
    running = true;
    stopRequested = false;
    pauseRequested = false;
    startKeepAlive();
    try {
        const job = await getJob();
        if (!job) return;
        // Download events may have happened while this worker was stopped.
        for (const record of job.results.filter(item => item.status === 'downloading' && item.downloadId)) {
            const [download] = await chrome.downloads.search({id:record.downloadId}).catch(() => []);
            if (download) await applyDownloadState(job, record, download);
        }
        if (!['queued', 'running', 'pausing', 'stopping'].includes(job.status)) return;
        if (job.status === 'pausing') {
            job.status = 'paused';
            job.currentEpisode = null;
            await saveJob(job);
            return;
        }
        if (job.status === 'stopping') {
            job.status = 'cancelled';
            job.queueFinished = true;
            job.finishedAt = now();
            await saveJob(job);
            return;
        }
        if (job.status === 'running') {
            // Recover after a service-worker restart. Downloads already handed
            // to Chrome remain tracked; transient extraction/host steps retry.
            const transient = job.results.filter(item =>
                [
                    'extracting',
                    'opening_host',
                    'preparing_download',
                    'waiting_for_download',
                    'waiting_for_verification',
                    'waiting_for_redirect'
                ].includes(item.status)
            );
            for (const item of transient) {
                if (item.episodeTabId) chrome.tabs.remove(item.episodeTabId).catch(() => {});
                if (item.hostTabId) chrome.tabs.remove(item.hostTabId).catch(() => {});
                if (item.redirectTabId && item.redirectTabId !== item.hostTabId) {
                    chrome.tabs.remove(item.redirectTabId).catch(() => {});
                }
            }
            job.results = job.results.filter(item => !transient.includes(item));
            const processed = new Set(job.results.map(item => item.episode));
            const next = job.episodes.findIndex(item => !processed.has(item.number));
            job.nextIndex = next === -1 ? job.episodes.length : next;
        }
        job.status = 'running';
        await saveJob(job);

        // L1: up to `concurrency` episodes are processed at the same time.
        // job.nextIndex counts episodes handed to a worker, so everything from
        // nextIndex on is still pending (queue editing, pause, stop).
        const concurrency = Math.min(2, Math.max(1, Number(job.options?.concurrency) || 1));
        let firstFailure = null;
        job.currentEpisodes = [];
        const setCurrent = numbers => {
            job.currentEpisodes = numbers;
            job.currentEpisode = numbers[0] ?? null;
        };
        const worker = async (slot) => {
            // Stagger the second worker so both don't hit WitAnime at once.
            if (slot > 0) await new Promise(resolve => setTimeout(resolve, 3000));
            while (!stopRequested && !pauseRequested && !firstFailure && job.nextIndex < job.episodes.length) {
                const episode = job.episodes[job.nextIndex++];
                setCurrent([...job.currentEpisodes, episode.number]);
                await saveJob(job);
                await processEpisode(job, episode);
                setCurrent(job.currentEpisodes.filter(number => number !== episode.number));
                await saveJob(job);
                // A page/selector change usually breaks every episode in exactly
                // the same way. Do not burn through the full season after the
                // first failure; pause with the remaining episodes untouched so
                // the user can see the real error and retry after it is fixed.
                const latest = [...job.results].reverse().find(item => item.episode === episode.number);
                if (latest?.status === 'failed' && !firstFailure) firstFailure = latest;
            }
        };
        await Promise.all(Array.from({ length: concurrency }, (_, slot) => worker(slot)));
        setCurrent([]);

        if (pauseRequested && !stopRequested) {
            job.status = 'paused';
            job.queueFinished = false;
            await saveJob(job);
            await archiveJob(job);
            return;
        }
        {
            const latest = firstFailure;
            if (latest && !stopRequested) {
                job.status = 'failed';
                job.currentEpisode = null;
                job.queueFinished = false;
                job.abortReason = `Queue paused after episode ${latest.episode}: ${latest.reason}`;
                await saveJob(job);
                await archiveJob(job);
                if (typeof scheduleAutoRetry === 'function') await scheduleAutoRetry(job).catch(() => {});
                await chrome.notifications.create(`autodownloader-paused-${job.id}`, {
                    type: 'basic',
                    iconUrl: '/assets/icons/icon128.png',
                    title: latest.failureCode === 'site_changed'
                        ? 'WitAnime compatibility issue detected'
                        : 'Auto Downloader paused',
                    message: job.abortReason
                });
                return;
            }
        }

        job.queueFinished = true;
        job.currentEpisode = null;
        if (stopRequested) {
            job.status = 'cancelled';
            const recordedEpisodes = new Set(job.results.map(item => item.episode));
            for (let i = job.nextIndex; i < job.episodes.length; i++) {
                if (recordedEpisodes.has(job.episodes[i].number)) continue;
                job.results.push({
                    episode: job.episodes[i].number,
                    status: 'cancelled',
                    reason: 'Stopped by user'
                });
            }
            job.nextIndex = job.episodes.length;
        }
        await saveJob(job);
        await finishJobIfSettled(job);
    } finally {
        running = false;
        stopKeepAlive();
    }
}

// Restart every episode of the last job that did not finish. Returns the new
// job, or null when there is nothing to retry. `autoRetried` marks a retry
// started by the 30-minute timer, so it never schedules another one.
async function retryUnfinished({ autoRetried = false } = {}) {
    const oldJob = await getJob();
    if (jobIsBusy(oldJob)) throw new Error('Wait for the current queue to finish or stop it before retrying');
    const completedNumbers = new Set((oldJob?.results || [])
        .filter(item => ['completed', 'external_handoff', 'skipped'].includes(item.status))
        .map(item => item.episode));
    const retryEpisodes = oldJob?.episodes.filter(item => !completedNumbers.has(item.number)) || [];
    if (!oldJob || !retryEpisodes.length) return null;
    return startDownloadJob({ sourceTabId: oldJob.sourceTabId, episodes: retryEpisodes, options: oldJob.options,
        title: oldJob.title, autoRetried: autoRetried || oldJob.autoRetried });
}

let jobStartLock=Promise.resolve();
function hasActiveDownloads(job) {
    return Boolean(job?.results?.some(record => record.status === 'downloading'));
}
function jobIsBusy(job) {
    return running || Boolean(job && (['queued','running','pausing','paused','stopping'].includes(job.status)
        || hasActiveDownloads(job)));
}
function startDownloadJob(request) {
    const task=jobStartLock.then(async () => {
        if(jobIsBusy(await getJob())) throw new Error('A download job is already running; wait for its downloads or stop it first');
        validateEpisodeSelection(request.episodes);
        const job={id:crypto.randomUUID(),status:'queued',sourceTabId:request.sourceTabId,episodes:request.episodes,options:request.options,
            title:String(request.title || '').slice(0,150), autoRetried:Boolean(request.autoRetried),
            nextIndex:0,currentEpisode:null,queueFinished:false,abortReason:null,finishedAt:null,results:[],createdAt:now(),updatedAt:now()};
        activeJob=job;await saveJob(job);runJob();return job;
    });
    jobStartLock=task.catch(() => {});return task;
}
chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
    (async () => {
        if (message.type === 'EDIT_QUEUE') {
            const job=await getJob();
            if(!job || running) throw new Error('Wait until the queue is paused');
            job.episodes=editPendingEpisodes(job,message.numbers);
            await saveJob(job);sendResponse({ok:true,job});return;
        }
        if (message.type === 'QUICK_DOWNLOAD') {
            sendResponse(await quickDownload(message, sender.tab?.id));
            return;
        }
        if (message.type === 'EPISODE_DOWNLOADS') {
            // Episode numbers of one anime that finished downloading (or went to
            // IDM), from the current job, job history and the library.
            const slug = String(message.slug || '');
            const stored = await chrome.storage.local.get([STORAGE_KEY, HISTORY_KEY, 'animeOrbitWatchlist']);
            const numbers = new Set();
            for (const job of [stored[STORAGE_KEY], ...(stored[HISTORY_KEY] || [])].filter(Boolean)) {
                for (const record of job.results || []) {
                    if (['completed', 'external_handoff'].includes(record.status) && slugFromEpisodeUrl(record.episodeUrl) === slug) numbers.add(record.episode);
                }
            }
            const item = (stored.animeOrbitWatchlist || []).find(entry => entry.url === animeUrlFor(slug));
            (item?.downloadedEpisodes || []).forEach(number => numbers.add(number));
            sendResponse({ ok: true, episodes: [...numbers].sort((a, b) => a - b) });
            return;
        }
        if (message.type === 'WAITING_REMOVE') {
            await removeWaiting(message.index, message.queuedAt);
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'HOST_CLAIM') {
            // File-host scripts always act in tabs a queued episode is waiting
            // on (including child tabs a redirect opened). In tabs the user
            // opened themselves they act only when "hostAutoClick" is on.
            const tabId = sender.tab?.id;
            const queued = Boolean(tabId && pendingDownloadTabs.has(tabId));
            const everywhere = !queued && typeof orbitSettings === 'function'
                && (await orbitSettings().catch(() => null))?.hostAutoClick === true;
            sendResponse({ ok: queued || everywhere });
            return;
        }
        if (message.type === 'WAITING_START') {
            await startNextWaiting({ ignoreWindow: true });
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'START_JOB') {
            const job=await startDownloadJob(message);
            sendResponse({ ok: true, job });
            return;
        }
        if (message.type === 'HOST_STATUS') {
            const job = await getJob();
            const tabId = sender.tab?.id;
            const record = job?.results.find(item =>
                item.hostTabId === tabId
                && !['completed', 'failed', 'cancelled', 'skipped', 'external_handoff'].includes(item.status)
            ) || job?.results.find(item =>
                pendingDownloadTabs.get(tabId)?.tabIds.has(item.hostTabId)
                && (job.currentEpisodes || [job.currentEpisode]).includes(item.episode)
                && ['waiting_for_download', 'waiting_for_redirect', 'waiting_for_verification'].includes(item.status)
            );
            if (record) {
                if (tabId && tabId !== record.hostTabId) record.redirectTabId = tabId;
                const pending = tabId ? pendingDownloadTabs.get(tabId) : null;
                const alreadyAsked = record.status === 'waiting_for_verification';
                const solved = message.status === 'verification_solved';
                if (solved) {
                    // Only leave the verification state the watcher put us in.
                    if (alreadyAsked) record.status = 'waiting_for_download';
                    pending?.extendTimeout(hostTimeout(pending.host));
                } else {
                    record.status = message.status || record.status;
                }
                record.hostMessage = message.message || null;
                await saveJob(job);

                if (message.status === 'waiting_for_verification') {
                    // Never let the queue give up while the user is solving it.
                    pending?.extendTimeout(VERIFICATION_TIMEOUT_MS);
                    await rememberCaptchaHost(record.actualHost);
                }
                if (message.status === 'waiting_for_verification' && tabId && !alreadyAsked) {
                    await chrome.tabs.update(tabId, { active: true }).catch(() => {});
                    if (sender.tab?.windowId) {
                        await chrome.windows.update(sender.tab.windowId, { focused: true }).catch(() => {});
                    }
                    await chrome.notifications.create(`verification-${job.id}-${record.episode}`, {
                        type: 'basic',
                        iconUrl: '/assets/icons/icon128.png',
                        title: `Episode ${record.episode} needs a quick check`,
                        message: message.message
                            || 'Solve the "I\'m not a robot" check. The extension will handle the rest automatically.',
                        priority: 2
                    });
                }
                if (solved) chrome.notifications.clear(`verification-${job.id}-${record.episode}`).catch(() => {});
            }
            sendResponse({ ok: Boolean(record) });
            return;
        }
        if (message.type === 'HOST_DOWNLOAD_TRIGGERED') {
            const job = await getJob();
            const tabId = sender.tab?.id;
            let pending = tabId ? pendingDownloadTabs.get(tabId) : null;
            const accepted = Boolean(
                pending?.allowExternal
                && job?.options?.downloadManager === 'external'
                && (!message.host || message.host === pending.host)
            );
            if (accepted) {
                pending.resolve({
                    id: null,
                    filename: null,
                    external: true,
                    host: pending.host,
                    url: sender.tab?.url || null
                });
            }
            sendResponse({ ok: accepted });
            return;
        }
        if (message.type === 'PAUSE_JOB') {
            const job = await getJob();
            if (!job || !['queued', 'running'].includes(job.status)) {
                sendResponse({ ok: false, error: 'No running job to pause' });
                return;
            }
            pauseRequested = true;
            job.status = 'pausing';
            await saveJob(job);
            sendResponse({ ok: true, job });
            return;
        }
        if (message.type === 'RESUME_JOB') {
            const job = await getJob();
            if (!job || job.status !== 'paused') {
                sendResponse({ ok: false, error: 'No paused job to resume' });
                return;
            }
            job.status = 'queued';
            job.abortReason = null;
            await saveJob(job);
            runJob();
            sendResponse({ ok: true, job });
            return;
        }
        if (message.type === 'SKIP_CURRENT') {
            const job = await getJob();
            if (!job?.currentEpisode || !['running', 'pausing'].includes(job.status)) {
                sendResponse({ ok: false, error: 'No active episode to skip' });
                return;
            }
            // With two downloads at once, skip the one asked for (or the oldest).
            const target = Number.isInteger(message.episode) && (job.currentEpisodes || []).includes(message.episode)
                ? message.episode : (job.currentEpisodes?.[0] ?? job.currentEpisode);
            skipRequested.add(target);
            const skipError = new Error('Skipped by user');
            for (const waiter of [...cancellationWaiters]) if (waiter.episode === target || waiter.episode === null) waiter.reject(skipError);
            for (const pending of new Set(pendingDownloadTabs.values())) if (pending.episode === target) pending.reject(skipError);
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'STOP_JOB') {
            stopRequested = true;
            const cancellationError = new Error('Stopped by user');
            for (const { reject } of [...cancellationWaiters]) {
                reject(cancellationError);
            }
            for (const pending of new Set(pendingDownloadTabs.values())) {
                pending.reject(cancellationError);
            }
            const job = await getJob();
            if (job) {
                const terminalStates = new Set([
                    'completed',
                    'failed',
                    'cancelled',
                    'skipped',
                    'manual_action_required',
                    'external_handoff'
                ]);
                for (const record of job.results) {
                    if (terminalStates.has(record.status)) continue;
                    if (record.episodeTabId) chrome.tabs.remove(record.episodeTabId).catch(() => {});
                    if (record.hostTabId) chrome.tabs.remove(record.hostTabId).catch(() => {});
                    if (record.redirectTabId && record.redirectTabId !== record.hostTabId) {
                        chrome.tabs.remove(record.redirectTabId).catch(() => {});
                    }
                    if (record.finalHostTabId && record.finalHostTabId !== record.hostTabId) {
                        chrome.tabs.remove(record.finalHostTabId).catch(() => {});
                    }
                    for (const tabId of record.relatedHostTabIds || []) {
                        chrome.tabs.remove(tabId).catch(() => {});
                    }
                    record.status = 'cancelled';
                    record.reason = 'Stopped by user';
                    record.completedAt = now();
                    if (record.downloadId) chrome.downloads.cancel(record.downloadId).catch(() => {});
                }

                const recordedEpisodes = new Set(job.results.map(item => item.episode));
                for (const episode of job.episodes) {
                    if (!recordedEpisodes.has(episode.number)) {
                        job.results.push({
                            episode: episode.number,
                            status: 'cancelled',
                            reason: 'Stopped by user',
                            completedAt: now()
                        });
                    }
                }

                job.nextIndex = job.episodes.length;
                job.currentEpisode = null;
                job.queueFinished = true;
                job.status = 'cancelled';
                job.finishedAt = now();
                await saveJob(job);
                await archiveJob(job);
            }
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'GET_JOB') {
            sendResponse({ ok: true, job: await getJob() });
            return;
        }
        if (message.type === 'GET_HISTORY') {
            const stored = await chrome.storage.local.get(HISTORY_KEY);
            sendResponse({ ok: true, history: stored[HISTORY_KEY] || [] });
            return;
        }
        if (message.type === 'CLEAR_HISTORY') {
            await chrome.storage.local.remove(HISTORY_KEY);
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'CLEAR_JOB') {
            const job = await getJob();
            if (job && (running || hasActiveDownloads(job) || ['queued', 'running', 'pausing', 'stopping'].includes(job.status))) {
                sendResponse({ ok: false, error: 'Stop the active job before clearing it' });
                return;
            }
            activeJob = null;
            await chrome.storage.local.remove(STORAGE_KEY);
            await chrome.action.setBadgeText({ text: '' });
            if (typeof updateUnwatchedBadge === 'function') updateUnwatchedBadge().catch(() => {});
            sendResponse({ ok: true });
            return;
        }
        if (message.type === 'RETRY_FAILED') {
            const job = await retryUnfinished();
            sendResponse(job ? { ok: true, job } : { ok: false, error: 'No failed episodes to retry' });
        }
    })().catch(error => sendResponse({ ok: false, error: error.message }));
    return true;
});

chrome.runtime.onStartup.addListener(() => runJob().catch(console.error));
// onStartup fires for browser startup, not every MV3 worker restart. An
// alarm also recovers a persisted queue after the worker is suspended.
chrome.alarms?.create('orbit-download-recovery', {periodInMinutes:1});
chrome.alarms?.onAlarm.addListener(alarm => {
    if (alarm.name === 'orbit-download-recovery') runJob().catch(console.error);
});
importScripts('../shared/witanime-schedule.js', '../shared/tracker-schedule.js', '../shared/tracker-progress.js', '../shared/orbit-library.js', 'tracker-background.js', 'orbit-features.js');
