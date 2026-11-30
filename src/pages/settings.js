// Anime Orbit settings page. Every control saves as soon as it changes.
const $ = id => document.getElementById(id);
const PREFS_KEY = 'autoDownloaderPrefs';
const SETTINGS_KEY = 'animeOrbitSettings';
const escapeHtml = value => String(value ?? '').replace(/[&<>'"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' })[c]);
let prefs = {};
let settings = validateOrbitSettings();

async function send(message) {
    const response = await chrome.runtime.sendMessage(message);
    if (!response?.ok) throw new Error(response?.error || 'Anime Orbit did not respond');
    return response;
}

let toastTimer = null;
function toast(text, isError = false) {
    const element = $('savedToast');
    element.textContent = text;
    element.className = `saved-toast show${isError ? ' error' : ''}`;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { element.className = 'saved-toast'; }, isError ? 5000 : 1600);
}

function downloadFile(name, data, type = 'application/json') {
    const url = URL.createObjectURL(new Blob([data], { type }));
    const link = document.createElement('a');
    link.href = url; link.download = name; link.click();
    setTimeout(() => URL.revokeObjectURL(url), 10000);
}

// ---- Download defaults (autoDownloaderPrefs, shared with the popup) --------
function hostOrder() {
    const saved = String(prefs.hostOrder || '').split(',').map(item => normalizeHostLabel(item)).filter(item => HOST_PRIORITY.includes(item));
    return [...new Set([...saved, ...HOST_PRIORITY])];
}
function renderHostOrder() {
    const order = hostOrder();
    $('hostOrderList').innerHTML = order.map((host, index) => `<li><span>${index + 1}. ${escapeHtml(hostDisplayName(host))}</span>`
        + `<button data-move="-1" data-host="${host}" ${index === 0 ? 'disabled' : ''} aria-label="Move ${escapeHtml(hostDisplayName(host))} up">↑</button>`
        + `<button data-move="1" data-host="${host}" ${index === order.length - 1 ? 'disabled' : ''} aria-label="Move ${escapeHtml(hostDisplayName(host))} down">↓</button></li>`).join('');
}
$('hostOrderList').addEventListener('click', async event => {
    const button = event.target.closest('[data-move]');
    if (!button) return;
    const order = hostOrder();
    const from = order.indexOf(button.dataset.host), to = from + Number(button.dataset.move);
    if (to < 0 || to >= order.length) return;
    [order[from], order[to]] = [order[to], order[from]];
    await savePrefs({ hostOrder: order.join(', ') });
    renderHostOrder();
    $('hostOrderList').querySelector(`[data-host="${button.dataset.host}"][data-move="${button.dataset.move}"]:not(:disabled)`)?.focus();
});

async function savePrefs(patch) {
    prefs = validateOrbitPreferences({ ...prefs, ...patch });
    await chrome.storage.local.set({ [PREFS_KEY]: prefs });
    toast('Saved');
}
const prefFields = { prefQuality: 'quality', prefManager: 'downloadManager', prefHost: 'host', prefFallback: 'fallbackMode', prefConcurrency: 'concurrency' };
for (const [id, key] of Object.entries(prefFields)) {
    $(id).addEventListener('change', () => savePrefs({ [key]: $(id).value }).catch(error => toast(error.message, true)));
}
$('prefOrganize').addEventListener('change', () => savePrefs({ organizeFiles: $('prefOrganize').checked }).catch(error => toast(error.message, true)));

// ---- Tracking, notifications, appearance (animeOrbitSettings) ---------------
const settingFields = {
    setAutoWatch: ['autoWatch', 'checked'], setBadge: ['badge', 'checked'], setWeekly: ['weeklySummary', 'checked'],
    setQuiet: ['quietEnabled', 'checked'], setQuietStart: ['quietStart', 'number'], setQuietEnd: ['quietEnd', 'number'],
    setTheme: ['theme', 'value'], setDensity: ['density', 'value'], setSpoiler: ['spoilerSafe', 'checked'], setAutoRetry: ['autoRetry', 'checked'],
    setCleanup: ['cleanupOffer', 'checked'], setHostAutoClick: ['hostAutoClick', 'checked'], setWindow: ['windowEnabled', 'checked'], setWindowStart: ['windowStart', 'number'], setWindowEnd: ['windowEnd', 'number']
};
function renderSettings() {
    for (const [id, [key, kind]] of Object.entries(settingFields)) {
        if (kind === 'checked') $(id).checked = Boolean(settings[key]);
        else $(id).value = settings[key];
    }
    $('setQuietStart').disabled = $('setQuietEnd').disabled = !settings.quietEnabled;
    $('setWindowStart').disabled = $('setWindowEnd').disabled = !settings.windowEnabled;
    document.documentElement.dataset.theme = settings.theme;
}
async function saveSettings() {
    const next = { ...settings };
    for (const [id, [key, kind]] of Object.entries(settingFields)) {
        next[key] = kind === 'checked' ? $(id).checked : kind === 'number' ? Number($(id).value) : $(id).value;
    }
    try {
        const validated = validateOrbitSettings(next);
        await send({ type: 'TRACKER_LIBRARY', action: 'settings', settings: validated });
        settings = validated;
        renderSettings();
        toast('Saved');
    } catch (error) {
        toast(error.message, true);
        renderSettings();
    }
}
for (const id of Object.keys(settingFields)) $(id).addEventListener('change', saveSettings);

$('openShortcuts').addEventListener('click', () => chrome.tabs.create({ url: 'chrome://extensions/shortcuts' }));
$('runSetup').addEventListener('click', () => chrome.tabs.create({ url: chrome.runtime.getURL('src/pages/welcome.html') }));

// ---- M1 WitAnime address ---------------------------------------------------
async function changeSite(value) {
    $('siteMessage').textContent = '';
    try {
        const origin = normalizeSiteOrigin(value);
        if (origin === siteOrigin()) { $('siteMessage').textContent = `Already using ${origin}.`; return; }
        // Must run directly from the click: browsers only ask for permissions then.
        const granted = await chrome.permissions.request({ origins: [`${origin}/*`] });
        if (!granted) throw new Error(`Permission for ${origin} was not given, so nothing changed.`);
        const result = await send({ type: 'SITE_SET_ORIGIN', origin, migrate: $('siteMigrate').checked });
        $('siteOrigin').value = result.origin;
        $('siteMessage').textContent = `Now using ${result.origin}. Reload any open WitAnime tabs, then run the compatibility check.`;
    } catch (error) {
        $('siteMessage').textContent = error.message;
    }
}
$('saveSite').addEventListener('click', () => changeSite($('siteOrigin').value));
$('resetSite').addEventListener('click', () => changeSite(DEFAULT_SITE_ORIGIN));

$('runCheck').addEventListener('click', async () => {
    $('runCheck').disabled = true;
    $('runCheck').textContent = 'Checking…';
    $('checkResults').innerHTML = '';
    try {
        const { results, origin } = await send({ type: 'SITE_CHECK' });
        const passed = results.filter(result => result.ok).length;
        $('checkResults').innerHTML = results.map(result => `<li><span class="${result.ok ? 'ok' : 'bad'}">${result.ok ? '✓' : '✗'}</span>`
            + `<span><strong>${escapeHtml(result.name)}</strong><br><span class="muted small">${escapeHtml(result.detail)}</span></span></li>`).join('')
            + `<li><span></span><span class="muted small">${passed} of ${results.length} checks passed on ${escapeHtml(origin)} · ${new Date().toLocaleTimeString()}</span></li>`;
    } catch (error) {
        $('checkResults').innerHTML = `<li><span class="bad">✗</span><span>${escapeHtml(error.message)}</span></li>`;
    } finally {
        $('runCheck').disabled = false;
        $('runCheck').textContent = 'Check compatibility';
    }
});

// ---- Library data (moved here from the popup's Library settings dialog) ---
function encodeSyncBackup(backup) {
    const bytes = new TextEncoder().encode(JSON.stringify(backup));
    if (bytes.length > 67500) throw new Error('Library exceeds the browser sync budget. Use file export instead.');
    return btoa(String.fromCharCode(...bytes));
}
function decodeSyncBackup(encoded) { return JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(encoded), char => char.charCodeAt(0)))); }
async function syncDigest(encoded) { return [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(encoded)))].map(byte => byte.toString(16).padStart(2, '0')).join(''); }

const library = (action, extra = {}) => send({ type: 'TRACKER_LIBRARY', action, ...extra });
async function reloadSettings() {
    settings = validateOrbitSettings((await chrome.storage.local.get(SETTINGS_KEY))[SETTINGS_KEY]);
    prefs = validateOrbitPreferences((await chrome.storage.local.get(PREFS_KEY))[PREFS_KEY]);
    renderAll();
}
const dataActions = {
    async backupExport() {
        const { backup } = await library('export');
        downloadFile(`anime-orbit-${new Date().toISOString().slice(0, 10)}.json`, JSON.stringify(backup, null, 2));
        return 'Backup downloaded.';
    },
    async backupImport() {
        const file = $('backupFile').files[0];
        if (!file || file.size > 10 * 1024 * 1024) throw new Error('Choose a JSON backup smaller than 10 MB');
        const backup = JSON.parse(await file.text());
        const preview = validateOrbitBackup(backup), replace = $('backupReplace').checked;
        const merge = replace ? null : mergeOrbitLibraries((await send({ type: 'TRACKER_GET' })).list, preview.list);
        if (!confirm(replace ? `Replace your library with ${preview.list.length} anime? A recovery copy will be saved.`
            : `Merge ${preview.list.length} anime: ${merge.added} new, ${merge.updated} with more watched episodes. Existing titles keep their details and settings stay as they are. A recovery copy will be saved.`)) return null;
        await library('import', { backup, replace });
        await reloadSettings();
        return 'Backup restored.';
    },
    async backupRecovery() {
        if (!confirm('Restore the library saved before your last import?')) return null;
        await library('recover');
        await reloadSettings();
        return 'Recovery restored.';
    },
    async undoRemove() { await library('undo_remove'); return 'Anime restored.'; },
    async syncUpload() {
        if (!chrome.storage.sync) throw new Error('This browser does not offer sync storage');
        const { backup } = await library('export');
        const encoded = encodeSyncBackup(backup);
        if (!confirm('Upload your library, including private notes and viewing history, to your browser sync account? This replaces the previously uploaded Orbit backup.')) return null;
        const generation = crypto.randomUUID();
        const chunks = encoded.match(/.{1,6000}/g) || [];
        const payload = { orbitSyncManifest: { generation, count: chunks.length, at: Date.now(), hash: await syncDigest(encoded) } };
        chunks.forEach((data, index) => { payload[`orbitSyncChunk${index}`] = { generation, data }; });
        await chrome.storage.sync.set(payload);
        return 'Uploaded to browser sync. Your browser handles the rest.';
    },
    async syncDownload() {
        if (!chrome.storage.sync) throw new Error('This browser does not offer sync storage');
        const stored = await chrome.storage.sync.get(null), manifest = stored.orbitSyncManifest;
        if (!manifest || !Number.isInteger(manifest.count) || manifest.count < 1 || manifest.count > 15) throw new Error('No complete synced backup found');
        let encoded = '';
        for (let index = 0; index < manifest.count; index++) {
            const chunk = stored[`orbitSyncChunk${index}`];
            if (chunk?.generation !== manifest.generation || typeof chunk.data !== 'string') throw new Error('Sync is incomplete. Wait for your browser to sync and try again.');
            encoded += chunk.data;
        }
        if (encoded.length > 90000 || await syncDigest(encoded) !== manifest.hash) throw new Error('Sync is incomplete or damaged; nothing was changed');
        const backup = decodeSyncBackup(encoded), preview = validateOrbitBackup(backup), replace = $('backupReplace').checked;
        if (!confirm(`${replace ? 'Replace your library with' : 'Merge'} the synced backup of ${preview.list.length} anime, uploaded ${new Date(manifest.at).toLocaleString()}? ${replace ? '' : 'Existing titles keep their details; watched episodes are combined.'}`)) return null;
        await library('import', { backup, replace });
        await reloadSettings();
        return 'Synced library restored; a recovery copy was saved.';
    },
    async exportCalendar() {
        const { list } = await send({ type: 'TRACKER_GET' });
        const escapeICS = s => String(s).replace(/\\/g, '\\\\').replace(/\r?\n/g, '\\n').replace(/,/g, '\\,').replace(/;/g, '\\;');
        const lines = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//Anime Orbit//Release Calendar//EN'];
        for (const item of list.filter(i => !i.archived && releaseWeekday(i) !== null)) {
            const day = new Date(); day.setDate(day.getDate() + (releaseWeekday(item) - day.getDay() + 7) % 7);
            const date = [day.getFullYear(), String(day.getMonth() + 1).padStart(2, '0'), String(day.getDate()).padStart(2, '0')].join('');
            lines.push('BEGIN:VEVENT', `UID:${escapeICS(item.id)}@anime-orbit`, `DTSTAMP:${new Date().toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, '')}`,
                `DTSTART;VALUE=DATE:${date}`, 'RRULE:FREQ=WEEKLY;COUNT=13', `SUMMARY:${escapeICS(item.title)}`,
                'DESCRIPTION:Estimated weekday from WitAnime or manual fallback; verify on the site.', `URL:${escapeICS(item.url)}`, 'END:VEVENT');
        }
        lines.push('END:VCALENDAR');
        downloadFile('anime-orbit-calendar.ics', lines.join('\r\n'), 'text/calendar');
        return 'Calendar downloaded.';
    },
    async exportDiagnostics() {
        const { list } = await send({ type: 'TRACKER_GET' });
        downloadFile('anime-orbit-diagnostics.json', JSON.stringify({ version: chrome.runtime.getManifest().version, site: siteOrigin(),
            titles: list.length, errors: list.filter(i => i.error).length, unscheduled: list.filter(i => releaseWeekday(i) === null).length,
            checked: list.filter(i => i.checkedAt).length, at: Date.now() }, null, 2));
        return 'Diagnostics downloaded.';
    }
};
for (const [id, action] of Object.entries(dataActions)) {
    $(id).addEventListener('click', async () => {
        $(id).disabled = true;
        $('dataMessage').textContent = '';
        try {
            const message = await action();
            if (message) $('dataMessage').textContent = message;
        } catch (error) {
            $('dataMessage').textContent = error.message;
        } finally {
            $(id).disabled = false;
        }
    });
}

// ---- M6 Host scoreboard ------------------------------------------------------
async function renderHostTable() {
    const stored = await chrome.storage.local.get(['autoDownloaderHostStats', 'autoDownloaderCaptchaHosts']);
    const stats = stored.autoDownloaderHostStats || {};
    const captcha = stored.autoDownloaderCaptchaHosts || {};
    const weekAgo = Date.now() - 7 * 86400000;
    const hosts = [...new Set([...Object.keys(stats), ...Object.keys(captcha)])]
        .sort((a, b) => ((stats[b]?.ok || 0) + (stats[b]?.fail || 0)) - ((stats[a]?.ok || 0) + (stats[a]?.fail || 0)));
    $('hostTable').querySelector('tbody').innerHTML = hosts.map(host => {
        const s = stats[host] || { ok: 0, fail: 0, totalMs: 0 };
        const tries = s.ok + s.fail;
        const rate = tries ? Math.round(s.ok / tries * 100) : null;
        const avg = s.ok ? `${Math.round(s.totalMs / s.ok / 1000)} s` : '—';
        const status = captcha[host] > weekAgo ? '<span class="pill warn">captcha</span>'
            : tries >= 3 && rate < 50 ? '<span class="pill bad">tried later</span>'
            : tries ? '<span class="pill">good</span>' : '—';
        return `<tr><td>${escapeHtml(hostDisplayName(host))}</td><td>${tries}</td><td>${rate === null ? '—' : `${rate}%`}</td><td>${avg}</td><td>${status}</td></tr>`;
    }).join('') || '<tr><td colspan="5" class="muted">No downloads yet. The scoreboard fills in as you download.</td></tr>';
}
$('resetHostStats').addEventListener('click', async () => {
    if (!confirm('Reset the host scoreboard and forget which hosts showed captchas?')) return;
    await chrome.storage.local.remove(['autoDownloaderHostStats', 'autoDownloaderCaptchaHosts']);
    await renderHostTable();
    toast('Scoreboard reset');
});
chrome.storage.onChanged.addListener((changes, area) => {
    if (area === 'local' && (changes.autoDownloaderHostStats || changes.autoDownloaderCaptchaHosts)) renderHostTable();
});

// ---- L2 Import from MyAnimeList / AniList -----------------------------------
const IMPORT_LIMIT = 150;
let importRows = [];
let importBusy = false;
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
const importSay = text => { $('importMessage').textContent = text; };

async function searchOnSite(query) {
    const response = await chrome.runtime.sendMessage({ type: 'SITE_SEARCH', query });
    if (!response?.ok) throw new Error(response?.error || 'WitAnime search failed');
    return response.results.filter(result => result.type === 'Anime');
}

// Find each entry on WitAnime, one search at a time (gentle on the site).
async function matchEntries(entries) {
    const wanted = new Set([...$('importStatuses').querySelectorAll('input:checked')].map(input => input.value));
    const chosen = entries.filter(entry => wanted.has(entry.status));
    if (!chosen.length) throw new Error('None of the anime in that list have the statuses you ticked');
    const list = chosen.slice(0, IMPORT_LIMIT);
    importRows = [];
    for (const [index, entry] of list.entries()) {
        importSay(`Finding your anime on WitAnime… ${index + 1} of ${list.length}${chosen.length > IMPORT_LIMIT ? ` (first ${IMPORT_LIMIT} of ${chosen.length})` : ''}`);
        let ranked = [];
        try {
            ranked = rankImportMatches(entry, await searchOnSite(entry.title));
            // Try the other title (e.g. English) when the first gives no clear match.
            const other = entry.alternatives.find(name => name !== entry.title);
            if ((ranked[0]?.score || 0) < 0.6 && other) {
                await wait(800);
                const extra = rankImportMatches(entry, await searchOnSite(other));
                ranked = [...ranked, ...extra].filter((r, i, all) => all.findIndex(x => x.url === r.url) === i).sort((a, b) => b.score - a.score);
            }
        } catch (error) { entry.error = error.message; }
        importRows.push({ entry, matches: ranked.slice(0, 4) });
        await wait(800);
    }
    renderImportRows();
}

function renderImportRows() {
    $('importReview').hidden = false;
    $('importRows').innerHTML = importRows.map((row, index) => {
        const best = row.matches[0];
        const following = best?.following;
        const confident = best && best.score >= 0.6 && !following;
        const label = !best ? '<span class="pill bad">not found</span>' : following ? '<span class="pill">already following</span>'
            : best.score === 1 ? '<span class="pill">exact</span>' : best.score >= 0.6 ? '<span class="pill">likely</span>' : '<span class="pill warn">check</span>';
        const options = row.matches.map((match, i) => `<option value="${escapeHtml(match.url)}" ${i === 0 ? 'selected' : ''}>${escapeHtml(match.title)}</option>`).join('');
        return `<tr><td><input type="checkbox" data-import="${index}" ${confident ? 'checked' : ''} ${best ? '' : 'disabled'} aria-label="Import ${escapeHtml(row.entry.title)}"></td>`
            + `<td><strong>${escapeHtml(row.entry.title)}</strong><br><span class="muted small">${escapeHtml(row.entry.status)} · ${row.entry.progress} watched${row.entry.score ? ` · ${row.entry.score}/10` : ''}</span></td>`
            + `<td>${best ? `<select data-import-pick="${index}" aria-label="WitAnime match for ${escapeHtml(row.entry.title)}">${options}</select>` : `<span class="muted small">${escapeHtml(row.entry.error || 'No result on WitAnime')}</span>`}</td>`
            + `<td>${label}</td></tr>`;
    }).join('');
    updateImportCount();
}
function updateImportCount() {
    const count = $('importRows').querySelectorAll('input[data-import]:checked').length;
    $('importRun').textContent = `Import ${count} anime`;
    $('importRun').disabled = !count;
    importSay(`${importRows.length} anime checked on WitAnime. Review the matches, untick anything wrong, then import.`);
}
$('importRows').addEventListener('change', event => {
    // Picking a different match ticks the row.
    if (event.target.dataset.importPick) $('importRows').querySelector(`[data-import="${event.target.dataset.importPick}"]`).checked = true;
    updateImportCount();
});

async function startImport(load) {
    if (importBusy) return;
    importBusy = true;
    $('importReview').hidden = true;
    try {
        await matchEntries(await load());
    } catch (error) {
        importSay(error.message);
    } finally {
        importBusy = false;
    }
}
$('malFile').addEventListener('change', () => {
    const file = $('malFile').files[0];
    if (!file) return;
    startImport(async () => {
        if (file.size > 20 * 1024 * 1024) throw new Error('That file is larger than 20 MB');
        return parseMalExport(await file.text());
    });
});
$('anilistLoad').addEventListener('click', async () => {
    const name = $('anilistUser').value.trim();
    if (!/^[A-Za-z0-9_-]{2,40}$/.test(name)) { importSay('Enter your AniList username.'); return; }
    // Asked on the click itself, as browsers require.
    const granted = await chrome.permissions.request({ origins: ['https://graphql.anilist.co/*'] }).catch(() => false);
    if (!granted) { importSay('Permission to contact AniList was not given.'); return; }
    startImport(async () => {
        importSay('Loading your AniList…');
        const query = 'query ($name: String) { MediaListCollection(userName: $name, type: ANIME) { lists { entries { status progress score(format: POINT_10) media { title { romaji english } } } } } }';
        const response = await fetch('https://graphql.anilist.co', { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
            body: JSON.stringify({ query, variables: { name } }) });
        const data = await response.json().catch(() => null);
        if (!response.ok && !data?.errors) throw new Error(`AniList is not responding (HTTP ${response.status})`);
        return parseAniListResponse(data);
    });
});
$('importCancel').addEventListener('click', () => { importRows = []; $('importReview').hidden = true; importSay(''); });
$('importRun').addEventListener('click', async () => {
    if (importBusy) return;
    importBusy = true;
    $('importRun').disabled = true;
    const picked = [...$('importRows').querySelectorAll('input[data-import]:checked')].map(input => {
        const index = Number(input.dataset.import);
        return { ...importRows[index], url: $('importRows').querySelector(`[data-import-pick="${index}"]`).value };
    });
    let done = 0;
    const problems = [];
    for (const row of picked) {
        importSay(`Importing… ${done + 1} of ${picked.length}: ${row.entry.title}`);
        try {
            const followed = await chrome.runtime.sendMessage({ type: 'FOLLOW_URL', url: row.url });
            if (!followed?.ok) throw new Error(followed?.error || 'could not follow');
            await send({ type: 'TRACKER_UPDATE', id: followed.id, action: 'import_progress', watched: row.entry.progress,
                status: row.entry.status, rating: row.entry.score || undefined });
            done++;
        } catch (error) {
            problems.push(`${row.entry.title}: ${error.message}`);
        }
        await wait(1200);
    }
    importBusy = false;
    $('importReview').hidden = true;
    importSay(`Imported ${done} of ${picked.length} anime.${problems.length ? ` Problems: ${problems.join('; ')}` : ' Open the popup to see them.'}`);
});

// ---- Start ------------------------------------------------------------------
function renderAll() {
    renderSettings();
    $('prefHost').innerHTML = `<option value="auto">Auto (best available)</option>`
        + Object.keys(HOST_ADAPTERS).map(host => `<option value="${host}">${escapeHtml(hostDisplayName(host))}</option>`).join('');
    $('prefQuality').value = prefs.quality || 'FHD';
    $('prefManager').value = prefs.downloadManager || 'browser';
    $('prefHost').value = prefs.host && HOST_ADAPTERS[prefs.host] ? prefs.host : 'auto';
    $('prefFallback').value = prefs.fallbackMode || 'fallback';
    $('prefConcurrency').value = String(prefs.concurrency || 1);
    $('prefOrganize').checked = prefs.organizeFiles !== false;
    renderHostOrder();
    renderHostTable();
}
(async () => {
    const stored = await chrome.storage.local.get([SITE_ORIGIN_KEY, SETTINGS_KEY, PREFS_KEY]);
    $('siteOrigin').value = stored[SITE_ORIGIN_KEY] || DEFAULT_SITE_ORIGIN;
    settings = validateOrbitSettings(stored[SETTINGS_KEY]);
    prefs = validateOrbitPreferences(stored[PREFS_KEY]);
    renderAll();
})();
