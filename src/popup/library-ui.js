const librarySelection = new Set();
const detailDownloadSelection = new Map();
let librarySettings = validateOrbitSettings();
const libraryControls = document.createElement('section');
libraryControls.className='library-controls';
libraryControls.innerHTML=`<div class="two"><input id="librarySearch" type="search" placeholder="Search titles or tags" aria-label="Search library"><select id="libraryStatus" aria-label="Watch status"><option value="">All statuses</option>${ORBIT_STATUSES.map(s => `<option>${s}</option>`).join('')}</select></div><div class="two"><select id="librarySort" aria-label="Sort library"><option value="title">Title</option><option value="unwatched">Most unwatched</option><option value="release">Release day</option><option value="recent">Recently watched</option><option value="rating">Highest rating</option></select><select id="libraryScope" aria-label="Library scope"><option value="active">Active library</option><option value="all">All, including archived</option><option value="favorites">Favorites</option><option value="archived">Archived</option></select></div><div class="detail-toolbar"><button id="dashboardBtn" class="secondary">Full dashboard ↗</button><button id="statsBtn" class="secondary">📊 Your stats ↗</button><button id="libraryOptionsBtn" class="secondary">Settings ↗</button></div><details><summary>Bulk status update</summary><div id="bulkAnimeList"></div><div class="two"><select id="bulkStatus" aria-label="New status">${ORBIT_STATUSES.map(s => `<option>${s}</option>`).join('')}</select><button id="bulkApply">Apply to selected</button></div></details><div id="libraryOverview"></div>`;
$('trackerView').prepend(libraryControls);
// Keep the small popup focused on the calendar; expanded tools belong in the dashboard.
const moreLibraryTools=document.createElement('details');moreLibraryTools.innerHTML='<summary>Library tools, filters & settings</summary>';
for(const child of [...libraryControls.children].slice(1)) moreLibraryTools.append(child);
libraryControls.append(moreLibraryTools);
if(new URLSearchParams(location.search).has('dashboard')) moreLibraryTools.open=true;
const inboxDialog=document.createElement('dialog');
inboxDialog.id='inboxDialog';
inboxDialog.innerHTML='<button id="closeInbox" class="detail-close secondary" aria-label="Close notifications">×</button><h2>Release inbox</h2><button id="readInbox" class="secondary">Mark all read</button><div id="inboxEntries"></div><p id="inboxMessage" role="status"></p>';
document.body.append(inboxDialog);
if(new URLSearchParams(location.search).has('dashboard')) document.body.classList.add('dashboard');
function filterOrbitLibrary(items) {
    const query=$('librarySearch').value.trim().toLocaleLowerCase();
    const status=$('libraryStatus').value, scope=$('libraryScope').value;
    const filtered=items.filter(item => (!query || `${item.title} ${(item.tags || []).join(' ')}`.toLocaleLowerCase().includes(query))
        && (!status || (item.watchStatus || 'Watching')===status)
        && (scope==='all' || (scope==='archived' ? item.archived : !item.archived)) && (scope!=='favorites' || item.favorite));
    const sort=$('librarySort').value;
    return filtered.sort((a,b) => {
        if(sort==='rating') return (b.rating || 0)-(a.rating || 0) || a.title.localeCompare(b.title);
        if(sort==='recent') return (b.lastWatchedAt || 0)-(a.lastWatchedAt || 0);
        if(sort==='release') return (releaseWeekday(a) ?? 7)-(releaseWeekday(b) ?? 7);
        if(sort==='unwatched') {const ap=animeProgress(a),bp=animeProgress(b); return (bp.total-bp.count)-(ap.total-ap.count);}
        return a.title.localeCompare(b.title);
    });
}
function renderLibraryOverview() {
    const continuing=orbitList.filter(i => !i.archived && ['Watching','Rewatching'].includes(i.watchStatus || 'Watching') && animeProgress(i).next!==null);
    const weekStart=Date.now()-7*86400000;
    const weekCount=orbitList.reduce((n,i) => n+(i.watchHistory || []).filter(e => e.watched && e.at>=weekStart).length,0);
    const weekMinutes=orbitList.reduce((n,i) => n+(i.watchHistory || []).filter(e => e.watched && e.at>=weekStart).length*(i.episodeMinutes || 24),0);
    $('libraryOverview').innerHTML=`<p class="hint">${weekCount} watch events in the last 7 days · ${orbitList.filter(i => i.watchStatus==='Completed').length} completed titles</p><details><summary>Continue watching · ${continuing.length}</summary>${continuing.slice(0,12).map(i => `<button class="secondary" data-continue="${escapeHtml(i.id)}">${escapeHtml(i.title)} · episode ${animeProgress(i).next}</button>`).join('') || '<p class="hint">No episodes waiting.</p>'}</details><details><summary>Next seven days</summary>${Array.from({length:7},(_,offset) => {const day=new Date();day.setDate(day.getDate()+offset);const titles=orbitList.filter(i => !i.archived && !i.paused && releaseWeekday(i)===day.getDay());return `<p class="hint">${escapeHtml(day.toLocaleDateString(undefined,{weekday:'short',month:'short',day:'numeric'}))}: ${titles.map(i => escapeHtml(i.title)).join(', ') || 'No scheduled titles'}</p>`;}).join('')}</details>`;
    $('bulkAnimeList').innerHTML=orbitList.map(i => `<label><input type="checkbox" data-bulk="${escapeHtml(i.id)}" ${librarySelection.has(i.id) ? 'checked' : ''}> ${escapeHtml(i.title)}</label>`).join('');
    const estimate=document.createElement('p');estimate.className='hint';estimate.textContent=`Estimated viewing time this week: ${(weekMinutes/60).toFixed(1)} hours (based on watch events and configured episode lengths).`;$('libraryOverview').append(estimate);
    document.querySelectorAll('.anime-card').forEach(card => {
        const item=orbitList.find(i => i.id===card.dataset.id);
        const label=document.createElement('div');label.className='anime-meta';label.textContent=`${item.watchStatus || 'Watching'}${item.rating ? ` · ${item.rating}/10` : ''}${item.tags?.length ? ` · ${item.tags.join(', ')}` : ''}`;
        card.querySelector('.anime-body').append(label);
    });
}
function appendLibraryDetail(item) {
    migrateLibraryItem(item);
    const area=document.createElement('section');area.className='detail-library';
    area.innerHTML=`<h3>My library</h3><div class="two"><label>Status<select id="detailWatchStatus">${ORBIT_STATUSES.map(s => `<option ${item.watchStatus===s ? 'selected' : ''}>${s}</option>`).join('')}</select></label><label>Rating / 10<input id="detailRating" type="number" min="0" max="10" value="${item.rating || 0}"></label></div><label>Tags / custom lists<input id="detailTags" value="${escapeHtml(item.tags.join(', '))}" placeholder="Weekend, Friends"></label><label>Release notifications<select id="detailNotify"><option value="instant">Immediately</option><option value="digest">Daily digest</option><option value="muted">Muted</option></select></label><button data-library="metadata">Save library preferences</button><div class="detail-toolbar"><button class="secondary" data-library="rewatch">Start rewatch</button><button class="secondary" data-library="archive">${item.archived ? 'Unarchive' : 'Archive'}</button></div><p class="hint">${item.rewatches.length} saved rewatch snapshot(s). Rewatching resets only current watched progress. Archive hides the title and stops checks.</p><h3>Selected episode ${selectedDetailEpisode ?? '—'}</h3><p class="hint">Downloaded and watched are independent. Confirm downloads manually when using IDM.</p>${selectedDetailEpisode!==null && item.downloadedEpisodes.includes(selectedDetailEpisode) ? fileButtons(`data-episode-url="${escapeHtml(`${item.url.replace('/anime/','/watch/')}/${selectedDetailEpisode}`)}"`) : ''}<button class="secondary" data-library="downloaded" ${selectedDetailEpisode===null ? 'disabled' : ''}>${item.downloadedEpisodes.includes(selectedDetailEpisode) ? 'Mark not downloaded' : 'Confirm downloaded'}</button><label>Episode note<textarea id="detailEpisodeNote" maxlength="1000" ${selectedDetailEpisode===null ? 'disabled' : ''}>${escapeHtml(item.episodeNotes[selectedDetailEpisode] || '')}</textarea></label><button class="secondary" data-library="episode_note" ${selectedDetailEpisode===null ? 'disabled' : ''}>Save episode note</button><p class="hint">Confirmed downloaded: ${item.downloadedEpisodes.join(', ') || 'none'}</p><details><summary>Watch history</summary>${[...item.watchHistory].reverse().slice(0,50).map(e => `<p class="hint">Episode ${e.episode} · ${e.watched ? 'watched' : 'unwatched'} · ${escapeHtml(new Date(e.at).toLocaleString())}</p>`).join('') || '<p class="hint">New changes will appear here. Old viewing dates were not recorded.</p>'}</details><p class="hint">Last website check: ${item.checkedAt ? escapeHtml(new Date(item.checkedAt).toLocaleString()) : 'not checked'}<br>Schedule: ${Number.isInteger(item.siteReleaseDay) ? 'WitAnime weekday' : Number.isInteger(item.releaseDay) ? 'Manual fallback' : 'Unknown'} · ${item.scheduleCheckedAt ? escapeHtml(new Date(item.scheduleCheckedAt).toLocaleString()) : 'no capture'}${item.error ? `<br>${escapeHtml(item.error)}` : ''}</p>`;
    $('animeDetailContent').append(area);$('detailNotify').value=item.notificationMode;
    const latestWatch=[...item.watchHistory].reverse().find(e => e.episode===selectedDetailEpisode && e.watched);
    const localDate=latestWatch ? new Date(latestWatch.at-new Date(latestWatch.at).getTimezoneOffset()*60000).toISOString().slice(0,16) : '';
    const extras=document.createElement('section');extras.innerHTML=`<label>Estimated minutes per episode<input id="detailEpisodeMinutes" type="number" min="1" max="300" value="${item.episodeMinutes}"></label><p class="hint">Saved with library preferences; used only for estimated statistics.</p><label>Selected episode rating / 10<input id="detailEpisodeRating" type="number" min="0" max="10" value="${item.episodeRatings[selectedDetailEpisode] || 0}" ${selectedDetailEpisode===null ? 'disabled' : ''}></label><button class="secondary" data-library="episode_rating" ${selectedDetailEpisode===null ? 'disabled' : ''}>Save episode rating</button><label>Selected episode viewing date<input id="detailWatchDate" type="datetime-local" value="${localDate}" ${selectedDetailEpisode===null ? 'disabled' : ''}></label><button class="secondary" data-library="watch_date" ${selectedDetailEpisode===null ? 'disabled' : ''}>Save viewing date</button>`;area.append(extras);
    const scheduleChange=item.scheduleChanges?.at(-1);
    if(scheduleChange) {const notice=document.createElement('p');notice.className='hint';notice.textContent=`Schedule changed: ${weekdayNames[scheduleChange.from]} → ${scheduleChange.to===null ? 'Unscheduled' : weekdayNames[scheduleChange.to]}, detected ${new Date(scheduleChange.at).toLocaleDateString()}`;area.append(notice);}
    if(item.lastReleaseObservedAt && Date.now()-item.lastReleaseObservedAt>8*86400000 && releaseWeekday(item)!==null && !['Completed','Dropped'].includes(item.watchStatus)) {const notice=document.createElement('p');notice.className='hint';notice.textContent='No new episode detected for over a week. Verify WitAnime for a possible break; this is not an official delay announcement.';area.append(notice);}
    const downloads=document.createElement('details');downloads.innerHTML=`<summary>Download episodes</summary><p class="hint">Select episodes, then review the queue. Current download preferences are used. Opening or downloading never changes watched progress.</p><div class="download-selection">${availableEpisodes(item).map(n => `<label><input type="checkbox" data-download-episode="${n}" ${(detailDownloadSelection.get(item.id) || []).includes(n) ? 'checked' : ''}>${n}</label>`).join('')}</div><div class="detail-toolbar"><button class="secondary" data-library="download_selected">Download selected</button><button class="secondary" data-library="download_unwatched">Download unwatched</button></div>`;area.append(downloads);
    const own=validateAnimeDownloadPrefs(item.downloadPrefs);
    const option=(value,label,current) => `<option value="${value}" ${current===value ? 'selected' : ''}>${label}</option>`;
    const animePrefs=document.createElement('details');
    animePrefs.innerHTML=`<summary>Download settings for this anime${Object.keys(own).length ? ' · custom' : ''}</summary><p class="hint">Used instead of your defaults whenever this anime is downloaded (on-page buttons, right-click, shortcuts, “Download next”, automatic downloads).</p><div class="two"><label>Quality<select id="animePrefQuality">${option('','Use my default',own.quality || '')}${['4K','FHD','HD','SD'].map(q => option(q,q,own.quality)).join('')}</select></label><label>Version<select id="animePrefVersion">${option('','Use my default',own.version || '')}${option('sub','Subtitled',own.version)}${option('dub','Dubbed',own.version)}</select></label></div><div class="two"><label>Language<select id="animePrefLang">${option('','Use my default',own.lang || '')}${[['jp','Japanese'],['ar','Arabic'],['en','English'],['kr','Korean'],['cn','Chinese'],['es','Spanish']].map(([code,name]) => option(code,name,own.lang)).join('')}</select></label><label>Host<select id="animePrefHost">${option('','Use my default',own.host || '')}${option('auto','Auto (best available)',own.host)}${Object.keys(HOST_ADAPTERS).map(host => option(host,escapeHtml(hostDisplayName(host)),own.host)).join('')}</select></label></div><button class="secondary" data-library="download_prefs">Save download settings</button><h4>Free up space</h4><p class="hint">Delete the downloaded files of episodes you've watched. You'll see the list first.</p><button class="secondary" data-library="delete_watched">Delete watched files…</button>`;
    $('animeDetailContent').append(animePrefs);
    const automatic=document.createElement('details');automatic.innerHTML=`<summary>Automatic downloads (optional)</summary><label><input id="detailAutoDownload" type="checkbox" ${item.autoDownload ? 'checked' : ''}> Download newly detected episodes for this anime</label><label>Maximum episodes per check<input id="detailAutoLimit" type="number" min="1" max="5" value="${item.autoDownloadLimit || 1}"></label><button class="secondary" data-library="auto_download">Save automation</button><p class="hint">Off by default. Uses your saved download preferences while the browser is running. No old backlog is downloaded. Busy queues are not interrupted. A backup restore leaves automation disabled.</p><p class="hint">${escapeHtml(item.autoDownloadMessage || '')}</p>`;area.append(automatic);
    if(librarySettings.spoilerSafe) {const synopsis=$('animeDetailContent').querySelector('.detail-synopsis');const spoiler=document.createElement('details');spoiler.innerHTML='<summary>Show synopsis</summary>';synopsis.replaceWith(spoiler);spoiler.append(synopsis);$('detailEpisodeNote').value='';$('detailEpisodeNote').placeholder='Saved note hidden; entering text will replace it';}
}
async function libraryRequest(action,extra={}) {
    const response=await chrome.runtime.sendMessage({type:'TRACKER_LIBRARY',action,...extra});
    if(!response?.ok) throw new Error(response?.error || 'Library unavailable');
    if(response.list) {orbitList=response.list;renderOrbit();}
    if(response.inbox) updateInboxBadge(response.inbox);
    return response;
}
function updateInboxBadge(inbox) {
    const count=inbox.filter(n => !n.read).length;
    $('notificationSettingsBtn').setAttribute('aria-label',`Release inbox: ${count} unread alerts`);
    const dot=$('notificationSettingsBtn').querySelector('.notification-dot');if(dot) dot.hidden=count===0;
}
function applyLibrarySettings(settings) {
    librarySettings=settings;document.documentElement.dataset.theme=settings.theme;document.body.classList.toggle('compact-mode',settings.density==='compact');
}
async function showOrbitInbox() {
    try {const {inbox}=await libraryRequest('inbox');$('inboxEntries').innerHTML=[...inbox].reverse().map(n => `<article class="inbox-entry"><strong>${escapeHtml(n.title)}</strong><p>Episodes ${n.episodes.join(', ')} · ${n.read ? 'Read' : 'Unread'}</p><small>${escapeHtml(new Date(n.at).toLocaleString())}${n.pending ? ' · notification waiting' : ''}</small><button class="secondary" data-inbox="${escapeHtml(n.id)}">Mark read</button></article>`).join('') || '<p>No new release alerts yet.</p>';if(!inboxDialog.open) inboxDialog.showModal();}
    catch(e) {$('trackerHint').textContent=e.message;}
}
for(const id of ['librarySearch','libraryStatus','librarySort','libraryScope']) $(id).addEventListener(id==='librarySearch' ? 'input' : 'change',renderOrbit);
// ---- M9 Search WitAnime from the popup: the library search also looks on the site.
let siteSearchTimer=null, siteSearchSeq=0;
$('librarySearch').placeholder='Search your library or WitAnime';
$('librarySearch').addEventListener('input',() => {
    clearTimeout(siteSearchTimer);
    const query=$('librarySearch').value.trim();
    if(query.length<2) {$('siteResults').hidden=true;$('siteResults').innerHTML='';return;}
    siteSearchTimer=setTimeout(() => searchWitAnime(query),400);
});
async function searchWitAnime(query) {
    const seq=++siteSearchSeq;
    $('siteResults').hidden=false;
    $('siteResults').innerHTML='<h2>On WitAnime</h2><p class="hint">Searching…</p>';
    const response=await chrome.runtime.sendMessage({type:'SITE_SEARCH',query}).catch(error => ({ok:false,error:error.message}));
    if(seq!==siteSearchSeq) return; // a newer search replaced this one
    if(!response?.ok) {$('siteResults').innerHTML=`<h2>On WitAnime</h2><p class="hint">${escapeHtml(response?.error || 'Search is unavailable')}</p>`;return;}
    $('siteResults').innerHTML='<h2>On WitAnime</h2>'+(response.results.map(r => `<article class="site-result">${r.poster ? `<img src="${escapeHtml(r.poster)}" alt="" loading="lazy">` : '<span class="site-poster"></span>'}<div><strong title="${escapeHtml(r.title)}">${escapeHtml(r.title)}</strong><small>${escapeHtml(r.type)}</small></div>${r.following ? '<span class="following">✓ Following</span>' : r.type==='Anime' ? `<button data-site-follow="${escapeHtml(r.url)}">＋ Follow</button>` : ''}<button class="secondary" data-site-open="${escapeHtml(r.url)}" aria-label="Open ${escapeHtml(r.title)} on WitAnime">Open ↗</button></article>`).join('') || '<p class="hint">No results on WitAnime.</p>');
}
$('siteResults').addEventListener('click',async event => {
    const open=event.target.closest('[data-site-open]');
    if(open) {chrome.tabs.create({url:open.dataset.siteOpen});return;}
    const follow=event.target.closest('[data-site-follow]');
    if(!follow) return;
    follow.disabled=true;follow.textContent='Following…';
    const response=await chrome.runtime.sendMessage({type:'FOLLOW_URL',url:follow.dataset.siteFollow}).catch(error => ({ok:false,error:error.message}));
    if(!response?.ok) {follow.disabled=false;follow.textContent='＋ Follow';$('trackerHint').textContent=response?.error || 'Could not follow';return;}
    follow.outerHTML='<span class="following">✓ Following</span>';
    $('trackerHint').textContent=`Following ${response.title}. New episodes will trigger notifications.`;
    orbitMessage({type:'TRACKER_GET'}).catch(() => {});
});
$('dashboardBtn').addEventListener('click',() => chrome.tabs.create({url:chrome.runtime.getURL('src/popup/popup.html?dashboard=1')}));
$('libraryOptionsBtn').addEventListener('click',() => chrome.runtime.openOptionsPage());
$('statsBtn').addEventListener('click',() => chrome.tabs.create({url:chrome.runtime.getURL('src/pages/stats.html')}));
$('closeInbox').addEventListener('click',() => inboxDialog.close());
$('notificationSettingsBtn').addEventListener('click',showOrbitInbox);
$('libraryOverview').addEventListener('click',event => {const button=event.target.closest('[data-continue]');if(button) openAnimeDetail(button.dataset.continue);});
$('bulkAnimeList').addEventListener('change',event => {const id=event.target.dataset.bulk;if(id) {if(event.target.checked) librarySelection.add(id);else librarySelection.delete(id);}});
$('bulkApply').addEventListener('click',async () => {try {await libraryRequest('bulk',{ids:[...librarySelection],status:$('bulkStatus').value});}catch(e){$('trackerHint').textContent=e.message;}});
$('readInbox').addEventListener('click',async () => {try{await libraryRequest('read');await showOrbitInbox();}catch(e){$('inboxMessage').textContent=e.message;}});
$('inboxEntries').addEventListener('click',async event => {const button=event.target.closest('[data-inbox]');if(button) {try{await libraryRequest('read',{id:button.dataset.inbox});await showOrbitInbox();}catch(e){$('inboxMessage').textContent=e.message;}}});
$('animeDetailContent').addEventListener('click',async event => {
    const button=event.target.closest('[data-library]');if(!button || detailBusy) return;
    const item=orbitList.find(i => i.id===detailAnimeId);if(!item) return;
    detailBusy=true;button.disabled=true;
    try {
        const action=button.dataset.library;
        if(action==='download_selected' || action==='download_unwatched') {
            const info=animeProgress(item);
            const numbers=action==='download_selected' ? (detailDownloadSelection.get(item.id) || []) : info.available.filter(n => !info.watched.includes(n));
            if(!numbers.length) throw new Error('Select at least one episode');
            const history=await chrome.runtime.sendMessage({type:'GET_HISTORY'});
            const previous=new Set((history?.history || []).flatMap(job => (job.results || []).filter(r => ['completed','external_handoff'].includes(r.status)).map(r => r.episodeUrl)));
            const duplicates=numbers.filter(n => item.downloadedEpisodes.includes(n) || previous.has(`${item.url.replace('/anime/','/watch/')}/${n}`));
            if(!confirm(`Start ${numbers.length} downloads for ${item.title}: ${numbers.join(', ')}?${duplicates.length ? `\nWarning: ${duplicates.join(', ')} were already confirmed downloaded or handed off.` : ''}\nYour saved download preferences are used. If a queue is running, this waits its turn.`)) return;
            const response=await chrome.runtime.sendMessage({type:'QUICK_DOWNLOAD',force:true,title:item.title,episodes:numbers.map(number => ({number,url:`${item.url.replace('/anime/','/watch/')}/${number}`}))});
            if(!response?.ok) throw new Error(response?.error || 'Could not start queue');
            if(response.job) renderJob(response.job);
            $('animeDetailError').textContent=response.waiting ? `Added to the waiting list (#${response.position}).` : 'Queue started. See Downloads.';return;
        }
        if(action==='delete_watched') {
            const files=[];
            for(const number of animeProgress(item).watched) {
                const id=await findDownloadId(`${item.url.replace('/anime/','/watch/')}/${number}`);
                const [file]=id ? await chrome.downloads.search({id}) : [];
                if(file?.exists && file.state==='complete') files.push({number,id,name:file.filename.split(/[\\/]/).pop()});
            }
            if(!files.length) throw new Error('No downloaded files found for watched episodes (IDM downloads are not tracked).');
            if(!confirm(`Delete these ${files.length} file${files.length===1 ? '' : 's'} from your disk?\n\n${files.map(f => `Episode ${f.number}: ${f.name}`).join('\n')}`)) return;
            let deleted=0;
            for(const file of files) {try {await chrome.downloads.removeFile(file.id);deleted++;} catch {}}
            $('animeDetailError').textContent=`${deleted} of ${files.length} files deleted.`;return;
        }
        if(action==='rewatch' && !confirm('Save your current progress and start a new rewatch?')) return;
        const message={type:'TRACKER_UPDATE',id:item.id,action};
        if(action==='auto_download') {
            const enabled=$('detailAutoDownload').checked;
            if(enabled && !item.autoDownload && !confirm('Allow Anime Orbit to start downloads automatically when NEW episodes of this anime are detected, using your saved preferences?')) return;
            Object.assign(message,{enabled,limit:Number($('detailAutoLimit').value)});
        }
        if(action==='download_prefs') message.prefs={quality:$('animePrefQuality').value,version:$('animePrefVersion').value,lang:$('animePrefLang').value,host:$('animePrefHost').value};
        if(action==='metadata') Object.assign(message,{status:$('detailWatchStatus').value,rating:Number($('detailRating').value),tags:$('detailTags').value,notificationMode:$('detailNotify').value,minutes:Number($('detailEpisodeMinutes').value)});
        if(action==='episode_rating') Object.assign(message,{episode:selectedDetailEpisode,rating:Number($('detailEpisodeRating').value)});
        if(action==='watch_date') Object.assign(message,{episode:selectedDetailEpisode,at:new Date($('detailWatchDate').value).getTime()});
        if(action==='episode_note' || action==='downloaded') Object.assign(message,{episode:selectedDetailEpisode,note:$('detailEpisodeNote').value});
        await orbitMessage(message);$('animeDetailError').textContent='Saved';
    }catch(e){$('animeDetailError').textContent=e.message;}
    finally{detailBusy=false;renderAnimeDetail();}
});
$('animeDetailContent').addEventListener('change',event => {
    if(!event.target.dataset.downloadEpisode) return;
    const selected=new Set(detailDownloadSelection.get(detailAnimeId) || []),number=Number(event.target.dataset.downloadEpisode);
    if(event.target.checked) selected.add(number);else selected.delete(number);detailDownloadSelection.set(detailAnimeId,[...selected].sort((a,b) => a-b));
});
const presetPanel=document.createElement('section');presetPanel.className='panel';
presetPanel.innerHTML='<h3>Download presets</h3><div class="two"><input id="presetName" maxlength="40" placeholder="Preset name" aria-label="Preset name"><select id="presetSelect" aria-label="Saved presets"><option value="">Choose preset</option></select></div><div class="detail-toolbar"><button id="savePreset" class="secondary">Save current options</button><button id="loadPreset" class="secondary">Load</button><button id="deletePreset" class="secondary">Delete</button></div><p id="presetMessage" role="status" class="hint"></p>';
$('advancedOptions').append(presetPanel);
async function refreshPresets() {const presets=validateOrbitPresets((await chrome.storage.local.get('animeOrbitPresets')).animeOrbitPresets);$('presetSelect').innerHTML='<option value="">Choose preset</option>'+Object.keys(presets).map(name => `<option>${escapeHtml(name)}</option>`).join('');return presets;}
presetPanel.addEventListener('click',async event => {
    const id=event.target.closest('button')?.id;if(!id) return;
    try {
        const presets=await refreshPresets();
        // refreshPresets rebuilds the select, so preserve the user's choice below.
        const name=id==='savePreset' ? $('presetName').value.trim() : presetPanel.dataset.selected;
        if(!name) throw new Error('Choose or name a preset');
        if(['__proto__','constructor','prototype'].includes(name)) throw new Error('Choose another preset name');
        const fields=['quality','host','version','language','downloadManager','fallbackMode','hostOrder'];
        if(id==='savePreset') {if(Object.keys(presets).length>=25 && !Object.hasOwn(presets,name)) throw new Error('Limit: 25 presets');presets[name]={...Object.fromEntries(fields.map(field => [field,$(field).value])),organizeFiles:$('organizeFiles').checked};}
        if(id==='deletePreset') delete presets[name];
        if(id==='loadPreset') {if(!presets[name]) throw new Error('Preset not found');for(const field of fields) {const el=$(field),value=presets[name][field];if(value!==undefined && (el.tagName!=='SELECT' || [...el.options].some(o => o.value===value))) el.value=value;}$('organizeFiles').checked=presets[name].organizeFiles!==false;renderHostOrder();updateAdvancedSummary();savedPrefs={...presets[name]};await chrome.storage.local.set({[PREFS_KEY]:savedPrefs});}
        await chrome.storage.local.set({animeOrbitPresets:presets});await refreshPresets();$('presetMessage').textContent=id==='loadPreset' ? 'Preset loaded. Website-specific options that are unavailable were skipped.' : 'Presets saved.';
    }catch(e){$('presetMessage').textContent=e.message;}
});
$('presetSelect').addEventListener('change',() => {presetPanel.dataset.selected=$('presetSelect').value;});
refreshPresets().catch(e => {$('presetMessage').textContent=e.message;});
document.addEventListener('keydown',event => {if((event.ctrlKey || event.metaKey) && event.key==='k') {event.preventDefault();$('librarySearch').focus();}});
chrome.storage.local.get(['animeOrbitSettings','animeOrbitInbox']).then(stored => {applyLibrarySettings(validateOrbitSettings(stored.animeOrbitSettings));updateInboxBadge(stored.animeOrbitInbox || []);renderOrbit();if(new URLSearchParams(location.search).has('inbox')) showOrbitInbox();}).catch(e => {$('trackerHint').textContent=e.message;});
chrome.runtime.onMessage.addListener(message => {
    if(message.type==='JOB_UPDATED' && message.job?.results?.some(record => record.status==='completed')) orbitMessage({type:'TRACKER_GET'}).catch(() => {});
});
