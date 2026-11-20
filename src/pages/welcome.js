// First-run setup: three choices saved to the same keys the popup uses.
const PREFS_KEY = 'autoDownloaderPrefs';
const SETTINGS_KEY = 'animeOrbitSettings';
const LAST_STEP = 4;
let step = 1;
const $ = id => document.getElementById(id);
const checked = name => document.querySelector(`input[name="${name}"]:checked`).value;

function showStep() {
    document.querySelectorAll('[data-step]').forEach(section => { section.hidden = Number(section.dataset.step) !== step; });
    document.querySelectorAll('[data-step-dot]').forEach(dot => {
        const number = Number(dot.dataset.stepDot);
        dot.classList.toggle('current', number === step);
        dot.classList.toggle('complete', number < step);
    });
    $('back').hidden = step === 1 || step === LAST_STEP;
    $('next').textContent = step === 3 ? 'Finish' : step === LAST_STEP ? 'Open WitAnime' : 'Continue';
    document.querySelector(`[data-step="${step}"] input, [data-step="${step}"] a`)?.focus({ preventScroll: true });
}

async function save() {
    const stored = await chrome.storage.local.get([PREFS_KEY, SETTINGS_KEY]);
    const prefs = {
        ...(stored[PREFS_KEY] || {}),
        quality: checked('quality'),
        downloadManager: checked('manager'),
        organizeFiles: $('organize').checked
    };
    const settings = validateOrbitSettings({ ...(stored[SETTINGS_KEY] || {}), autoWatch: checked('autowatch') === 'on' });
    await chrome.storage.local.set({ [PREFS_KEY]: prefs, [SETTINGS_KEY]: settings, animeOrbitSetupDone: true });
}

$('next').addEventListener('click', async () => {
    try {
        if (step === 3) await save();
        if (step === LAST_STEP) { location.href = `${siteOrigin()}/`; return; }
        step++;
        showStep();
    } catch (error) {
        $('message').textContent = `Could not save: ${error.message}`;
    }
});
$('back').addEventListener('click', () => { step = Math.max(1, step - 1); showStep(); });

// Pre-select current choices when setup is run again.
(async () => {
    const stored = await chrome.storage.local.get([PREFS_KEY, SETTINGS_KEY]);
    const prefs = stored[PREFS_KEY] || {};
    const select = (name, value) => {
        const input = document.querySelector(`input[name="${name}"][value="${value}"]`);
        if (input) input.checked = true;
    };
    if (prefs.quality) select('quality', prefs.quality);
    if (prefs.downloadManager) select('manager', prefs.downloadManager);
    $('organize').checked = prefs.organizeFiles !== false;
    if (stored[SETTINGS_KEY]?.autoWatch === false) select('autowatch', 'off');
    if (stored[SETTINGS_KEY]?.theme === 'light') document.documentElement.dataset.theme = 'light';
    showStep();
})();
