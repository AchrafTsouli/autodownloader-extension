// WitAnime publishes the same seven groups in list and grid views.
// Match canonical anime URLs, never titles or the day an anime was followed.
function parseWitAnimeSchedule(html) {
    const days = {Sun:0,Mon:1,Tue:2,Wed:3,Thu:4,Fri:5,Sat:6};
    const entries = {};
    const seen = new Set();
    for (const section of html.matchAll(/<section\b[^>]*aria-labelledby\s*=\s*["']schedule-(?:col|day)-(Sun|Mon|Tue|Wed|Thu|Fri|Sat)["'][^>]*>([\s\S]*?)<\/section>/gi)) {
        const name = section[1][0].toUpperCase()+section[1].slice(1).toLowerCase();
        seen.add(name);
        for (const link of section[2].matchAll(/href\s*=\s*["']([^"']+)["']/gi)) {
            try {
                const base = typeof siteOrigin === 'function' ? siteOrigin() : location.origin;
                const url = new URL(link[1].replace(/&amp;/g,'&'), base);
                if (url.origin !== base || !/^\/anime\/[^/]+\/?$/.test(url.pathname)) continue;
                const canonical = url.origin+url.pathname.replace(/\/$/,'');
                if (entries[canonical] !== undefined && entries[canonical] !== days[name]) throw new Error('Conflicting WitAnime schedule days');
                entries[canonical] = days[name];
            } catch (error) {
                if (error.message === 'Conflicting WitAnime schedule days') throw error;
            }
        }
    }
    if (seen.size !== 7 || !Object.keys(entries).length) throw new Error('WitAnime schedule unavailable; open its schedule page while signed in');
    return entries;
}

// Sanitized weekday links from the user's Oct 8, 2026 saved schedule.
// No HTML, cookies, CSRF token, or account information is bundled.
// Fallback used only until the first live schedule download succeeds. Refresh it each
// season: node tests/run-tests.js <saved /schedule page> checks that it matches.
const WITANIME_SCHEDULE_SNAPSHOT = {capturedAt:Date.parse('2026-11-30T00:00:00Z'),entries:{}};
// After this long the seasons have changed and the bundled days would mislead; it is ignored.
const WITANIME_SCHEDULE_SNAPSHOT_MAX_AGE = 120 * 86400000;
const snapshotGroups = [
    ['one-piece','dragon-ball-super-beerus','ao-no-hako-season-2','aoashi-season-2','tempal-item-no-chikara','diamond-no-ace-act-ii-second-season-cour-2','tensei-kizoku-kantei-skill-de-nariagaru-3rd-season','yozakura-san-chi-no-daisakusen-2nd-season-cour-2','yowaki-max-reijo-nano-ni-ratsuwan-konyakusha-sama-no-kake-ni-notte-shimatta','hotel-inhumans-season-2','mezametara-saikyou-soubi-to-uchuusenmochi-datta-node-ikkodate-mezashite-youhei-toshite-jiyuu-ni-ikitai','tank-chair','shinja-zero-no-megami-sama-to-hajimeru-isekai-kouryaku','ojisan-wa-kawaii-mono-ga-osuki','kanata-kara'],
    ['psyren','doumo-suki-na-hito-ni-horegusuri-wo-irai-sareta-majo-desu','tensei-goblin-dakedo-shitsumon-aru'],
    ['kyouran-reijou-nia-liston','genso-suikoden','shiotaiou-no-satou-san-ga-ore-ni-dake-amai','chii-fuyo','chitose-kun-wa-ramune-bin-no-naka-2nd-cour','choujun-choujou-senpai','mahou-shoujo-ikusei-keikaku-restart','sora-wa-akai-kawa-no-hotori','dark-machine-the-animation','battle-spirits-re-zekkai-no-ku'],
    ['tensei-shitara-ken-deshita-ii','kikansha-no-mahou-wa-tokubetsu-desu-2nd-season','sasaki-to-pii-chan-season-2','tantei-wa-mou-shindeiru-season2','sekai-saikyou-no-majo-hajimemashita','shin-tennis-no-ouji-sama-u-17-world-cup-kesshou-member-kettei-sen','magic-knight-rayearth-2026','jyu-oh-mujin-dandivine','zi-jin-yu-miao-fang'],
    ['koori-no-jouheki-2nd-season','tsuihou-sareta-tensei-juukishi-wa-game-chishiki-de-musou-suru','fx-senshi-kurumi-chan','hyouken-no-majutsushi-ga-sekai-wo-suberu-ii'],
    ['shiguang-dailiren-3rd-season','steel-ball-run-jojo-no-kimyou-na-bouken','kusuriya-no-hitorigoto-3rd-season-cour-1','tokyo-revengers-santen-sensou-hen','tougen-anki-nikko-kegon-no-taki-hen','hotaru-no-yomeiri','uchi-no-otouto-domo-ga-sumimasen','toaru-anbu-no-item','devils-crest','aoki-denshou-welsh-shedar'],
    ['black-clover-2nd-season','bleach-sennen-kessen-hen-kashin-tan','meitantei-conan','yasei-no-last-boss-ga-arawareta-2nd-season','ranma12-3rd-season','seitokai-ni-mo-ana-wa-aru','romelia-senki','tensei-shita-daiseijo-wa-seijo-de-aru-koto-wo-hitakakusu','zombie-sagashitemasu','magicalexplorer','kashita-maryoku-wa-revo-barai-de-kyousei-choushuu','shuiro-no-kamen','marronnier-oukoku-no-shichinin-no-kishi','keroro-gunsou','kyoufu-collector','vertex-force','dreamland']
];
snapshotGroups.forEach((slugs,day) => slugs.forEach(slug => {WITANIME_SCHEDULE_SNAPSHOT.entries[`https://witanime.site/anime/${slug}`]=day;}));
