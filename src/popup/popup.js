let pageData = null;
let currentJob = null;
let savedPrefs = {};

const PREFS_KEY = 'autoDownloaderPrefs';

const $ = id => document.getElementById(id);

async function inspectCurrentPage(tabId) {
    await chrome.scripting.executeScript({
        target: { tabId }, world: 'MAIN', files: ['src/injected/site-request.js']
    });
    const [{ result } = {}] = await chrome.scripting.executeScript({
        target: { tabId },
        world: 'MAIN',
        func: async () => {
            const aliases = {
                'google drive': 'drive',
                'google': 'drive',
                'mega.nz': 'mega',
                'rf': 'kuhaku',
                'rf.gd': 'kuhaku',
                'kuhaku': 'kuhaku',
                'wtsrv': 'wtsrv',
                'wtsrv.xyz': 'wtsrv',
                'send.now': 'send',
                'send': 'send'
            };

            function modernEpisodes() {
                const movie = location.pathname.match(/^\/(?:watch\/)?movie\/([^/]+)\/?$/i);
                if (movie) {
                    const links = [...document.querySelectorAll('a[href]')];
                    const watch = links.find(link => {
                        try {
                            const url = new URL(link.href, location.href);
                            return url.origin === location.origin
                                && url.pathname === `/watch/movie/${movie[1]}`;
                        } catch { return false; }
                    });
                    // Prefer the actual watch link; some movie pages serve
                    // their player and source manifest on the detail page.
                    return [{ number: 1, url: watch?.href || location.href, kind: 'movie' }];
                }
                const groups = new Map();
                for (const link of document.querySelectorAll('a[href]')) {
                    try {
                        const url = new URL(link.href, location.href);
                        if (url.origin !== location.origin) continue;
                        const match = url.pathname.match(/^\/watch\/([^/]+)\/(\d+)\/?$/i);
                        if (!match) continue;
                        const slug = match[1];
                        const number = Number.parseInt(match[2], 10);
                        if (!groups.has(slug)) groups.set(slug, new Map());
                        groups.get(slug).set(number, { number, url: url.href });
                    } catch {}
                }

                const current = location.pathname.match(/^\/(?:anime|watch)\/([^/]+)/i)?.[1];
                const selected = current && groups.has(current)
                    ? groups.get(current)
                    : (groups.size === 1 ? groups.values().next().value : null);
                return selected ? [...selected.values()].sort((a, b) => a.number - b.number) : [];
            }

            function legacyEpisodes() {
                return Array.from(document.querySelectorAll('a[onclick*="openEpisode"]')).map(link => {
                    const encoded = (link.getAttribute('onclick') || '')
                        .match(/openEpisode\(['"]([^'"]+)['"]\)/)?.[1];
                    const number = Number.parseInt((link.textContent || '').match(/(\d+)/)?.[1], 10);
                    if (!encoded || !Number.isInteger(number)) return null;
                    try {
                        return { number, url: atob(encoded) };
                    } catch {
                        return null;
                    }
                }).filter(Boolean).sort((a, b) => a.number - b.number);
            }

            const pageInfo = {
                title: (document.querySelector('h1 a[href*="/anime/"]') || document.querySelector('h1'))?.textContent.trim() || '',
                currentEpisode: Number.parseInt(location.pathname.match(/^\/watch\/[^/]+\/(\d+)\/?$/)?.[1], 10)
            };
            const modern = modernEpisodes();
            const episodes = modern.length ? modern : legacyEpisodes();

            if (!episodes.length) return null;
            try {
                const response = await window.autoDownloaderSiteRequest(episodes[0].url, { credentials: 'same-origin' });
                if (!response.ok) throw new Error(`HTTP ${response.status}`);
                const documentCopy = new DOMParser().parseFromString(await response.text(), 'text/html');
                const hosts = new Set();
                const qualities = new Set();
                const versions = new Set();
                const languages = new Set();

                if (modern.length) {
                    const csrf = documentCopy.querySelector('meta[name="csrf-token"]')?.content;
                    if (!csrf) throw new Error('WitAnime CSRF token was not found');
                    const episodeUrl = new URL(episodes[0].url);
                    const sourceUrl = `${episodeUrl.pathname.replace(/\/$/, '')}/sources`;
                    const sourceResponse = await window.autoDownloaderSiteRequest(sourceUrl, {
                        method: 'POST',
                        credentials: 'same-origin',
                        headers: {
                            Accept: 'application/json',
                            'X-CSRF-TOKEN': csrf
                        }
                    });
                    if (!sourceResponse.ok) throw new Error(`Sources HTTP ${sourceResponse.status}`);
                    const manifest = await sourceResponse.json();
                    for (const [quality, entries] of Object.entries(manifest.downloads || {})) {
                        if (!Array.isArray(entries) || !entries.length) continue;
                        qualities.add(String(quality).toUpperCase());
                        entries.forEach(entry => {
                            const label = String(entry?.label || '').trim().toLowerCase();
                            if (label) hosts.add(aliases[label] || label);
                            if (entry?.version) versions.add(entry.version);
                            if (entry?.lang) languages.add(entry.lang);
                        });
                    }
                    return {
                        ...pageInfo,
                        episodes,
                        hosts: [...hosts],
                        qualities: [...qualities],
                        versions: [...versions],
                        languages: [...languages],
                        siteVersion: 'modern'
                    };
                }

                documentCopy.querySelectorAll('.quality-list').forEach(list => {
                    Array.from(list.children).forEach(li => {
                        const link = li.querySelector('a.download-link');
                        if (link) {
                            const label = (link.querySelector('.notice')?.textContent || '').trim().toLowerCase();
                            if (label) hosts.add(aliases[label] || label);
                        } else {
                            const text = li.textContent || '';
                            if (/FHD/i.test(text)) qualities.add('FHD');
                            else if (/HD/i.test(text)) qualities.add('HD');
                            else if (/SD/i.test(text)) qualities.add('SD');
                        }
                    });
                });
                return {
                    ...pageInfo,
                    episodes,
                    hosts: [...hosts],
                    qualities: [...qualities],
                    versions: [],
                    languages: [],
                    siteVersion: 'legacy'
                };
            } catch (error) {
                return {
                    ...pageInfo,
                    episodes,
                    hosts: [],
                    qualities: [],
                    versions: [],
                    languages: [],
                    siteVersion: modern.length ? 'modern' : 'legacy',
                    warning: error.message
                };
            }
        }
    });
    return result || null;
}

function populateOptions(data) {
    const quality = $('quality');
    quality.innerHTML = '';
    const available = ['4K', 'FHD', 'HD', 'SD'].filter(item => data.qualities.includes(item));
    (available.length ? available : ['FHD', 'HD', 'SD']).forEach(item => {
        quality.add(new Option(item, item));
    });

    const host = $('host');
    host.innerHTML = '';
    host.add(new Option('Auto', 'auto'));
    const supportedHosts = data.hosts.filter(item =>
        HOST_PRIORITY.includes(item) || HOST_ADAPTERS[item]?.manual
    );
    const automaticHosts = supportedHosts.filter(item => hostIsAutomatic(item));
    const manualHosts = supportedHosts.filter(item => HOST_ADAPTERS[item]?.manual);
    supportedHosts.forEach(item => host.add(new Option(hostDisplayName(item), item)));

    const version = $('version');
    version.innerHTML = '';
    version.add(new Option('Any', ''));
    (data.versions || []).forEach(item => {
        const label = item === 'sub' ? 'Subtitled' : (item === 'dub' ? 'Dubbed' : item);
        version.add(new Option(label, item));
    });

    const language = $('language');
    language.innerHTML = '';
    language.add(new Option('Any', ''));
    const languageNames = { jp: 'Japanese', ar: 'Arabic', en: 'English', kr: 'Korean', es: 'Spanish', cn: 'Chinese' };
    (data.languages || []).forEach(item => language.add(new Option(languageNames[item] || item, item)));

    // Show every automatic host, not just this page's, so the saved order
    // stays complete across anime.
    $('hostOrder').value = savedPrefs.hostOrder || automaticHosts.join(', ');
    renderHostOrder([]);
    $('organizeFiles').checked = savedPrefs.organizeFiles !== false;
    for (const id of ['quality', 'host', 'version', 'language', 'downloadManager', 'fallbackMode']) {
        const value = savedPrefs[id];
        if (value && [...$(id).options].some(option => option.value === value)) $(id).value = value;
    }
    if (host.value === 'auto' && !automaticHosts.length && manualHosts.length) {
        host.value = manualHosts[0];
    }
    applyAnimeDownloadPrefs(data).catch(() => {});
    updateAdvancedSummary();
    // Opened on an episode page: preselect just that episode.
    if (Number.isInteger(data.currentEpisode) && data.episodes.some(item => item.number === data.currentEpisode)) {
        $('episodeMode').value = 'single';
        $('fromEp').value = data.currentEpisode;
        $('episodeMode').dispatchEvent(new Event('change'));
    }

    const numbers = data.episodes.map(item => item.number);
    const min = Math.min(...numbers);
    const max = Math.max(...numbers);
    $('fromEp').min = min;
    $('fromEp').max = max;
    $('toEp').min = min;
    $('toEp').max = max;
    $('fromEp').placeholder = String(min);
    $('toEp').placeholder = String(max);
    if (data.warning && data.siteVersion === 'modern') {
        $('hint').textContent = `Compatibility check failed: ${data.warning}`;
        $('startBtn').disabled = true;
    } else if (data.hosts.length && !supportedHosts.length) {
        $('hint').textContent = `${data.episodes.length} episodes found, but no supported download host is available.`;
        $('startBtn').disabled = true;
    } else {
        $('hint').textContent = `${data.episodes.length} episodes found (${min}–${max}).`
            + (manualHosts.length && !automaticHosts.length
                ? ' Only a manual host is available; verification will be required.'
                : '')
            + (data.warning ? ` Host check warning: ${data.warning}` : '');
        $('startBtn').disabled = false;
    }
}

// Sortable host list backed by the hidden #hostOrder input, which presets
// and saved preferences keep using as "mediafire, workupload, …".
let hostOrderChoices = [];
function renderHostOrder(available = hostOrderChoices) {
    hostOrderChoices = available.length ? available : HOST_PRIORITY;
    const saved = $('hostOrder').value.split(',').map(item => normalizeHostLabel(item))
        .filter(item => hostOrderChoices.includes(item));
    const order = [...new Set([...saved, ...hostOrderChoices])];
    $('hostOrder').value = order.join(', ');
    $('hostOrderList').innerHTML = order.map((item, index) => `<li><span>${index + 1}. ${escapeHtml(hostDisplayName(item))}</span>`
        + `<button type="button" class="secondary" data-move="-1" data-host="${escapeHtml(item)}" ${index === 0 ? 'disabled' : ''} aria-label="Move ${escapeHtml(hostDisplayName(item))} up">↑</button>`
        + `<button type="button" class="secondary" data-move="1" data-host="${escapeHtml(item)}" ${index === order.length - 1 ? 'disabled' : ''} aria-label="Move ${escapeHtml(hostDisplayName(item))} down">↓</button></li>`).join('');
}
$('hostOrderList').addEventListener('click', event => {
    const button = event.target.closest('[data-move]');
    if (!button) return;
    const order = $('hostOrder').value.split(',').map(item => item.trim());
    const from = order.indexOf(button.dataset.host), to = from + Number(button.dataset.move);
    if (from < 0 || to < 0 || to >= order.length) return;
    [order[from], order[to]] = [order[to], order[from]];
    $('hostOrder').value = order.join(', ');
    renderHostOrder();
    $('hostOrderList').querySelector(`[data-host="${CSS.escape(button.dataset.host)}"][data-move="${button.dataset.move}"]`)?.focus();
});

function updateAdvancedSummary() {
    const host = $('host').value === 'auto' ? 'auto host' : hostDisplayName($('host').value);
    const manager = $('downloadManager').value === 'external' ? 'IDM' : 'browser';
    $('advancedSummary').textContent = `· ${host}, ${manager}`;
}
['host', 'downloadManager'].forEach(id => $(id).addEventListener('change', updateAdvancedSummary));

// M7: a followed anime's own download settings pre-fill the form.
async function applyAnimeDownloadPrefs(data) {
    const slug = data.episodes[0]?.url && new URL(data.episodes[0].url).pathname.split('/')[2];
    if (!slug) return;
    const list = (await chrome.storage.local.get('animeOrbitWatchlist')).animeOrbitWatchlist || [];
    const own = validateAnimeDownloadPrefs(list.find(item => item.url === animeUrlFor(slug))?.downloadPrefs);
    const set = (id, value) => { if (value && [...$(id).options].some(option => option.value === value)) $(id).value = value; };
    set('quality', own.quality); set('version', own.version); set('language', own.lang); set('host', own.host);
    if (Object.keys(own).length) $('hint').textContent += ' Using this anime’s own download settings.';
    updateAdvancedSummary();
}

function selectedEpisodes() {
    const mode = $('episodeMode').value;
    if (mode === 'all') return pageData.episodes;

    const from = Number.parseInt($('fromEp').value, 10);
    if (!Number.isInteger(from)) throw new Error('Enter an episode number');
    if (mode === 'single') {
        const episode = pageData.episodes.find(item => item.number === from);
        if (!episode) throw new Error(`Episode ${from} was not found`);
        return [episode];
    }

    const to = Number.parseInt($('toEp').value, 10);
    if (!Number.isInteger(to)) throw new Error('Enter both range values');
    if (from > to) throw new Error('"From" cannot be greater than "To"');
    const selected = pageData.episodes.filter(item => item.number >= from && item.number <= to);
    if (!selected.length) throw new Error('No episodes exist in that range');
    return selected;
}

function renderJob(job) {
    currentJob = job;
    $('managerBadge').textContent = job?.options?.downloadManager === 'external' ? '↗ IDM mode' : 'Browser mode';
    if (!job) {
        $('setupPanel').style.display = '';
        $('progressPanel').style.display = 'none';
        return;
    }

    const visibleProgress = !['completed', 'cancelled'].includes(job.status) || job.results.length > 0;
    $('setupPanel').style.display = visibleProgress ? 'none' : '';
    $('progressPanel').style.display = visibleProgress ? 'block' : 'none';

    const terminal = job.results.filter(item =>
        ['completed', 'failed', 'cancelled', 'skipped', 'manual_action_required', 'external_handoff'].includes(item.status)
    );
    const completed = job.results.filter(item =>
        ['completed', 'external_handoff'].includes(item.status)
    ).length;
    const failed = job.results.filter(item => item.status === 'failed').length;
    const active = job.results.filter(item =>
        !['completed', 'failed', 'cancelled', 'skipped', 'manual_action_required', 'external_handoff'].includes(item.status)
    ).length;
    const total = job.episodes.length;

    $('jobState').textContent = job.status.replaceAll('_', ' ');
    $('progressText').textContent = `${terminal.length} / ${total}`;
    $('progressBar').style.width = `${total ? terminal.length / total * 100 : 0}%`;
    $('completedCount').textContent = completed;
    $('failedCount').textContent = failed;
    $('activeCount').textContent = active;
    const currentNumbers = job.currentEpisodes?.length ? job.currentEpisodes : (job.currentEpisode ? [job.currentEpisode] : []);
    const currentRecord = [...job.results].reverse().find(item =>
        currentNumbers.includes(item.episode)
        && !['completed', 'failed', 'cancelled', 'skipped', 'external_handoff'].includes(item.status)
    );
    $('status').textContent = currentRecord?.hostMessage
        || job.abortReason
        || (currentNumbers.length
            ? `Processing episode${currentNumbers.length > 1 ? 's' : ''} ${currentNumbers.join(' and ')}`
            : `${job.results.filter(r => r.status==='completed').length} browser downloads completed, ${job.results.filter(r => r.status==='external_handoff').length} sent to IDM, ${failed} failed`);
    const pendingDownloads = job.results.some(item => item.status === 'downloading');
    $('stopBtn').disabled = !pendingDownloads && !['queued', 'running', 'pausing', 'paused', 'stopping'].includes(job.status);
    $('pauseBtn').disabled = !['queued', 'running'].includes(job.status);
    $('resumeBtn').disabled = job.status !== 'paused';
    $('skipBtn').disabled = !job.currentEpisode || !['running', 'pausing'].includes(job.status);
    $('retryBtn').disabled = failed === 0 || pendingDownloads || ['queued', 'running', 'pausing', 'paused', 'stopping'].includes(job.status);
    $('newBtn').disabled = pendingDownloads || ['queued', 'running', 'pausing', 'stopping'].includes(job.status);
    // Only show the controls that do something right now.
    for (const id of ['pauseBtn', 'skipBtn', 'stopBtn', 'resumeBtn', 'retryBtn', 'newBtn']) $(id).hidden = $(id).disabled;

    const resultsByEpisode = new Map(job.results.map(item => [item.episode, item]));
    $('episodeResults').innerHTML = job.episodes.map(episode => {
        const item = resultsByEpisode.get(episode.number);
        const status = item?.status || (currentNumbers.includes(episode.number) ? 'active' : 'queued');
        const detail = item
            ? [item.actualHost, item.actualQuality, item.reason || item.hostMessage].filter(Boolean).join(' · ')
            : '';
        const labels = {external_handoff:'Sent to IDM (unverified)',preparing_download:'Preparing…',completed:'Completed',waiting_for_download:'Waiting…',waiting_for_verification:'Needs you: solve the check',downloading:'Downloading',queued:'Queued'};
        const done = ['completed','external_handoff'].includes(status);
        const files = status === 'completed' && item?.downloadId ? fileButtons(`data-download-id="${Number(item.downloadId)}"`) : '';
        return `<div class="result-row"><div class="episode-glyph">▷</div><div class="download-detail"><strong>Episode ${escapeHtml(episode.number)}</strong><small>${escapeHtml(detail || 'Waiting in queue')}</small>${files}</div><div class="download-state ${done ? 'done' : status === 'failed' ? 'failed' : ''}">${status==='completed' ? '✓ ' : status==='external_handoff' ? '↗ ' : ''}${escapeHtml(labels[status] || status.replaceAll('_',' '))}</div></div>`;
    }).join('');
    updateElapsed();
    showAutoRetry(job).catch(() => {});
    if(typeof renderAdvancedDownloads==='function') renderAdvancedDownloads(job);
}

async function showAutoRetry(job) {
    const { animeOrbitAutoRetry: plan } = await chrome.storage.local.get('animeOrbitAutoRetry');
    if (!plan || plan.jobId !== job.id || currentJob?.id !== job.id) return;
    const time = new Date(plan.at).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    $('status').textContent += ` · Failed episodes retry automatically at ${time}.`;
}

function updateElapsed() {
    if (!currentJob?.createdAt) {
        $('elapsed').textContent = '';
        return;
    }
    const end = currentJob.finishedAt ? Date.parse(currentJob.finishedAt) : Date.now();
    const seconds = Math.max(0, Math.floor((end - Date.parse(currentJob.createdAt)) / 1000));
    $('elapsed').textContent = `Elapsed: ${Math.floor(seconds / 60)}m ${seconds % 60}s`;
}

$('episodeMode').addEventListener('change', () => {
    const mode = $('episodeMode').value;
    $('rangeFields').hidden = mode === 'all';
    $('toField').hidden = mode === 'single';
});

$('startBtn').addEventListener('click', async () => {
    try {
        const episodes=selectedEpisodes();
        if(typeof confirmDownloadDuplicates==='function' && !await confirmDownloadDuplicates(episodes)) return;
        const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
        const hostPriority = [...new Set(
            $('hostOrder').value.split(',')
                .map(item => normalizeHostLabel(item))
                .filter(item => HOST_PRIORITY.includes(item))
        )];
        const preferences = {
            quality: $('quality').value,
            host: $('host').value,
            version: $('version').value,
            language: $('language').value,
            downloadManager: $('downloadManager').value,
            fallbackMode: $('fallbackMode').value,
            hostOrder: hostPriority.join(', '),
            organizeFiles: $('organizeFiles').checked,
            concurrency: savedPrefs.concurrency || 1
        };
        savedPrefs = preferences;
        await chrome.storage.local.set({ [PREFS_KEY]: preferences });
        const response = await chrome.runtime.sendMessage({
            type: 'START_JOB',
            sourceTabId: tab.id,
            episodes,
            title: pageData?.title || '',
            options: {
                quality: $('quality').value,
                host: $('host').value,
                version: $('version').value || null,
                lang: $('language').value || null,
                downloadManager: $('downloadManager').value,
                fallbackMode: $('fallbackMode').value,
                hostPriority,
                organizeFiles: $('organizeFiles').checked,
                concurrency: savedPrefs.concurrency || 1
            }
        });
        if (!response?.ok) throw new Error(response?.error || 'Could not start job');
        renderJob(response.job);
    } catch (error) {
        $('hint').textContent = error.message;
    }
});

$('stopBtn').addEventListener('click', () => chrome.runtime.sendMessage({ type: 'STOP_JOB' }));
$('pauseBtn').addEventListener('click', () => chrome.runtime.sendMessage({ type: 'PAUSE_JOB' }));
$('resumeBtn').addEventListener('click', async () => {
    const response = await chrome.runtime.sendMessage({ type: 'RESUME_JOB' });
    if (response?.ok) renderJob(response.job);
});
$('skipBtn').addEventListener('click', () => chrome.runtime.sendMessage({ type: 'SKIP_CURRENT' }));
$('retryBtn').addEventListener('click', async () => {
    const response = await chrome.runtime.sendMessage({ type: 'RETRY_FAILED' });
    if (response?.ok) renderJob(response.job);
});
$('copyBtn').addEventListener('click', async () => {
    if (!currentJob) return;
    await navigator.clipboard.writeText(JSON.stringify(currentJob, null, 2));
    $('status').textContent = 'Report copied to clipboard';
});
async function loadPageData() {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (!tab) return;
    pageData = await inspectCurrentPage(tab.id);
    if (!pageData) {
        $('hint').textContent = 'No WitAnime episode list was found on this page.';
        return;
    }
    populateOptions(pageData);
}

$('newBtn').addEventListener('click', async () => {
    const response = await chrome.runtime.sendMessage({ type: 'CLEAR_JOB' });
    if (!response?.ok) {
        $('status').textContent = response?.error || 'Could not clear the current job';
        return;
    }
    currentJob = null;
    $('setupPanel').style.display = '';
    $('progressPanel').style.display = 'none';
    if (!pageData) await loadPageData();
});

// ---- S9 Open file / Show in folder ---------------------------------------
// Buttons carry data-file="open|show" plus data-download-id or
// data-episode-url (looked up in the current job and job history).
function fileButtons(attributes) {
    return `<span class="file-actions"><button type="button" class="secondary file-btn" data-file="open" ${attributes} title="Play the downloaded file">▶ Play</button>`
        + `<button type="button" class="secondary file-btn" data-file="show" ${attributes} title="Show the file in its folder">📁 Folder</button></span>`;
}
async function findDownloadId(episodeUrl) {
    const stored = await chrome.storage.local.get(['autoDownloaderJob', 'autoDownloaderHistory']);
    const records = [stored.autoDownloaderJob, ...(stored.autoDownloaderHistory || [])]
        .filter(Boolean).flatMap(job => job.results || []);
    return records.find(record => record.episodeUrl === episodeUrl && record.status === 'completed' && record.downloadId)?.downloadId || null;
}
document.addEventListener('click', async event => {
    const button = event.target.closest('[data-file]');
    if (!button) return;
    const report = text => {
        const target = button.closest('dialog')?.querySelector('[role="status"]') || $('status') || $('trackerHint');
        if (target) target.textContent = text;
    };
    try {
        const id = Number(button.dataset.downloadId) || await findDownloadId(button.dataset.episodeUrl);
        if (!id) throw new Error('No browser download is recorded for this episode (IDM downloads are not tracked).');
        const [item] = await chrome.downloads.search({ id });
        if (!item || !item.exists || item.state !== 'complete') throw new Error('The file was moved or deleted.');
        if (button.dataset.file === 'open') await chrome.downloads.open(id);
        else chrome.downloads.show(id);
    } catch (error) {
        report(error.message);
    }
});

function escapeHtml(value) {
    return String(value ?? '').replace(/[&<>'"]/g, character => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;'
    })[character]);
}

async function loadHistory() {
    const response = await chrome.runtime.sendMessage({ type: 'GET_HISTORY' }).catch(() => null);
    const history = response?.history || [];
    $('historyList').innerHTML = history.length
        ? history.map(item => {
            const completed = item.results?.filter(result =>
                ['completed', 'external_handoff'].includes(result.status)
            ).length || 0;
            const failed = item.results?.filter(result => result.status === 'failed').length || 0;
            return `<div class="history-item">${escapeHtml(new Date(item.createdAt).toLocaleString())} · ${completed}/${item.episodes?.length || 0} completed or handed off${failed ? ` · ${failed} failed` : ''}</div>`;
        }).join('')
        : 'No job history yet.';
}

async function renderWaiting() {
    const waiting = (await chrome.storage.local.get('autoDownloaderWaiting')).autoDownloaderWaiting || [];
    $('waitingPanel').hidden = !waiting.length;
    $('waitingList').innerHTML = waiting.map((request, index) => {
        const numbers = (request.episodes || []).map(episode => episode.number);
        const label = numbers.length === 1 ? `episode ${numbers[0]}` : `${numbers.length} episodes (${numbers[0]}–${numbers.at(-1)})`;
        return `<div class="waiting-row"><span>${index + 1}. ${escapeHtml(request.title || 'Anime')} · ${escapeHtml(label)}</span>`
            + `<button class="secondary" data-waiting-remove="${index}" data-queued-at="${Number(request.queuedAt) || ''}" aria-label="Remove from waiting list">✕</button></div>`;
    }).join('');
    const idle = !currentJob || !['queued', 'running', 'pausing', 'paused', 'stopping'].includes(currentJob.status);
    $('waitingStartBtn').hidden = !waiting.length || !idle;
    const settings = validateOrbitSettings((await chrome.storage.local.get('animeOrbitSettings')).animeOrbitSettings);
    $('waitingHint').textContent = waiting.length && !inDownloadWindow(settings)
        ? `Waiting for your download window: starts at ${nextWindowStart(settings).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}. “Start now” skips the wait.`
        : 'Requests from WitAnime pages and “Download next” start one after another.';
}
$('waitingList').addEventListener('click', async event => {
    const button = event.target.closest('[data-waiting-remove]');
    if (!button) return;
    const queuedAt = Number(button.dataset.queuedAt) || undefined;
    const response = await chrome.runtime.sendMessage({ type: 'WAITING_REMOVE', index: Number(button.dataset.waitingRemove), queuedAt })
        .catch(error => ({ ok: false, error: error.message }));
    if (!response?.ok) {
        $('status').textContent = response?.error || 'Could not remove the request';
        renderWaiting();
    }
});
$('waitingStartBtn').addEventListener('click', async () => {
    const response = await chrome.runtime.sendMessage({ type: 'WAITING_START' });
    if (!response?.ok) $('status').textContent = response?.error || 'Could not start the waiting list';
});
chrome.storage.onChanged.addListener((changes, area) => {
    if (area === 'local' && changes.autoDownloaderWaiting) renderWaiting();
});

$('clearHistoryBtn').addEventListener('click', async () => {
    await chrome.runtime.sendMessage({ type: 'CLEAR_HISTORY' });
    await loadHistory();
});

chrome.runtime.onMessage.addListener(message => {
    if (message.type === 'JOB_UPDATED') {
        renderJob(message.job);
        renderWaiting();
        if (['completed', 'cancelled', 'failed'].includes(message.job.status)) loadHistory();
    }
});

(async function initialize() {
    savedPrefs = (await chrome.storage.local.get(PREFS_KEY))[PREFS_KEY] || {};
    $('hostOrder').value = savedPrefs.hostOrder || '';
    renderHostOrder([]);
    await loadHistory();
    renderWaiting().catch(() => {});
    const existing = await chrome.runtime.sendMessage({ type: 'GET_JOB' }).catch(() => null);
    if (
        existing?.job
        && (
            existing.job.results?.length
            || ['queued', 'running', 'pausing', 'paused', 'stopping'].includes(existing.job.status)
        )
    ) {
        renderJob(existing.job);
        return;
    }
    await loadPageData().catch(error => { $('hint').textContent = error.message; });
})();

setInterval(updateElapsed, 1000);
