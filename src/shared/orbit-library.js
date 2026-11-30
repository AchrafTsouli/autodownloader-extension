// Shared, deterministic library migrations and backup validation.
const ORBIT_STATUSES = ['Planning','Watching','On hold','Dropped','Completed','Rewatching'];
function migrateLibraryItem(item) {
    migrateEpisodeProgress(item);
    if (!ORBIT_STATUSES.includes(item.watchStatus)) item.watchStatus = 'Watching';
    if (!Array.isArray(item.tags)) item.tags = [];
    if (!Array.isArray(item.watchHistory)) item.watchHistory = [];
    if (!Array.isArray(item.rewatches)) item.rewatches = [];
    if (!item.episodeNotes || typeof item.episodeNotes !== 'object') item.episodeNotes = {};
    if (!item.episodeRatings || typeof item.episodeRatings !== 'object') item.episodeRatings = {};
    if (!Number.isInteger(item.episodeMinutes)) item.episodeMinutes = 24;
    if (!item.downloadedEpisodes || !Array.isArray(item.downloadedEpisodes)) item.downloadedEpisodes = [];
    if (!['instant','digest','muted'].includes(item.notificationMode)) item.notificationMode = 'instant';
    return item;
}
function recordWatchChanges(item, before, now = Date.now()) {
    migrateLibraryItem(item);
    const after = item.watchedEpisodes;
    for (const episode of new Set([...before,...after])) {
        if (before.includes(episode) !== after.includes(episode)) item.watchHistory.push({episode,watched:after.includes(episode),at:now});
    }
    item.watchHistory = item.watchHistory.slice(-2000);
    if (before.join(',') !== after.join(',')) item.lastWatchedAt = now;
}
function orbitQuietNow(settings, date = new Date()) {
    if (!settings.quietEnabled) return false;
    const hour = date.getHours();
    const start = settings.quietStart, end = settings.quietEnd;
    return start === end || (start < end ? hour >= start && hour < end : hour >= start || hour < end);
}
// M5 download window, e.g. 1 → 7 means "only download between 01:00 and 07:00".
function inDownloadWindow(settings, date = new Date()) {
    if (!settings.windowEnabled) return true;
    const hour = date.getHours(), start = settings.windowStart, end = settings.windowEnd;
    return start === end || (start < end ? hour >= start && hour < end : hour >= start || hour < end);
}
function nextWindowStart(settings, date = new Date()) {
    const next = new Date(date);
    next.setMinutes(0, 0, 0);
    next.setHours(settings.windowStart);
    if (next <= date) next.setDate(next.getDate() + 1);
    return next;
}
function validateOrbitSettings(value = {}) {
    if (!['dark','light'].includes(value.theme || 'dark') || !['comfortable','compact'].includes(value.density || 'comfortable')) throw new Error('Invalid appearance');
    const start = value.quietStart ?? 22, end = value.quietEnd ?? 8;
    if (![start,end].every(hour => Number.isInteger(hour) && hour >= 0 && hour <= 23)) throw new Error('Quiet hours must be from 0 to 23');
    const windowStart = value.windowStart ?? 1, windowEnd = value.windowEnd ?? 7;
    if (![windowStart,windowEnd].every(hour => Number.isInteger(hour) && hour >= 0 && hour <= 23)) throw new Error('Download window hours must be from 0 to 23');
    return {theme:value.theme || 'dark',density:value.density || 'comfortable',quietEnabled:!!value.quietEnabled,quietStart:start,quietEnd:end,spoilerSafe:!!value.spoilerSafe,
        // On by default: followed episodes are marked watched after you spend
        // most of an episode's length on its WitAnime page.
        autoWatch:value.autoWatch !== false,
        badge:value.badge !== false,            // unwatched count on the toolbar icon
        autoRetry:value.autoRetry !== false,    // retry failed episodes once after 30 min
        weeklySummary:value.weeklySummary !== false,
        windowEnabled:!!value.windowEnabled, windowStart, windowEnd,
        // On by default: file-host pages you open yourself (MediaFire, Mega,
        // Drive...) also start their download automatically, not only queue tabs.
        hostAutoClick:value.hostAutoClick !== false,
        cleanupOffer:!!value.cleanupOffer};      // M8: offer to delete files of watched episodes (off by default)
}
// Weekly summary: Sundays from 10:00 local time, at most once per week.
function weeklySummaryDue(lastAt, now = new Date()) {
    if (now.getDay() !== 0 || now.getHours() < 10) return false;
    return !lastAt || now.getTime() - lastAt >= 6 * 86400000;
}
function weeklySummaryText(list, inbox, now = Date.now()) {
    const weekAgo = now - 7 * 86400000;
    const released = inbox.filter(n => n.at >= weekAgo).reduce((sum, n) => sum + n.episodes.length, 0);
    const watched = list.reduce((sum, item) => sum + (item.watchHistory || []).filter(e => e.watched && e.at >= weekAgo).length, 0);
    const behind = list.filter(item => !item.paused && !item.archived && !['Dropped','Completed'].includes(item.watchStatus))
        .filter(item => { const info = animeProgress(item); return info.total > info.count; }).length;
    return `${released} new episode${released === 1 ? '' : 's'} this week · you watched ${watched} · ${behind ? `behind on ${behind} anime` : 'all caught up ✓'}`;
}
// ---- L2 Import from MyAnimeList / AniList ----------------------------------
const IMPORT_STATUS = {
    // MyAnimeList export (my_status) and AniList (MediaListStatus) → Anime Orbit
    'watching':'Watching', 'completed':'Completed', 'on-hold':'On hold', 'dropped':'Dropped', 'plan to watch':'Planning',
    'current':'Watching', 'paused':'On hold', 'planning':'Planning', 'repeating':'Rewatching'
};
function importStatus(value) { return IMPORT_STATUS[String(value || '').trim().toLowerCase()] || 'Watching'; }
function xmlText(block, tag) {
    const raw = block.match(new RegExp('<' + tag + '>([\\s\\S]*?)</' + tag + '>', 'i'))?.[1] ?? '';
    const cdata = raw.match(/^\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*$/);
    return (cdata ? cdata[1] : raw.replace(/&lt;/g,'<').replace(/&gt;/g,'>').replace(/&quot;/g,'"').replace(/&apos;/g,"'").replace(/&amp;/g,'&')).trim();
}
// MyAnimeList "Export list" XML (animelist_*.xml).
function parseMalExport(xml) {
    const entries = [];
    for (const block of String(xml).match(/<anime>[\s\S]*?<\/anime>/gi) || []) {
        const title = xmlText(block, 'series_title');
        if (!title) continue;
        entries.push({ title, status: importStatus(xmlText(block, 'my_status')),
            progress: Math.max(0, Number.parseInt(xmlText(block, 'my_watched_episodes'), 10) || 0),
            score: Math.min(10, Math.max(0, Number.parseInt(xmlText(block, 'my_score'), 10) || 0)), alternatives: [] });
    }
    if (!entries.length) throw new Error('No anime found. Choose the XML file from MyAnimeList → Export');
    return entries;
}
// Response of AniList's public MediaListCollection query.
function parseAniListResponse(data) {
    if (data?.errors?.length) throw new Error(data.errors[0].message || 'AniList returned an error');
    const lists = data?.data?.MediaListCollection?.lists || [];
    const entries = lists.flatMap(list => list.entries || []).map(entry => {
        const titles = entry.media?.title || {};
        return { title: titles.romaji || titles.english || '', status: importStatus(entry.status),
            progress: Math.max(0, Number(entry.progress) || 0), score: Math.min(10, Math.max(0, Math.round(Number(entry.score) || 0))),
            alternatives: [titles.english, titles.romaji].filter(Boolean) };
    }).filter(entry => entry.title);
    if (!entries.length) throw new Error('That AniList list is empty or private');
    return entries;
}
// 0..1 similarity of two titles (word overlap after normalising).
function normalizeTitle(value) {
    return String(value || '').toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '')
        .replace(/\b(the|tv|season|part|cour)\b/g, ' ').replace(/(\d+)(st|nd|rd|th)\b/g, '$1').replace(/[^a-z0-9]+/g, ' ').trim();
}
function titleMatchScore(a, b) {
    const x = normalizeTitle(a), y = normalizeTitle(b);
    if (!x || !y) return 0;
    if (x === y) return 1;
    const left = new Set(x.split(' ')), right = new Set(y.split(' '));
    const shared = [...left].filter(word => right.has(word)).length;
    return shared / new Set([...left, ...right]).size;
}
// Best WitAnime anime for an imported entry; confident when the score is high.
function rankImportMatches(entry, results) {
    const names = [entry.title, ...(entry.alternatives || [])];
    return results.filter(result => result.type !== 'Movie' || entry.progress <= 1)
        .map(result => ({ ...result, score: Math.max(...names.map(name => titleMatchScore(name, result.title))) }))
        .sort((a, b) => b.score - a.score);
}
function validateOrbitBackup(value) {
    if (value?.format !== 'anime-orbit' || value.schema !== 1 || !Array.isArray(value.list) || value.list.length > 2000) throw new Error('Unsupported Anime Orbit backup');
    const urls = new Set();
    const list = value.list.map(raw => {
        const url = new URL(raw.url);
        if (!isSiteUrl(url.href) || !/^\/anime\/[^/]+\/?$/.test(url.pathname)) throw new Error('Backup contains an invalid anime URL');
        const canonical = url.origin + url.pathname.replace(/\/$/,'');
        if (urls.has(canonical)) throw new Error('Backup contains duplicate anime');
        urls.add(canonical);
        if (!ORBIT_STATUSES.includes(raw.watchStatus || 'Watching') || !['Winter','Spring','Summer','Fall'].includes(raw.season)
            || !Number.isInteger(raw.year) || raw.year < 1900 || raw.year > 2200) throw new Error('Backup contains invalid library metadata');
        if (!Array.isArray(raw.knownEpisodes) || raw.knownEpisodes.length > 10000 || raw.knownEpisodes.some(n => !Number.isInteger(n) || n < 1 || n > 100000)) throw new Error('Invalid episode list');
        const item = {id:crypto.randomUUID(),url:canonical,title:String(raw.title || 'Untitled').slice(0,150),
            season:raw.season,year:raw.year,knownEpisodes:[...new Set(raw.knownEpisodes)],watchedEpisodes:Array.isArray(raw.watchedEpisodes) ? raw.watchedEpisodes : [],
            description:String(raw.description || '').slice(0,3000),notes:String(raw.notes || '').slice(0,2000),favorite:!!raw.favorite,
            watchStatus:raw.watchStatus || 'Watching',rating:Number.isInteger(raw.rating) && raw.rating >= 0 && raw.rating <= 10 ? raw.rating : 0,
            tags:Array.isArray(raw.tags) ? raw.tags.slice(0,20).map(tag => String(tag).slice(0,40)) : [],
            notificationMode:['instant','digest','muted'].includes(raw.notificationMode) ? raw.notificationMode : 'instant',
            paused:!!raw.paused,archived:!!raw.archived,releaseDay:Number.isInteger(raw.releaseDay) && raw.releaseDay >= 0 && raw.releaseDay <= 6 ? raw.releaseDay : null,
            poster:isSiteImage(raw.poster || '') ? raw.poster : '',
            watchHistory:[],rewatches:[],episodeNotes:{},downloadedEpisodes:[],nextCheck:Date.now()+3600000};
        item.episodeMinutes=Number.isInteger(raw.episodeMinutes) && raw.episodeMinutes>=1 && raw.episodeMinutes<=300 ? raw.episodeMinutes : 24;
        item.episodeRatings={};
        for(const [episode,rating] of Object.entries(raw.episodeRatings || {})) if(item.knownEpisodes.includes(Number(episode)) && Number.isInteger(rating) && rating>=0 && rating<=10) item.episodeRatings[episode]=rating;
        item.latest = Math.max(0,...item.knownEpisodes);
        item.latestUrl = `${canonical.replace('/anime/','/watch/')}/${item.latest}`;
        const history = entries => Array.isArray(entries) ? entries.slice(-2000).filter(e => Number.isInteger(e.episode) && item.knownEpisodes.includes(e.episode) && typeof e.watched === 'boolean' && Number.isFinite(e.at) && e.at > 0).map(e => ({episode:e.episode,watched:e.watched,at:e.at})) : [];
        item.watchHistory = history(raw.watchHistory);
        item.rewatches = Array.isArray(raw.rewatches) ? raw.rewatches.slice(-50).filter(r => Number.isFinite(r.at)).map(r => ({at:r.at,watchedEpisodes:Array.isArray(r.watchedEpisodes) ? r.watchedEpisodes.filter(n => item.knownEpisodes.includes(n)) : []})) : [];
        for (const [episode,note] of Object.entries(raw.episodeNotes || {}).slice(0,10000)) if (item.knownEpisodes.includes(Number(episode))) item.episodeNotes[episode] = String(note).slice(0,1000);
        item.downloadedEpisodes = Array.isArray(raw.downloadedEpisodes) ? [...new Set(raw.downloadedEpisodes.filter(n => item.knownEpisodes.includes(n)))] : [];
        item.lastWatchedAt = Number.isFinite(raw.lastWatchedAt) ? raw.lastWatchedAt : 0;
        item.downloadPrefs = validateAnimeDownloadPrefs(raw.downloadPrefs);
        return migrateLibraryItem(item);
    });
    return {list,settings:validateOrbitSettings(value.settings),preferences:validateOrbitPreferences(value.preferences),presets:validateOrbitPresets(value.presets)};
}
// Merge for backups from another device (for example the Android app): new
// titles are added; titles already here keep their details, but their known
// and watched episodes are combined so progress made elsewhere is not lost.
// Both lists must already be validated (validateOrbitBackup / stored library).
function mergeOrbitLibraries(local, incoming) {
    const byUrl = new Map(local.map(item => [item.url, item]));
    let added = 0, updated = 0;
    const list = local.map(item => ({...item}));
    for (const item of incoming) {
        const index = list.findIndex(old => old.url === item.url);
        if (index < 0) { list.push(item); added++; continue; }
        const current = list[index], before = byUrl.get(item.url);
        const knownEpisodes = [...new Set([...(before.knownEpisodes || []), ...item.knownEpisodes])].sort((a,b) => a-b);
        const watchedEpisodes = [...new Set([...watchedEpisodeNumbers(before), ...item.watchedEpisodes])].filter(n => knownEpisodes.includes(n)).sort((a,b) => a-b);
        const changed = knownEpisodes.length !== (before.knownEpisodes || []).length || watchedEpisodes.length !== watchedEpisodeNumbers(before).length;
        if (!changed) continue;
        Object.assign(current, {knownEpisodes, watchedEpisodes, latest:Math.max(current.latest || 0, ...knownEpisodes),
            lastWatchedAt:Math.max(current.lastWatchedAt || 0, item.lastWatchedAt || 0)});
        migrateLibraryItem(current);
        updated++;
    }
    return {list, added, updated};
}
function validateOrbitPreferences(raw = {}) {
    const result={};
    const choices={quality:['4K','FHD','HD','SD'],downloadManager:['browser','external'],fallbackMode:['fallback','lower','smallest','strict']};
    for(const [key,allowed] of Object.entries(choices)) if(allowed.includes(raw[key])) result[key]=raw[key];
    for(const key of ['host','version','language','hostOrder']) if(typeof raw[key]==='string') result[key]=raw[key].slice(0,500);
    if(typeof raw.organizeFiles==='boolean') result.organizeFiles=raw.organizeFiles;
    if([1,2].includes(Number(raw.concurrency))) result.concurrency=Number(raw.concurrency); // L1 episodes at once
    return result;
}
// M7 per-anime download settings; empty fields mean "use my defaults".
function validateAnimeDownloadPrefs(raw = {}) {
    const result = {};
    if (['4K','FHD','HD','SD'].includes(raw?.quality)) result.quality = raw.quality;
    if (['sub','dub'].includes(raw?.version)) result.version = raw.version;
    if (typeof raw?.lang === 'string' && /^[a-z]{2,3}$/.test(raw.lang)) result.lang = raw.lang;
    if (typeof raw?.host === 'string' && /^[a-z0-9.]{2,40}$/.test(raw.host)) result.host = raw.host;
    return result;
}
function validateOrbitPresets(raw = {}) {
    const result=Object.create(null);
    for(const [name,preferences] of Object.entries(raw).slice(0,25)) {
        if(!['__proto__','constructor','prototype'].includes(name) && name.length<=40 && preferences && typeof preferences==='object') result[name]=validateOrbitPreferences(preferences);
    }
    return result;
}
