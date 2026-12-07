// Browser-level features: first-run setup, context menu, keyboard shortcuts,
// toolbar badge, automatic retry and weekly summary. Loaded last by
// background.js, so the queue (background.js) and library
// (tracker-background.js) functions are available here.


function orbitNotify(title, message) {
    return chrome.notifications.create(`orbit-info-${Date.now()}`, {
        type: 'basic', iconUrl: '/assets/icons/icon128.png', title, message
    }).catch(() => {});
}

// Parses /watch/<slug>/<n>, /watch/movie/<slug>, /movie/<slug>, /anime/<slug>.
function parseSitePage(value) {
    try {
        const url = new URL(value);
        const origin = siteOrigin();
        if (url.origin !== origin) return null;
        const parts = url.pathname.split('/').filter(Boolean);
        if (parts[0] === 'watch' && parts[1] === 'movie' && parts[2]) {
            return { kind: 'movie', slug: parts[2], number: 1, episodeUrl: `${origin}/watch/movie/${parts[2]}` };
        }
        if (parts[0] === 'movie' && parts[1]) {
            return { kind: 'movie', slug: parts[1], number: 1, episodeUrl: `${origin}/watch/movie/${parts[1]}` };
        }
        if (parts[0] === 'watch' && parts[1] && /^\d+$/.test(parts[2] || '')) {
            const number = Number(parts[2]);
            return { kind: 'episode', slug: parts[1], number, episodeUrl: `${origin}/watch/${parts[1]}/${number}`, animeUrl: `${origin}/anime/${parts[1]}` };
        }
        if (parts[0] === 'anime' && parts[1]) return { kind: 'anime', slug: parts[1], animeUrl: `${origin}/anime/${parts[1]}` };
    } catch {}
    return null;
}

async function libraryTitle(slug) {
    const item = (await watchlist()).find(entry => entry.url === animeUrlFor(slug));
    return item?.title || titleFromSlug(slug);
}

// Download one episode/movie from a URL and report the outcome by notification.
async function downloadFromUrl(pageUrl, tabId) {
    const page = parseSitePage(pageUrl);
    if (!page || page.kind === 'anime') throw new Error('Open or right-click an episode to download it');
    const title = await libraryTitle(page.slug);
    const label = page.kind === 'movie' ? title : `${title} · episode ${page.number}`;
    const request = { episodes: [{ number: page.number, url: page.episodeUrl }], title };
    let result = await quickDownload(request, tabId);
    let again = false;
    if (result.duplicates) { result = await quickDownload({ ...request, force: true }, tabId); again = true; }
    if (!result.ok) throw new Error(result.error || 'Could not start the download');
    const at = result.startsAt ? new Date(result.startsAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : null;
    await orbitNotify(result.waiting ? (at ? `Scheduled for ${at}` : 'Added to the waiting list') : 'Download started',
        `${label}${again ? ' (downloaded before)' : ''}${result.waiting && !at ? ` · position ${result.position}` : ''}${at ? ' · your download window' : ''}`);
}

async function followFromPage(pageUrl) {
    const page = parseSitePage(pageUrl);
    if (!page?.animeUrl) throw new Error('Open or right-click an anime to follow it');
    const { item, already } = await followFromUrl(page.animeUrl);
    await orbitNotify(already ? 'Already following' : 'Following', already
        ? `${item.title} is already in your library.`
        : `${item.title}. New episodes will trigger notifications.`);
}

// ---- S1 First-run setup · S2 context menu --------------------------------
chrome.runtime.onInstalled.addListener(async details => {
    if (details.reason === 'install') {
        const { animeOrbitSetupDone } = await chrome.storage.local.get('animeOrbitSetupDone');
        if (!animeOrbitSetupDone) chrome.tabs.create({ url: chrome.runtime.getURL('src/pages/welcome.html') });
    }
    createContextMenus();
});

function createContextMenus() {
    const origin = siteOrigin();
    chrome.contextMenus.removeAll(() => {
        const episodes = [`${origin}/watch/*/*`, `${origin}/movie/*`];
        const anime = [`${origin}/anime/*`];
        chrome.contextMenus.create({ id: 'orbit-download-link', title: 'Download with Anime Orbit', contexts: ['link'], targetUrlPatterns: episodes });
        chrome.contextMenus.create({ id: 'orbit-follow-link', title: 'Follow with Anime Orbit', contexts: ['link'], targetUrlPatterns: anime });
        chrome.contextMenus.create({ id: 'orbit-download-page', title: 'Download this episode with Anime Orbit', contexts: ['page'], documentUrlPatterns: episodes });
        chrome.contextMenus.create({ id: 'orbit-follow-page', title: 'Follow this anime with Anime Orbit', contexts: ['page'], documentUrlPatterns: [...anime, `${origin}/watch/*/*`] });
    });
}

// ---- S3 Keyboard shortcuts -----------------------------------------------
// Defaults: Alt+Shift+D download, Alt+Shift+W watched, Alt+Shift+N next.
// Change them at chrome://extensions/shortcuts.
async function markWatchedFromUrl(pageUrl) {
    const page = parseSitePage(pageUrl);
    if (page?.kind !== 'episode') throw new Error('Open an episode page to mark it watched');
    const item = await markEpisodeByUrl(page.animeUrl, page.number, true);
    if (!item) throw new Error(`Follow ${titleFromSlug(page.slug)} first to track what you watch`);
    await orbitNotify('Marked watched', `${item.title} · episode ${page.number}`);
}

async function openNextFromUrl(tab) {
    const page = parseSitePage(tab.url);
    if (!page || page.kind === 'movie') throw new Error('Open an anime or episode page first');
    const item = (await watchlist()).find(entry => entry.url === page.animeUrl);
    let next;
    if (page.kind === 'episode') {
        next = page.number + 1;
        if (item && !item.knownEpisodes.includes(next)) throw new Error(`Episode ${page.number} is the latest one`);
    } else {
        next = item ? animeProgress(item).next : 1;
        if (next === null) throw new Error(`You're up to date with ${item.title}`);
    }
    await chrome.tabs.update(tab.id, { url: watchUrlFor(page.slug, next) });
}

chrome.commands.onCommand.addListener(async (command, tab) => {
    if (!tab) [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (!tab?.url) return;
    const actions = {
        'download-episode': () => downloadFromUrl(tab.url, tab.id),
        'mark-watched': () => markWatchedFromUrl(tab.url),
        'next-episode': () => openNextFromUrl(tab)
    };
    actions[command]?.().catch(error => orbitNotify('Anime Orbit', error.message));
});

// ---- S8 Unwatched count on the toolbar icon --------------------------------
function unwatchedTotal(list) {
    return list.filter(item => !item.paused && !item.archived && !['Dropped', 'Completed'].includes(item.watchStatus))
        .reduce((sum, item) => { const info = animeProgress(item); return sum + info.total - info.count; }, 0);
}
async function updateUnwatchedBadge() {
    const job = await getJob();
    const failed = job?.results?.some(result => result.status === 'failed');
    // Download progress and failures keep priority on the badge.
    if (jobIsBusy(job) || failed) return;
    const settings = await orbitSettings();
    const count = settings.badge ? unwatchedTotal(await watchlist()) : 0;
    await chrome.action.setBadgeBackgroundColor({ color: '#7044ef' });
    await chrome.action.setBadgeText({ text: count ? (count > 999 ? '999+' : String(count)) : '' });
    await chrome.action.setTitle({ title: count ? `Anime Orbit · ${count} unwatched episode${count === 1 ? '' : 's'}` : 'Anime Orbit' });
}
let badgeTimer = null;
chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== 'local' || !(changes.animeOrbitWatchlist || changes.animeOrbitSettings)) return;
    clearTimeout(badgeTimer);
    badgeTimer = setTimeout(() => updateUnwatchedBadge().catch(() => {}), 500);
});
chrome.runtime.onStartup.addListener(() => updateUnwatchedBadge().catch(() => {}));
updateUnwatchedBadge().catch(() => {});

// ---- S10 Automatic retry -------------------------------------------------
const AUTO_RETRY_ALARM = 'orbit-auto-retry';
const AUTO_RETRY_MINUTES = 30;
async function scheduleAutoRetry(job) {
    if (job.autoRetried || job.status === 'cancelled' || !(await orbitSettings()).autoRetry) return;
    await chrome.storage.local.set({ animeOrbitAutoRetry: { jobId: job.id, at: Date.now() + AUTO_RETRY_MINUTES * 60000 } });
    chrome.alarms.create(AUTO_RETRY_ALARM, { delayInMinutes: AUTO_RETRY_MINUTES });
}
async function runAutoRetry() {
    const { animeOrbitAutoRetry: plan } = await chrome.storage.local.get('animeOrbitAutoRetry');
    await chrome.storage.local.remove('animeOrbitAutoRetry');
    const job = await getJob();
    // Only retry the job the timer was set for, and never over a running queue.
    if (!plan || job?.id !== plan.jobId || jobIsBusy(job) || !(await orbitSettings()).autoRetry) return;
    const retry = await retryUnfinished({ autoRetried: true });
    if (retry) await orbitNotify('Retrying failed downloads',
        `${retry.title || 'Episodes'}: trying ${retry.episodes.length} episode${retry.episodes.length === 1 ? '' : 's'} again.`);
}
chrome.alarms.onAlarm.addListener(alarm => {
    if (alarm.name === AUTO_RETRY_ALARM) runAutoRetry().catch(error => orbitNotify('Automatic retry failed', error.message));
});

// ---- M1 Site address + compatibility check ---------------------------------
const SITE_SCRIPT_IDS = ['orbit-site-pages', 'orbit-site-schedule'];

// The same WitAnime scripts the manifest declares for witanime.site, for
// another address.
function siteScriptsFor(origin) {
    return [
        { id: 'orbit-site-pages', matches: [`${origin}/anime/*`, `${origin}/watch/*`, `${origin}/movie/*`],
            js: ['src/shared/witanime-schedule.js', 'src/content/witanime/witanime-page.js'], runAt: 'document_idle', persistAcrossSessions: true },
        { id: 'orbit-site-schedule', matches: [`${origin}/schedule*`],
            js: ['src/shared/witanime-schedule.js', 'src/content/witanime/schedule-content.js', 'src/content/witanime/schedule-follow.js'], runAt: 'document_idle', persistAcrossSessions: true }
    ];
}

// The manifest only covers witanime.site; another address gets the same
// WitAnime scripts registered at runtime. Does nothing when the registration
// already matches. Calls run one after another, so two never race.
// [origin] may be a function, resolved when the call's turn comes.
let siteScriptsQueue = Promise.resolve();
function registerSiteScripts(origin) {
    const run = async () => {
        if (typeof origin === 'function') origin = await origin();
        const wanted = origin === DEFAULT_SITE_ORIGIN ? [] : siteScriptsFor(origin);
        const existing = await chrome.scripting.getRegisteredContentScripts({ ids: SITE_SCRIPT_IDS }).catch(() => []);
        const same = existing.length === wanted.length && wanted.every(script => {
            const found = existing.find(entry => entry.id === script.id);
            return found && JSON.stringify(found.matches) === JSON.stringify(script.matches)
                && JSON.stringify(found.js) === JSON.stringify(script.js);
        });
        if (same) return false;
        if (existing.length) await chrome.scripting.unregisterContentScripts({ ids: existing.map(script => script.id) });
        if (wanted.length) await chrome.scripting.registerContentScripts(wanted);
        return true;
    };
    const result = siteScriptsQueue.then(run, run);
    siteScriptsQueue = result.catch(() => {});
    return result;
}

// Registered scripts can go missing (an update, a reinstall, a profile copy),
// so rebuild them from the saved address whenever the worker starts.
// The saved address is read when the call's turn comes, so a sync queued
// before an address change can never undo it.
function syncSiteScripts() {
    return registerSiteScripts(async () => {
        const stored = (await chrome.storage.local.get(SITE_ORIGIN_KEY))[SITE_ORIGIN_KEY];
        try { return stored ? normalizeSiteOrigin(stored) : DEFAULT_SITE_ORIGIN; } catch { return DEFAULT_SITE_ORIGIN; }
    });
}
syncSiteScripts().catch(error => console.warn('Could not register WitAnime page scripts', error));

// Registered scripts only reach pages loaded afterwards; give WitAnime tabs
// that are already open at the new address the same scripts now.
async function injectIntoOpenSiteTabs(origin) {
    if (origin === DEFAULT_SITE_ORIGIN) return; // the manifest scripts are already there
    for (const script of siteScriptsFor(origin)) {
        const tabs = await chrome.tabs.query({ url: script.matches }).catch(() => []);
        for (const tab of tabs) {
            await chrome.scripting.executeScript({ target: { tabId: tab.id }, files: script.js }).catch(() => {});
        }
    }
}

// Rewrite saved library/download URLs from the old address to the new one.
async function migrateSiteUrls(oldOrigin, newOrigin) {
    const keys = ['animeOrbitWatchlist', 'autoDownloaderJob', 'autoDownloaderHistory', 'autoDownloaderWaiting', 'animeOrbitWitAnimeSchedule', 'animeOrbitRemoved'];
    const stored = await chrome.storage.local.get(keys);
    const updates = {};
    for (const key of keys) {
        if (stored[key] == null) continue;
        updates[key] = JSON.parse(JSON.stringify(stored[key]).split(`${oldOrigin}/`).join(`${newOrigin}/`));
    }
    await chrome.storage.local.set(updates);
    activeJob = null; // background.js re-reads the migrated job
}

async function setSiteOrigin(value, migrate) {
    const origin = normalizeSiteOrigin(value);
    const previous = siteOrigin();
    if (origin === previous) return { ok: true, origin, changed: false };
    if (jobIsBusy(await getJob())) throw new Error('Wait for the current downloads to finish before changing the address');
    if (!(await chrome.permissions.contains({ origins: [`${origin}/*`] }))) throw new Error(`Anime Orbit needs permission to access ${origin}`);
    try {
        await registerSiteScripts(origin);
        if (migrate) await migrateSiteUrls(previous, origin);
        currentSiteOrigin = origin;
        if (origin === DEFAULT_SITE_ORIGIN) await chrome.storage.local.remove(SITE_ORIGIN_KEY);
        else await chrome.storage.local.set({ [SITE_ORIGIN_KEY]: origin });
    } catch (error) {
        // Put the scripts back on the address still in use.
        await syncSiteScripts().catch(() => {});
        throw error;
    }
    // The weekly schedule belongs to the old address; fetch it again.
    await chrome.storage.local.remove('animeOrbitWitAnimeSchedule');
    createContextMenus();
    await injectIntoOpenSiteTabs(origin);
    return { ok: true, origin, changed: true };
}

// Re-runs the checks that keep downloads working: homepage → anime page →
// episode page → live download links → schedule.
async function runCompatibilityCheck() {
    const origin = siteOrigin();
    const results = [];
    const add = (name, ok, detail) => results.push({ name, ok, detail });
    const get = async path => {
        const response = await fetch(new URL(path, origin), { credentials: 'include', signal: AbortSignal.timeout(20000) });
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        return response.text();
    };
    let animeUrl = null, episodeUrl = null;
    try {
        const html = await get('/');
        const links = [...new Set([...html.matchAll(/href=["']([^"']*\/anime\/[^"'/?#]+)["']/g)]
            .map(match => { try { return new URL(match[1].replace(/&amp;/g, '&'), origin).href; } catch { return null; } })
            .filter(url => url && isSiteUrl(url)))];
        animeUrl = links[0] || null;
        add('Homepage', links.length > 0, links.length ? `${links.length} anime links found` : 'No anime links found; the page layout changed');
    } catch (error) { add('Homepage', false, `Could not open ${origin} (${error.message})`); }

    if (animeUrl) {
        try {
            const episodes = episodeLinks(await get(animeUrl), animeUrl);
            episodeUrl = episodes.at(-1)?.[1] || null;
            add('Anime page', episodes.length > 0, episodes.length
                ? `${episodes.length} episodes listed on ${titleFromSlug(animeUrl.split('/').pop())}`
                : 'No episode links found; the episode list changed');
        } catch (error) { add('Anime page', false, error.message); }
    }

    if (episodeUrl) {
        try {
            const html = await get(episodeUrl);
            const token = /<meta\s+name=["']csrf-token["']/i.test(html);
            const player = /x-data=["']watchPlayer\(/.test(html);
            add('Episode page', token && player, `${token ? 'security token ✓' : 'security token missing'} · ${player ? 'video player ✓' : 'video player changed'}`);
        } catch (error) { add('Episode page', false, error.message); }

        let tab = null;
        try {
            tab = await chrome.tabs.create({ url: episodeUrl, active: false });
            await waitForTabComplete(tab.id, 45000);
            const extracted = await extractEpisode(tab.id);
            const hosts = [...new Set(extracted.downloads.map(item => item.host))];
            const supported = hosts.filter(host => hostIsAutomatic(host) || HOST_ADAPTERS[host]?.manual);
            add('Download links', extracted.downloads.length > 0, `${extracted.downloads.length} links in ${[...new Set(extracted.downloads.map(item => item.quality))].join(', ')}`);
            add('Supported hosts', supported.length > 0, `${supported.map(hostDisplayName).join(', ') || 'none'}`
                + (hosts.length > supported.length ? ` · not supported: ${hosts.filter(host => !supported.includes(host)).join(', ')}` : ''));
        } catch (error) {
            add('Download links', false, error.message);
        } finally {
            if (tab) chrome.tabs.remove(tab.id).catch(() => {});
        }
    }

    try {
        const entries = parseWitAnimeSchedule(await get('/schedule'));
        add('Release schedule', true, `${Object.keys(entries).length} anime on the weekly schedule`);
    } catch (error) {
        add('Release schedule', false, `${error.message}. Opening the schedule page while signed in also works.`);
    }
    return results;
}

chrome.runtime.onMessage.addListener((message, sender, respond) => {
    // Only Anime Orbit's own pages (popup, settings), never a website.
    const fromExtensionPage = sender.id === chrome.runtime.id && (sender.url || '').startsWith(chrome.runtime.getURL(''));
    if (!['SITE_SET_ORIGIN', 'SITE_CHECK'].includes(message.type)) return;
    (async () => {
        if (!fromExtensionPage) throw new Error('Open Anime Orbit settings to do this');
        if (message.type === 'SITE_SET_ORIGIN') return setSiteOrigin(message.origin, Boolean(message.migrate));
        return { ok: true, origin: siteOrigin(), results: await runCompatibilityCheck() };
    })().then(respond).catch(error => respond({ ok: false, error: error.message }));
    return true;
});

// ---- M8 Optional cleanup of watched files ----------------------------------
// Finished browser downloads whose file still exists, for these episode URLs.
async function existingDownloadsFor(episodeUrls) {
    const stored = await chrome.storage.local.get(['autoDownloaderJob', 'autoDownloaderHistory']);
    const records = [stored.autoDownloaderJob, ...(stored.autoDownloaderHistory || [])].filter(Boolean).flatMap(job => job.results || []);
    const found = [];
    for (const url of new Set(episodeUrls)) {
        const record = records.find(r => r.episodeUrl === url && r.status === 'completed' && r.downloadId);
        if (!record) continue;
        const [item] = await chrome.downloads.search({ id: record.downloadId }).catch(() => []);
        if (item?.exists && item.state === 'complete') found.push({ id: item.id, filename: item.filename, episodeUrl: url });
    }
    return found;
}
async function offerCleanup(newlyWatched) {
    if (!(await orbitSettings()).cleanupOffer || !newlyWatched.length) return;
    const files = await existingDownloadsFor(newlyWatched.map(entry => entry.url));
    if (!files.length) return;
    await chrome.storage.local.set({ animeOrbitCleanupOffer: { ids: files.map(file => file.id), at: Date.now() } });
    const title = newlyWatched[0].title;
    await chrome.notifications.create('orbit-cleanup', {
        type: 'basic', iconUrl: '/assets/icons/icon128.png', requireInteraction: true,
        title: files.length === 1 ? 'Delete the watched episode?' : `Delete ${files.length} watched episodes?`,
        message: files.length === 1 ? `${title} · ${files[0].filename.split(/[\\/]/).pop()}` : `${title} and others: ${files.length} files you've already watched.`,
        buttons: [{ title: files.length === 1 ? 'Delete file' : `Delete ${files.length} files` }, { title: 'Keep' }]
    });
}
chrome.notifications.onButtonClicked.addListener(async (id, index) => {
    if (id !== 'orbit-cleanup') return;
    chrome.notifications.clear(id);
    const { animeOrbitCleanupOffer: offer } = await chrome.storage.local.get('animeOrbitCleanupOffer');
    await chrome.storage.local.remove('animeOrbitCleanupOffer');
    if (index !== 0 || !offer?.ids?.length) return;
    let deleted = 0;
    for (const downloadId of offer.ids) {
        try { await chrome.downloads.removeFile(downloadId); deleted++; } catch {}
    }
    await orbitNotify('Files deleted', `${deleted} of ${offer.ids.length} file${offer.ids.length === 1 ? '' : 's'} removed from your disk.`);
});
// Watch the library for episodes that just became watched.
chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== 'local' || !changes.animeOrbitWatchlist) return;
    const before = new Map((changes.animeOrbitWatchlist.oldValue || []).map(item => [item.id, new Set(item.watchedEpisodes || [])]));
    const newlyWatched = [];
    for (const item of changes.animeOrbitWatchlist.newValue || []) {
        const old = before.get(item.id);
        if (!old) continue;
        for (const number of item.watchedEpisodes || []) {
            if (!old.has(number)) newlyWatched.push({ title: item.title, url: `${item.url.replace('/anime/', '/watch/')}/${number}` });
        }
    }
    offerCleanup(newlyWatched).catch(() => {});
});

// ---- S12 Weekly summary ----------------------------------------------------
async function maybeSendWeeklySummary() {
    const settings = await orbitSettings();
    if (!settings.weeklySummary || orbitQuietNow(settings)) return;
    const stored = await chrome.storage.local.get(['animeOrbitLastSummary', 'animeOrbitInbox']);
    if (!weeklySummaryDue(stored.animeOrbitLastSummary)) return;
    const list = await watchlist();
    await chrome.storage.local.set({ animeOrbitLastSummary: Date.now() });
    if (!list.length) return;
    await chrome.notifications.create('orbit-summary', {
        type: 'basic', iconUrl: '/assets/icons/icon128.png', title: 'Your week in Anime Orbit',
        message: weeklySummaryText(list, stored.animeOrbitInbox || [])
    });
}
chrome.alarms.onAlarm.addListener(alarm => {
    if (alarm.name !== 'orbit-tracker') return;
    maybeSendWeeklySummary().catch(() => {});
    // M5: the waiting list starts by itself once the download window opens.
    startNextWaiting().catch(() => {});
});
chrome.notifications.onClicked.addListener(id => {
    if (id === 'orbit-summary') chrome.tabs.create({ url: chrome.runtime.getURL('src/popup/popup.html?dashboard=1') });
});

// ---- S11 Follow by URL (schedule page chips; later search and import) ------
// Not a TRACKER_* message: followFromUrl takes the tracker lock itself.
chrome.runtime.onMessage.addListener((message, sender, respond) => {
    if (message.type !== 'SITE_SEARCH') return;
    searchSite(message.query).then(results => respond({ ok: true, results }))
        .catch(error => respond({ ok: false, error: error.message }));
    return true;
});
chrome.runtime.onMessage.addListener((message, sender, respond) => {
    if (message.type !== 'FOLLOW_URL') return;
    followFromUrl(String(message.url || ''))
        .then(({ item, already }) => respond({ ok: true, already, title: item.title, id: item.id }))
        .catch(error => respond({ ok: false, error: error.message }));
    return true;
});

chrome.contextMenus.onClicked.addListener((info, tab) => {
    const target = info.linkUrl || info.pageUrl;
    const action = info.menuItemId.startsWith('orbit-download') ? downloadFromUrl(target, tab?.id) : followFromPage(target);
    action.catch(error => orbitNotify('Anime Orbit', error.message));
});
