// S11: a Follow chip on every anime card of WitAnime's schedule page.
(function () {
    const style = document.createElement('style');
    style.textContent = `
      .ao-follow-host { position:relative; }
      .ao-follow-poster > .ao-follow { top:auto; bottom:8px; right:8px; }
      .ao-follow { position:absolute; top:6px; right:6px; z-index:20; padding:3px 9px; border:0; border-radius:999px;
        font:700 11px/1.5 -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif; color:#fff; cursor:pointer;
        background:linear-gradient(120deg,#a078ff,#7044ef); box-shadow:0 3px 10px rgba(0,0,0,.35); direction:ltr; }
      .ao-follow:hover { filter:brightness(1.12); }
      .ao-follow:focus-visible { outline:2px solid #c8b7ff; outline-offset:2px; }
      .ao-follow.is-following { color:#0c1222; background:#56dfaa; cursor:default; }
      .ao-follow:disabled:not(.is-following) { opacity:.6; cursor:progress; }`;
    document.head.append(style);

    let followed = new Set();
    const canonical = href => {
        try {
            const url = new URL(href, location.href);
            return /^\/anime\/[^/]+\/?$/.test(url.pathname) ? url.origin + url.pathname.replace(/\/$/, '') : null;
        } catch { return null; }
    };

    function paint(button, url) {
        const isFollowing = followed.has(url);
        button.classList.toggle('is-following', isFollowing);
        button.textContent = isFollowing ? '✓ Following' : '＋ Follow';
        button.disabled = isFollowing;
        button.setAttribute('aria-label', `${isFollowing ? 'Following' : 'Follow'} ${button.dataset.title}`);
    }

    function decorate() {
        const cards = document.querySelectorAll('section[aria-labelledby^="schedule-"] a[href*="/anime/"]');
        for (const link of cards) {
            const url = canonical(link.href);
            // Day view: cards share one grid parent, and the poster box carries
            // WitAnime's own badges at the top, so the chip goes at its bottom.
            const poster = link.querySelector(':scope > div.relative');
            const host = poster || link;
            if (!url || host.querySelector(':scope > .ao-follow')) continue;
            host.classList.add('ao-follow-host', poster ? 'ao-follow-poster' : 'ao-follow-card');
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'ao-follow';
            button.dataset.url = url;
            button.dataset.title = link.querySelector('figcaption')?.textContent.trim() || 'anime';
            paint(button, url);
            button.addEventListener('click', async event => {
                event.preventDefault();
                event.stopPropagation();
                button.disabled = true;
                button.textContent = 'Following…';
                try {
                    const response = await chrome.runtime.sendMessage({ type: 'FOLLOW_URL', url });
                    if (!response?.ok) throw new Error(response?.error || 'Could not follow');
                    followed.add(url);
                } catch (error) {
                    button.title = error.message;
                    button.disabled = false;
                }
                document.querySelectorAll(`.ao-follow[data-url="${CSS.escape(url)}"]`).forEach(item => paint(item, url));
            });
            host.append(button);
        }
    }

    chrome.runtime.sendMessage({ type: 'TRACKER_FOLLOWED_URLS' }).then(response => {
        followed = new Set(response?.urls || []);
        decorate();
    }).catch(() => decorate());
})();
