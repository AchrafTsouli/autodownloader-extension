// Anime Orbit dock on WitAnime pages: follow, download, and watched progress
// without opening the extension popup. Styled like the popup (orbit.css).
// Runs in the isolated world; witanime-schedule.js is loaded before it.
(function () {
    if (window.top !== window || document.getElementById('anime-orbit-dock')) return;

    const parts = location.pathname.split('/').filter(Boolean);
    const isMovie = parts[0] === 'movie' || (parts[0] === 'watch' && parts[1] === 'movie');
    const slug = isMovie ? parts.at(-1) : parts[1];
    const episodeNumber = parts[0] === 'watch' && !isMovie ? Number.parseInt(parts[2], 10) : null;
    const isEpisodePage = Number.isInteger(episodeNumber);
    if (!slug || !['anime', 'watch', 'movie'].includes(parts[0])) return;
    // /watch/download-gate/…, /watch/app-webview etc. are not episode pages.
    if (parts[0] === 'watch' && !isMovie && !isEpisodePage) return;

    const animeUrl = `${location.origin}/anime/${slug}`;
    const episodeUrl = number => `${location.origin}/watch/${slug}/${number}`;
    // Seconds this episode was open and visible, kept across page reloads.
    const seenKey = `animeOrbitSeen:${slug}:${episodeNumber}`;
    let state = { item: null, autoWatch: true, theme: 'dark', loaded: false };
    let busy = false;
    let seen = Number(sessionStorage.getItem(seenKey)) || 0;

    // ---- Page reading ---------------------------------------------------
    function pageTitle() {
        const linked = document.querySelector(`h1 a[href$="/anime/${slug}"]`);
        const text = (linked || document.querySelector('h1'))?.textContent.trim();
        return text || slug.split('-').map(w => w && w[0].toUpperCase() + w.slice(1)).join(' ');
    }

    function pageEpisodes() {
        const found = new Map();
        for (const link of document.querySelectorAll('a[href]')) {
            try {
                const url = new URL(link.href, location.href);
                const route = url.pathname.match(/^\/watch\/([^/]+)\/(\d+)\/?$/);
                if (url.origin === location.origin && route?.[1] === slug) found.set(Number(route[2]), url.origin + url.pathname);
            } catch {}
        }
        if (isEpisodePage && !found.has(episodeNumber)) found.set(episodeNumber, episodeUrl(episodeNumber));
        return [...found].sort((a, b) => a[0] - b[0]).map(([number, url]) => ({ number, url }));
    }

    function movieUrl() {
        if (parts[0] === 'watch') return location.origin + location.pathname;
        const watch = [...document.querySelectorAll('a[href]')].find(link => {
            try { return new URL(link.href).pathname === `/watch/movie/${slug}`; } catch { return false; }
        });
        return watch?.href || location.href;
    }

    function currentSeason() {
        const now = new Date();
        return { season: ['Winter', 'Spring', 'Summer', 'Fall'][Math.floor(now.getMonth() / 3)], year: now.getFullYear() };
    }

    const neededSeconds = () => Math.max(120, Math.round((state.item?.episodeMinutes || 24) * 60 * 0.6));
    const isWatched = () => Boolean(state.item?.watchedEpisodes.includes(episodeNumber));

    // ---- UI -------------------------------------------------------------
    const LOGO = '<svg viewBox="0 0 128 128" aria-hidden="true"><circle cx="62" cy="65" r="39" fill="none" stroke="#b79aff" stroke-width="7"/><ellipse cx="62" cy="69" rx="54" ry="20" transform="rotate(-30 62 69)" fill="none" stroke="#9670f5" stroke-width="6"/><path d="M51 44L82 65 51 86Z" fill="#f8f5ff"/><circle cx="108" cy="16" r="10" fill="#56dfaa"/></svg>';
    const host = document.createElement('div');
    host.id = 'anime-orbit-dock';
    host.dir = 'ltr';
    const root = host.attachShadow({ mode: 'closed' });
    root.innerHTML = `
<style>
  :host { all: initial; }
  .wrap {
    /* Same tokens as orbit.css */
    --accent:#8b5cf6; --accent-dark:#6438db; --success:#56dfaa; --danger:#db4667;
    --text:#f2efff; --muted:#aaa6c8; --bg:#0c1222; --card:#141c30; --border:#2b3450;
    --raised:#202a42; --glow:rgba(112,68,239,.35);
    position:fixed; right:20px; bottom:20px; z-index:2147483646;
    font:13px/1.45 -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif; color:var(--text);
  }
  .wrap.light { --text:#182137; --muted:#53617d; --bg:#f2f4fc; --card:#fff; --border:#ccd3e5; --raised:#e3e7f4; --glow:rgba(112,68,239,.18); }
  * { box-sizing:border-box; }
  [hidden] { display:none !important; }

  /* Collapsed: a round orbit button */
  .fab { all:unset; position:relative; display:grid; place-items:center; width:52px; height:52px; border-radius:50%; cursor:pointer;
    background:radial-gradient(circle at 30% 25%,#1c2040,var(--bg) 75%); border:1px solid var(--border);
    box-shadow:0 10px 28px rgba(0,0,0,.45),0 0 0 4px var(--glow); transition:transform .15s; }
  .fab:hover { transform:scale(1.06); }
  .fab svg { width:30px; height:30px; }
  .fab .dot { position:absolute; top:3px; right:3px; width:11px; height:11px; border-radius:50%; background:var(--success); border:2px solid var(--bg); }

  /* Expanded card */
  .card { width:292px; border:1px solid var(--border); border-radius:16px; overflow:hidden;
    background:radial-gradient(ellipse at top left,#1c2040,var(--bg) 70%);
    box-shadow:0 18px 44px rgba(0,0,0,.5),0 0 0 1px rgba(139,92,246,.12); animation:pop .18s ease-out; }
  .light .card { background:var(--bg); box-shadow:0 18px 44px rgba(24,33,55,.18); }
  @keyframes pop { from { opacity:0; transform:translateY(8px) scale(.98); } }
  .head { display:flex; align-items:center; gap:10px; padding:14px 14px 10px; }
  .head svg { width:30px; height:30px; flex-shrink:0; }
  .head .titles { flex:1; min-width:0; }
  .head strong { display:block; font-size:15px; letter-spacing:-.3px; }
  .head small { display:block; color:var(--muted); font-size:11px; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
  .icon { all:unset; display:grid; place-items:center; width:28px; height:28px; border-radius:8px; color:var(--muted); cursor:pointer; font-size:16px; }
  .icon:hover { background:var(--raised); color:var(--text); }
  .body { display:grid; gap:10px; padding:0 14px 14px; }

  button.btn { all:unset; display:flex; align-items:center; justify-content:center; gap:7px; padding:10px 12px; border-radius:10px;
    font-weight:700; font-size:12.5px; color:#fff; cursor:pointer; text-align:center;
    background:linear-gradient(120deg,#a078ff,#7044ef); transition:filter .15s; }
  button.btn:hover:not(:disabled) { filter:brightness(1.12); }
  button.btn.secondary { background:var(--raised); color:var(--text); border:1px solid var(--border); }
  button.btn:disabled { opacity:.5; cursor:default; }
  button:focus-visible, .icon:focus-visible, .fab:focus-visible { outline:2px solid #c8b7ff; outline-offset:2px; }
  .row { display:flex; gap:8px; }
  .row > * { flex:1; }

  .pill { display:inline-flex; align-items:center; gap:6px; padding:4px 9px; border-radius:999px; font-size:11px; font-weight:700;
    color:var(--success); background:rgba(86,223,170,.12); border:1px solid rgba(86,223,170,.3); }

  /* Watch progress */
  .watch { padding:11px 12px; border:1px solid var(--border); border-radius:12px; background:var(--card); }
  .watch-top { display:flex; justify-content:space-between; align-items:baseline; gap:8px; margin-bottom:8px; }
  .watch-top strong { font-size:13px; }
  .watch-top span { color:var(--muted); font-size:11px; }
  .track { height:6px; border-radius:6px; background:var(--raised); overflow:hidden; }
  .bar { height:100%; width:0; border-radius:6px; background:linear-gradient(90deg,#8b5cf6,#bda1ff); transition:width .4s; }
  .bar.done { background:var(--success); }
  .watch p { margin:8px 0 0; color:var(--muted); font-size:11px; }
  .watch .links { display:flex; gap:12px; margin-top:8px; }
  .link { all:unset; cursor:pointer; color:#bda1ff; font-size:11.5px; font-weight:700; }
  .light .link { color:var(--accent-dark); }
  .link:hover { text-decoration:underline; }

  /* Download chooser */
  .chooser { display:grid; gap:8px; padding:10px; border:1px solid var(--border); border-radius:12px; background:var(--card); }
  .segments { display:flex; gap:4px; padding:4px; border:1px solid var(--border); border-radius:10px; }
  .segments button { all:unset; flex:1; text-align:center; padding:6px 4px; border-radius:7px; font-size:11.5px; color:var(--muted); cursor:pointer; }
  .segments button[aria-pressed="true"] { background:#7044ef; color:#fff; font-weight:700; }
  input { width:100%; padding:8px 9px; color:var(--text); background:var(--bg); border:1px solid var(--border); border-radius:8px; font:inherit; }
  input:focus { outline:none; border-color:var(--accent); }

  /* S7 dragging */
  .head { cursor:grab; touch-action:none; user-select:none; }
  .dragging .head, .dragging .fab { cursor:grabbing; }
  .dragging .card { animation:none; }

  /* S6 earlier-episodes prompt */
  .prompt { display:flex; flex-wrap:wrap; align-items:center; gap:4px 12px; margin-top:9px; padding-top:9px; border-top:1px solid var(--border); font-size:11.5px; }
  .prompt span { flex-basis:100%; color:var(--text); }

  /* S5 live download progress */
  .job { padding:10px 12px; border:1px solid var(--border); border-radius:12px; background:var(--card); }
  .job .watch-top { margin-bottom:7px; }
  .job p { margin:7px 0 0; color:var(--muted); font-size:11px; }
  .job.failed .bar { background:var(--danger); }

  .msg { min-height:0; color:var(--muted); font-size:11.5px; }
  .msg:empty { display:none; }
  .msg.error { color:var(--danger); }
  .msg.ok { color:var(--success); }
</style>
<div class="wrap" id="wrap">
  <button class="fab" id="fab" aria-label="Open Anime Orbit" hidden>${LOGO}<span class="dot" id="fabDot" hidden></span></button>
  <section class="card" id="card" aria-label="Anime Orbit">
    <div class="head">
      ${LOGO}
      <div class="titles"><strong>Anime Orbit</strong><small id="subtitle"></small></div>
      <button class="icon" id="minimize" aria-label="Minimize">–</button>
    </div>
    <div class="body">
      <div class="row" id="followRow">
        <button class="btn secondary" id="follow">＋ Follow this anime</button>
        <span class="pill" id="following" hidden>● Following</span>
      </div>

      <div class="watch" id="watch" hidden>
        <div class="watch-top"><strong id="watchTitle"></strong><span id="watchTime"></span></div>
        <div class="track"><div class="bar" id="watchBar"></div></div>
        <p id="watchHint"></p>
        <div class="links"><button class="link" id="markNow">Mark watched now</button></div>
        <div class="prompt" id="earlier" hidden>
          <span id="earlierText"></span>
          <button class="link" id="earlierYes">Yes, mark them</button>
          <button class="link" id="earlierNo">No thanks</button>
        </div>
      </div>

      <div class="row" id="navRow" hidden>
        <button class="btn secondary" id="continueBtn" hidden></button>
        <button class="btn secondary" id="nextBtn" hidden>Next episode ▶</button>
      </div>

      <button class="btn" id="downloadOne" hidden></button>
      <button class="btn" id="downloadMenu" hidden>⬇ Download episodes…</button>
      <div class="chooser" id="chooser" hidden>
        <div class="segments" role="group" aria-label="Which episodes">
          <button data-mode="all" aria-pressed="true">All</button>
          <button data-mode="unwatched" aria-pressed="false" hidden>Unwatched</button>
          <button data-mode="range" aria-pressed="false">Range</button>
        </div>
        <div class="row" id="range" hidden>
          <input id="from" type="number" min="1" aria-label="From episode">
          <input id="to" type="number" min="1" aria-label="To episode">
        </div>
        <button class="btn" id="start">Start download</button>
      </div>
      <div class="job" id="job" hidden aria-live="polite">
        <div class="watch-top"><strong id="jobTitle"></strong><span id="jobCount"></span></div>
        <div class="track"><div class="bar" id="jobBar"></div></div>
        <p id="jobStatus"></p>
      </div>
      <div class="msg" id="msg" role="status" aria-live="polite"></div>
    </div>
  </section>
</div>`;
    const $ = id => root.getElementById(id);
    let mode = 'all';

    function say(text, kind = '') {
        $('msg').textContent = text;
        $('msg').className = `msg ${kind}`;
    }

    function setCollapsed(collapsed, remember = true) {
        $('card').hidden = collapsed;
        $('fab').hidden = !collapsed;
        if (remember) chrome.storage.local.set({ orbitDockCollapsed: collapsed }).catch(() => {});
        (collapsed ? $('fab') : $('minimize')).focus({ preventScroll: true });
    }
    $('minimize').addEventListener('click', () => setCollapsed(true));
    $('fab').addEventListener('click', () => { if (!dragMoved) setCollapsed(false); });

    // ---- S7 Draggable dock (header or round button; double-click resets) --
    const wrap = $('wrap');
    let dragMoved = false;
    function placeDock(position) {
        // Stored as distance from the right/bottom edges, so it survives resizing.
        const box = wrap.getBoundingClientRect();
        const right = Math.min(Math.max(8, position.right), Math.max(8, innerWidth - box.width - 8));
        const bottom = Math.min(Math.max(8, position.bottom), Math.max(8, innerHeight - box.height - 8));
        wrap.style.right = `${right}px`;
        wrap.style.bottom = `${bottom}px`;
        return { right, bottom };
    }
    function makeDraggable(handle) {
        handle.addEventListener('pointerdown', event => {
            if (event.button !== 0 || event.target.closest('#minimize')) return;
            const start = { x: event.clientX, y: event.clientY, right: parseFloat(wrap.style.right) || 20, bottom: parseFloat(wrap.style.bottom) || 20 };
            dragMoved = false;
            handle.setPointerCapture(event.pointerId);
            const move = moveEvent => {
                const dx = moveEvent.clientX - start.x, dy = moveEvent.clientY - start.y;
                if (!dragMoved && Math.hypot(dx, dy) < 5) return;
                dragMoved = true;
                wrap.classList.add('dragging');
                placeDock({ right: start.right - dx, bottom: start.bottom - dy });
            };
            const end = () => {
                handle.removeEventListener('pointermove', move);
                wrap.classList.remove('dragging');
                if (dragMoved) {
                    chrome.storage.local.set({ orbitDockPosition: { right: parseFloat(wrap.style.right), bottom: parseFloat(wrap.style.bottom) } }).catch(() => {});
                    setTimeout(() => { dragMoved = false; }, 0);
                }
            };
            handle.addEventListener('pointermove', move);
            handle.addEventListener('pointerup', end, { once: true });
            handle.addEventListener('pointercancel', end, { once: true });
        });
        handle.addEventListener('dblclick', event => {
            if (event.target.closest('#minimize')) return;
            placeDock({ right: 20, bottom: 20 });
            chrome.storage.local.remove('orbitDockPosition').catch(() => {});
        });
    }
    makeDraggable(root.querySelector('.head'));
    makeDraggable($('fab'));
    addEventListener('resize', () => placeDock({ right: parseFloat(wrap.style.right) || 20, bottom: parseFloat(wrap.style.bottom) || 20 }));

    // ---- S6 "Also mark earlier episodes?" ----------------------------------
    const earlierKey = `animeOrbitEarlierDismissed:${slug}:${episodeNumber}`;
    function earlierUnwatched() {
        if (!state.item || !isWatched()) return [];
        return (state.item.knownEpisodes || []).filter(n => n < episodeNumber && !state.item.watchedEpisodes.includes(n));
    }
    function renderEarlier() {
        const earlier = earlierUnwatched();
        const dismissed = sessionStorage.getItem(earlierKey) === '1';
        $('earlier').hidden = !earlier.length || dismissed;
        if (!earlier.length) return;
        const range = earlier.length === 1 ? `episode ${earlier[0]}` : `${earlier.length} earlier episodes (${earlier[0]}–${earlier.at(-1)})`;
        $('earlierText').textContent = `Also mark ${range} as watched?`;
    }
    $('earlierYes').addEventListener('click', async () => {
        try {
            const episodes = [...new Set([...state.item.watchedEpisodes, ...earlierUnwatched()])].sort((a, b) => a - b);
            const response = await send({ type: 'TRACKER_UPDATE', id: state.item.id, action: 'episodes_set', episodes });
            if (!response.ok) throw new Error(response.error);
            await refreshState(); render();
            say('Earlier episodes marked watched.', 'ok');
        } catch (error) { say(error.message, 'error'); }
    });
    $('earlierNo').addEventListener('click', () => {
        try { sessionStorage.setItem(earlierKey, '1'); } catch {}
        renderEarlier();
    });

    // ---- S4 Next episode / Continue -----------------------------------------
    function renderNav() {
        const numbers = pageEpisodes().map(e => e.number);
        const next = isEpisodePage && numbers.includes(episodeNumber + 1) ? episodeNumber + 1 : null;
        let resume = null;
        if (!isEpisodePage && !isMovie && state.item) {
            resume = numbers.find(n => !state.item.watchedEpisodes.includes(n)) ?? null;
        }
        $('nextBtn').hidden = next === null;
        $('continueBtn').hidden = resume === null;
        if (resume !== null) $('continueBtn').textContent = `▶ Continue: episode ${resume}`;
        $('navRow').hidden = next === null && resume === null;
        $('nextBtn').onclick = () => { location.href = episodeUrl(next); };
        $('continueBtn').onclick = () => { location.href = episodeUrl(resume); };
    }

    // ---- M2 Watched / downloaded badges on the site's episode list ----------
    // Lives in the page (not the dock's shadow DOM), with an "ao-" prefix.
    let downloadedEpisodes = new Set();
    const badgeStyle = document.createElement('style');
    badgeStyle.textContent = `
      .ao-ep { position:relative !important; }
      .ao-ep-badges { position:absolute; top:5px; right:5px; z-index:4; display:flex; gap:3px; pointer-events:none; direction:ltr; }
      .ao-ep-badges span { min-width:19px; height:19px; padding:0 5px; border-radius:999px; text-align:center;
        font:800 11px/19px -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif; box-shadow:0 2px 6px rgba(0,0,0,.4); }
      .ao-ep-badges .ao-watched { color:#0c1222; background:#56dfaa; }
      .ao-ep-badges .ao-downloaded { color:#fff; background:linear-gradient(120deg,#a078ff,#7044ef); }`;
    document.head.append(badgeStyle);

    function decorateEpisodes() {
        const watched = new Set(state.item?.watchedEpisodes || []);
        for (const link of document.querySelectorAll('[data-episode-list] a[href]')) {
            let number;
            try {
                const route = new URL(link.href).pathname.match(/^\/watch\/([^/]+)\/(\d+)\/?$/);
                if (route?.[1] !== slug) continue;
                number = Number(route[2]);
            } catch { continue; }
            const key = `${watched.has(number) ? 'w' : ''}${downloadedEpisodes.has(number) ? 'd' : ''}`;
            if ((link.dataset.aoBadges ?? '') === key) continue; // unchanged: avoid mutation loops
            link.dataset.aoBadges = key;
            link.classList.add('ao-ep');
            link.querySelector(':scope > .ao-ep-badges')?.remove();
            if (!key) continue;
            const badges = document.createElement('span');
            badges.className = 'ao-ep-badges';
            badges.innerHTML = (key.includes('w') ? '<span class="ao-watched" title="Watched">✓</span>' : '')
                + (key.includes('d') ? '<span class="ao-downloaded" title="Downloaded">⬇</span>' : '');
            badges.setAttribute('aria-label', [key.includes('w') && 'watched', key.includes('d') && 'downloaded'].filter(Boolean).join(', '));
            link.append(badges);
        }
    }
    async function refreshDownloaded() {
        if (isMovie) return;
        const response = await send({ type: 'EPISODE_DOWNLOADS', slug }).catch(() => null);
        if (response?.ok) downloadedEpisodes = new Set(response.episodes);
        decorateEpisodes();
    }
    // The site re-renders episode pages/bins; keep badges on new tiles.
    let decorateTimer = null;
    new MutationObserver(() => {
        clearTimeout(decorateTimer);
        decorateTimer = setTimeout(decorateEpisodes, 250);
    }).observe(document.body, { childList: true, subtree: true });

    // ---- S5 Live download progress ------------------------------------------
    const STATUS_LABELS = {
        extracting: 'reading the episode page', opening_host: 'opening the host', preparing_download: 'preparing the download',
        waiting_for_download: 'waiting for the host', waiting_for_redirect: 'waiting for a redirect',
        waiting_for_verification: 'needs you: solve the check', downloading: 'downloading'
    };
    let job = null, waitingCount = 0;
    function renderJob() {
        const busyJob = job && ['queued', 'running', 'pausing', 'paused', 'stopping', 'failed'].includes(job.status);
        const activeDownloads = job?.results?.some(r => r.status === 'downloading');
        $('job').hidden = !(busyJob || activeDownloads || waitingCount);
        if ($('job').hidden) return;
        const total = job?.episodes?.length || 0;
        const done = (job?.results || []).filter(r => ['completed', 'failed', 'cancelled', 'skipped', 'external_handoff', 'manual_action_required'].includes(r.status)).length;
        const running = job?.currentEpisodes?.length ? job.currentEpisodes : (job?.currentEpisode ? [job.currentEpisode] : []);
        const currents = running.map(number => [...(job?.results || [])].reverse().find(r => r.episode === number)).filter(Boolean);
        $('job').classList.toggle('failed', job?.status === 'failed');
        $('jobTitle').textContent = job?.status === 'paused' ? 'Downloads paused' : job?.status === 'failed' ? 'Downloads stopped' : `⬇ ${job?.title || 'Downloading'}`;
        $('jobCount').textContent = total ? `${done} / ${total}` : '';
        $('jobBar').style.width = `${total ? done / total * 100 : 0}%`;
        const parts = [];
        if (job?.status === 'failed' && job.abortReason) parts.push(job.abortReason);
        else currents.forEach(current => parts.push(`Episode ${current.episode}: ${STATUS_LABELS[current.status] || current.status.replaceAll('_', ' ')}`));
        if (waitingCount) parts.push(`${waitingCount} more waiting`);
        $('jobStatus').textContent = parts.join(' · ');
    }
    chrome.storage.local.get(['autoDownloaderJob', 'autoDownloaderWaiting']).then(stored => {
        job = stored.autoDownloaderJob || null;
        waitingCount = (stored.autoDownloaderWaiting || []).length;
        renderJob();
    }).catch(() => {});
    let refreshTimer = null;
    chrome.storage.onChanged.addListener((changes, area) => {
        if (area !== 'local') return;
        if (changes.autoDownloaderJob) job = changes.autoDownloaderJob.newValue || null;
        if (changes.autoDownloaderWaiting) waitingCount = (changes.autoDownloaderWaiting.newValue || []).length;
        if (changes.autoDownloaderJob || changes.autoDownloaderWaiting) renderJob();
        // A download finished: refresh the ⬇ badges.
        const finished = record => ['completed', 'external_handoff'].includes(record.status);
        if (changes.autoDownloaderJob && (changes.autoDownloaderJob.newValue?.results || []).filter(finished).length
            !== (changes.autoDownloaderJob.oldValue?.results || []).filter(finished).length) refreshDownloaded();
        // Progress changed elsewhere (popup, shortcut, another tab): reload it.
        if (changes.animeOrbitWatchlist || changes.animeOrbitSettings) {
            clearTimeout(refreshTimer);
            refreshTimer = setTimeout(() => refreshState().then(render).catch(() => {}), 300);
        }
    });

    function renderWatch() {
        if (!isEpisodePage) { $('watch').hidden = true; return; }
        $('watch').hidden = false;
        $('watchTitle').textContent = `Episode ${episodeNumber}`;
        const bar = $('watchBar');
        const needed = neededSeconds();
        const links = $('markNow');
        if (!state.loaded) {
            $('watchTime').textContent = '';
            $('watchHint').textContent = 'Loading your progress…';
            links.hidden = true;
            return;
        }
        if (!state.item) {
            bar.style.width = '0%'; bar.classList.remove('done');
            $('watchTime').textContent = '';
            $('watchHint').textContent = 'Follow this anime to track the episodes you watch.';
            links.hidden = true;
            return;
        }
        links.hidden = false;
        if (isWatched()) {
            bar.style.width = '100%'; bar.classList.add('done');
            $('watchTime').textContent = '✓ Watched';
            $('watchHint').textContent = 'Saved to your Anime Orbit progress.';
            links.textContent = 'Mark unwatched';
            renderEarlier();
            return;
        }
        $('earlier').hidden = true;
        bar.classList.remove('done');
        links.textContent = 'Mark watched now';
        const minutes = value => Math.floor(value / 60);
        bar.style.width = `${Math.min(100, seen / needed * 100)}%`;
        if (!state.autoWatch) {
            $('watchTime').textContent = '';
            $('watchHint').textContent = 'Automatic tracking is off (Library settings).';
            return;
        }
        $('watchTime').textContent = `${minutes(seen)} / ${minutes(needed)} min`;
        $('watchHint').textContent = !countingAllowed()
            ? 'Starts counting when you press play in the player.'
            : 'Marked watched automatically while this tab stays open. Skipping ahead in the player doesn’t count; use “Mark watched now”.';
    }

    function render() {
        const followed = Boolean(state.item);
        $('wrap').classList.toggle('light', state.theme === 'light');
        $('subtitle').textContent = pageTitle();
        $('followRow').hidden = isMovie;
        $('follow').hidden = followed;
        $('follow').disabled = busy || !state.loaded;
        $('following').hidden = !followed;
        $('fabDot').hidden = !followed;
        $('downloadOne').hidden = !isEpisodePage && !isMovie;
        $('downloadOne').textContent = isMovie ? '⬇ Download movie' : `⬇ Download episode ${episodeNumber}`;
        $('downloadMenu').hidden = isEpisodePage || isMovie;
        root.querySelector('[data-mode="unwatched"]').hidden = !followed;
        for (const id of ['downloadOne', 'downloadMenu', 'start']) $(id).disabled = busy;
        renderWatch();
        renderNav();
        decorateEpisodes();
    }

    // ---- Actions --------------------------------------------------------
    async function send(message) {
        const response = await chrome.runtime.sendMessage(message);
        if (!response) throw new Error('Anime Orbit is not responding; reload this page');
        return response;
    }

    async function refreshState() {
        const response = await send({ type: 'TRACKER_PAGE_STATE', url: animeUrl });
        if (!response.ok) throw new Error(response.error || 'Could not load your library');
        state = { item: isMovie ? null : response.item, autoWatch: response.autoWatch !== false, theme: response.theme || 'dark', loaded: true };
    }

    async function download(episodes) {
        if (!episodes.length) { say('No matching episodes on this page.', 'error'); return; }
        busy = true; render();
        try {
            const request = { type: 'QUICK_DOWNLOAD', episodes, title: pageTitle() };
            let response = await send(request);
            if (response.duplicates?.length) {
                const many = response.duplicates.length > 1;
                if (!confirm(`Episode${many ? 's' : ''} ${response.duplicates.join(', ')} ${many ? 'were' : 'was'} already downloaded. Download again?`)) {
                    say('Nothing started.'); return;
                }
                response = await send({ ...request, force: true });
            }
            if (!response.ok) throw new Error(response.error || 'Could not start the download');
            const count = episodes.length === 1 ? (isMovie ? 'Movie' : `Episode ${episodes[0].number}`) : `${episodes.length} episodes`;
            const at = response.startsAt ? new Date(response.startsAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : null;
            say(response.waiting
                ? (at ? `${count} will download at ${at} (your download window).` : `${count} added to the waiting list (#${response.position}).`)
                : `${count} downloading. Progress is in the extension popup.`, 'ok');
            $('chooser').hidden = true;
        } catch (error) {
            say(error.message, 'error');
        } finally {
            busy = false; render();
        }
    }

    async function markWatched(watched) {
        const response = await send({ type: 'TRACKER_UPDATE', id: state.item.id, action: 'episode_mark', episode: episodeNumber, watched });
        if (!response.ok) throw new Error(response.error);
        await refreshState();
        render();
    }

    $('downloadOne').addEventListener('click', () => download(isMovie
        ? [{ number: 1, url: movieUrl() }]
        : [{ number: episodeNumber, url: episodeUrl(episodeNumber) }]));

    $('downloadMenu').addEventListener('click', () => {
        $('chooser').hidden = !$('chooser').hidden;
        const numbers = pageEpisodes().map(e => e.number);
        if (numbers.length) {
            $('from').placeholder = `From ${numbers[0]}`;
            $('to').placeholder = `To ${numbers.at(-1)}`;
        }
        $('start').textContent = `Download ${numbers.length} episode${numbers.length === 1 ? '' : 's'}`;
    });
    root.querySelector('.segments').addEventListener('click', event => {
        const button = event.target.closest('[data-mode]');
        if (!button) return;
        mode = button.dataset.mode;
        root.querySelectorAll('[data-mode]').forEach(item => item.setAttribute('aria-pressed', String(item === button)));
        $('range').hidden = mode !== 'range';
        $('start').textContent = mode === 'range' ? 'Download range' : `Download ${selectedEpisodes().length} episodes`;
    });

    function selectedEpisodes() {
        let episodes = pageEpisodes();
        if (mode === 'unwatched' && state.item) episodes = episodes.filter(e => !state.item.watchedEpisodes.includes(e.number));
        if (mode === 'range') {
            const from = Number.parseInt($('from').value, 10), to = Number.parseInt($('to').value, 10);
            if (!Number.isInteger(from) || !Number.isInteger(to) || from > to) return null;
            episodes = episodes.filter(e => e.number >= from && e.number <= to);
        }
        return episodes;
    }
    $('start').addEventListener('click', () => {
        const episodes = selectedEpisodes();
        if (!episodes) { say('Enter a range, for example 1 to 12.', 'error'); return; }
        if (episodes.length > 30 && !confirm(`Download ${episodes.length} episodes?`)) return;
        download(episodes);
    });

    $('follow').addEventListener('click', async () => {
        busy = true; render();
        try {
            // Best effort: share the signed-in schedule so the calendar day is right.
            try {
                const html = await (await fetch('/schedule', { credentials: 'same-origin' })).text();
                await send({ type: 'TRACKER_SCHEDULE_SYNC', entries: parseWitAnimeSchedule(html) });
            } catch {}
            const episodes = pageEpisodes();
            const poster = [...document.images].map(image => image.currentSrc || image.src)
                .find(src => src.startsWith(`https://images.${location.hostname.replace(/^www\./, '')}/posters/`))
                || document.querySelector('meta[property="og:image"]')?.content || '';
            const response = await send({ type: 'TRACKER_FOLLOW', item: {
                url: animeUrl, title: pageTitle(), poster,
                description: document.querySelector('meta[name="description"]')?.content || '',
                episodes: episodes.map(e => e.number), latestUrl: episodes.at(-1)?.url, ...currentSeason()
            } });
            if (!response.ok) throw new Error(response.error);
            await refreshState();
            say('Following. New episodes will trigger notifications.', 'ok');
        } catch (error) {
            say(error.message, 'error');
        } finally {
            busy = false; render();
        }
    });

    $('markNow').addEventListener('click', async () => {
        try {
            const watched = !isWatched();
            await markWatched(watched);
            if (!watched) { seen = 0; sessionStorage.removeItem(seenKey); render(); }
            say(watched ? `Episode ${episodeNumber} marked watched.` : `Episode ${episodeNumber} is unwatched again.`, 'ok');
        } catch (error) {
            say(error.message, 'error');
        }
    });

    // ---- Automatic "watched" --------------------------------------------
    // The video plays in a cross-origin frame, so its playback position cannot
    // be read. Count the time this episode page is open and visible instead,
    // but only once the player was started in this tab: pressing the site's
    // play button, clicking in the player, or focusing its video frame. A tab
    // left open on an episode therefore no longer counts as watching it.
    // If the site's player markup changes (no [data-player-frame]), the
    // visible-time rule applies alone, as before.
    const engagedKey = `animeOrbitPlaying:${slug}:${episodeNumber}`;
    let playerEngaged = sessionStorage.getItem(engagedKey) === '1';
    const playerFrame = () => document.querySelector('[data-player-frame]');
    const engagePlayer = () => {
        if (playerEngaged) return;
        playerEngaged = true;
        try { sessionStorage.setItem(engagedKey, '1'); } catch {}
        renderWatch();
    };
    document.addEventListener('click', event => { if (event.target instanceof Element && event.target.closest('[data-player-frame]')) engagePlayer(); }, true);
    // Clicking inside the cross-origin video frame moves focus to it and blurs this window.
    window.addEventListener('blur', () => setTimeout(() => {
        const active = document.activeElement;
        if (active?.tagName === 'IFRAME' && playerFrame()?.contains(active)) engagePlayer();
    }, 0));
    const countingAllowed = () => playerEngaged || !playerFrame();
    let marking = false;
    if (isEpisodePage) setInterval(async () => {
        if (document.visibilityState !== 'visible' || !state.item || !state.autoWatch || isWatched() || marking || !countingAllowed()) return;
        seen += 5;
        try { sessionStorage.setItem(seenKey, String(seen)); } catch {}
        if (seen >= neededSeconds()) {
            marking = true;
            try {
                await markWatched(true);
                say(`✓ Episode ${episodeNumber} marked watched automatically.`, 'ok');
            } catch (error) {
                say(`Could not mark watched: ${error.message}`, 'error');
            } finally {
                marking = false;
            }
        }
        renderWatch();
    }, 5000);

    // ---- Start ----------------------------------------------------------
    (async () => {
        document.documentElement.append(host);
        render();
        const { orbitDockCollapsed, orbitDockPosition } = await chrome.storage.local.get(['orbitDockCollapsed', 'orbitDockPosition']).catch(() => ({}));
        if (orbitDockCollapsed) { $('card').hidden = true; $('fab').hidden = false; }
        if (orbitDockPosition) placeDock(orbitDockPosition);
        try {
            await refreshState();
        } catch (error) {
            state.loaded = true;
            say(error.message, 'error');
        }
        render();
        refreshDownloaded();
    })();
})();
