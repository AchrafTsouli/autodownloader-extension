// Human-in-the-loop verification helper for file-host pages.
// This never interacts with a captcha. It only notices when a site shows an
// "I'm not a robot" check so the background worker can bring the tab to the
// front, notify the user, and hold the download timeout while they solve it.
// When the check is solved (or disappears), it reports that too so the queue
// continues on its own.
(function () {
    if (window.top !== window) return;

    const WIDGETS = [
        'iframe[src*="google.com/recaptcha"]:not([src*="size=invisible"])',
        'iframe[src*="recaptcha.net/recaptcha"]:not([src*="size=invisible"])',
        'iframe[src*="hcaptcha.com"]',
        'iframe[src*="challenges.cloudflare.com"]',
        '.g-recaptcha',
        '.h-captcha',
        '.cf-turnstile',
        '#challenge-form',
        '#challenge-stage',
        '#cf-challenge-running'
    ];
    const RESPONSES = [
        'textarea[name="g-recaptcha-response"]',
        'textarea[name="h-captcha-response"]',
        'input[name="cf-turnstile-response"]'
    ];
    // A check that clears itself within this window (e.g. a Turnstile that
    // auto-passes) is not worth interrupting the user for.
    const SETTLE_MS = 2500;
    const POLL_MS = 1000;
    const WATCH_FOR_MS = 10 * 60 * 1000;
    const startedAt = Date.now();
    let visibleSince = null;
    let reported = false;

    function isVisible(element) {
        const box = element.getBoundingClientRect();
        const style = getComputedStyle(element);
        return box.width > 0 && box.height > 0
            && style.visibility !== 'hidden' && style.display !== 'none';
    }

    function challengeVisible() {
        if (/^just a moment/i.test(document.title)) return true;
        return WIDGETS.some(selector =>
            [...document.querySelectorAll(selector)].some(isVisible));
    }

    function challengeSolved() {
        return RESPONSES.some(selector =>
            [...document.querySelectorAll(selector)].some(field => field.value.trim() !== ''));
    }

    function send(status, message) {
        chrome.runtime.sendMessage({
            type: 'HOST_STATUS',
            host: location.hostname.replace(/^www\./, ''),
            status,
            message
        }).catch(() => {});
    }

    const timer = setInterval(() => {
        const pending = challengeVisible() && !challengeSolved();

        if (pending) {
            visibleSince ??= Date.now();
            if (!reported && Date.now() - visibleSince >= SETTLE_MS) {
                reported = true;
                send('waiting_for_verification',
                    `Solve the "I'm not a robot" check on ${location.hostname}. The download continues automatically.`);
            }
        } else {
            visibleSince = null;
            if (reported) {
                // Keep watching: some hosts show a second check later.
                reported = false;
                send('verification_solved', 'Verification done, continuing the download');
            }
        }

        if (!reported && Date.now() - startedAt > WATCH_FOR_MS) clearInterval(timer);
    }, POLL_MS);
})();
