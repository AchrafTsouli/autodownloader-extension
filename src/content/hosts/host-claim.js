// Loaded before every file-host script that clicks download controls.
// Those scripts run on every page of their host, including pages the user
// opens while browsing normally (their own Google Drive, a Mega link a friend
// sent). They must only act in a tab Anime Orbit opened for a queued episode,
// so they ask the background worker first and do nothing unless it claims
// this tab.
function orbitWhenClaimed(run) {
    if (window.top !== window) return;
    chrome.runtime.sendMessage({ type: 'HOST_CLAIM' })
        .then(response => { if (response?.ok) run(); })
        .catch(() => {});
}
