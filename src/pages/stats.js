// M10 season stats page, built from the library in storage.
const $ = id => document.getElementById(id);
const DAY = 86400000, WEEK = 7 * DAY;
const escapeHtml = value => String(value ?? '').replace(/[&<>'"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' })[c]);
let library = [];

// One "watched" per anime + episode (re-marking the same episode counts once).
function watchEvents(items, since = 0) {
    const seen = new Set(), events = [];
    for (const item of items) {
        for (const event of [...(item.watchHistory || [])].sort((a, b) => a.at - b.at)) {
            const key = `${item.id}:${event.episode}`;
            if (!event.watched || event.at < since || seen.has(key)) continue;
            seen.add(key);
            events.push({ at: event.at, minutes: item.episodeMinutes || 24 });
        }
    }
    return events;
}

function startOfWeek(time) {
    const date = new Date(time);
    date.setHours(0, 0, 0, 0);
    date.setDate(date.getDate() - (date.getDay() + 6) % 7); // weeks start on Monday
    return date.getTime();
}

// Vertical single-series bar chart (SVG) with hover/focus tooltips and a table view.
function barChart(container, data, unit) {
    const width = 520, height = 200, top = 18, bottom = 26, left = 4;
    const max = Math.max(1, ...data.map(d => d.value));
    const slot = (width - left) / data.length, barWidth = Math.min(34, slot - 2);
    const scale = value => value / max * (height - top - bottom);
    const bars = data.map((d, i) => {
        const h = scale(d.value), x = left + i * slot + (slot - barWidth) / 2, y = height - bottom - h;
        // Rounded data end (top), square at the baseline.
        const r = Math.min(4, h, barWidth / 2);
        const path = h <= 0 ? '' : `M${x},${height - bottom}V${y + r}Q${x},${y} ${x + r},${y}H${x + barWidth - r}Q${x + barWidth},${y} ${x + barWidth},${y + r}V${height - bottom}Z`;
        return `<g><rect x="${left + i * slot}" y="${top}" width="${slot}" height="${height - top - bottom}" fill="transparent" data-i="${i}" tabindex="0" role="img" aria-label="${escapeHtml(`${d.label}: ${d.value} ${unit}`)}"></rect>`
            + (path ? `<path class="bar" d="${path}" pointer-events="none"></path>` : '')
            + `<text x="${x + barWidth / 2}" y="${height - 8}" text-anchor="middle">${escapeHtml(d.short || d.label)}</text></g>`;
    }).join('');
    const peak = data.reduce((best, d, i) => d.value > data[best].value ? i : best, 0);
    const peakX = left + peak * slot + slot / 2, peakY = height - bottom - scale(data[peak].value) - 5;
    container.innerHTML = `<svg viewBox="0 0 ${width} ${height}" role="group" aria-label="Bar chart">`
        + `<line class="axis" x1="0" x2="${width}" y1="${height - bottom}" y2="${height - bottom}"></line>${bars}`
        + (data[peak].value ? `<text class="value" x="${peakX}" y="${peakY}" text-anchor="middle">${data[peak].value}</text>` : '')
        + `</svg><div class="tooltip" hidden></div>`
        + `<details class="table-view"><summary>Show as table</summary><table><thead><tr><th scope="col">Period</th><th scope="col">${escapeHtml(unit)}</th></tr></thead><tbody>${data.map(d => `<tr><td>${escapeHtml(d.label)}</td><td>${d.value}</td></tr>`).join('')}</tbody></table></details>`;
    const tooltip = container.querySelector('.tooltip');
    const show = target => {
        const d = data[Number(target.dataset.i)];
        const svgBox = container.querySelector('svg').getBoundingClientRect(), box = target.getBoundingClientRect();
        tooltip.textContent = `${d.label}: ${d.value} ${unit}`;
        tooltip.style.left = `${box.left - svgBox.left + box.width / 2}px`;
        tooltip.style.top = `${Math.max(0, height - bottom - scale(d.value)) * svgBox.height / height}px`;
        tooltip.hidden = false;
    };
    container.querySelectorAll('[data-i]').forEach(target => {
        target.addEventListener('mouseenter', () => show(target));
        target.addEventListener('focus', () => show(target));
        target.addEventListener('mouseleave', () => { tooltip.hidden = true; });
        target.addEventListener('blur', () => { tooltip.hidden = true; });
    });
}

function render() {
    const scope = $('scope').value;
    const items = scope === 'all' ? library : library.filter(item => `${item.season} ${item.year}` === scope);
    const now = Date.now();
    const allEvents = watchEvents(items);
    const recent = watchEvents(items, startOfWeek(now) - 11 * WEEK);
    const hours = allEvents.reduce((sum, e) => sum + e.minutes, 0) / 60;
    const thisWeek = recent.filter(e => e.at >= startOfWeek(now)).length;
    const rated = items.filter(item => item.rating > 0);
    const average = rated.length ? rated.reduce((sum, item) => sum + item.rating, 0) / rated.length : null;
    const unwatched = items.reduce((sum, item) => { const info = animeProgress(item); return sum + info.total - info.count; }, 0);

    $('tiles').innerHTML = [
        ['Time watched', `${hours < 10 ? hours.toFixed(1) : Math.round(hours)} h`, `${allEvents.length} episodes`],
        ['This week', String(thisWeek), `episode${thisWeek === 1 ? '' : 's'} watched`],
        ['Following', String(items.length), `${items.filter(i => i.watchStatus === 'Completed').length} completed`],
        ['Still to watch', String(unwatched), 'unwatched episodes'],
        ['Average rating', average === null ? '—' : `${average.toFixed(1)}`, average === null ? 'rate anime in their details' : `out of 10 · ${rated.length} rated`]
    ].map(([label, value, note]) => `<div class="tile"><span>${label}</span><strong>${escapeHtml(value)}</strong><small>${escapeHtml(note)}</small></div>`).join('');

    const weeks = Array.from({ length: 12 }, (_, i) => startOfWeek(now) - (11 - i) * WEEK);
    barChart($('weeklyChart'), weeks.map((start, i) => {
        const date = new Date(start);
        const label = i === 11 ? 'This week' : `Week of ${date.toLocaleDateString([], { month: 'short', day: 'numeric' })}`;
        return { label, short: i === 11 ? 'Now' : date.toLocaleDateString([], { month: 'numeric', day: 'numeric' }),
            value: recent.filter(e => e.at >= start && e.at < start + WEEK).length };
    }), 'episodes');

    const dayNames = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
    barChart($('weekdayChart'), dayNames.map((name, i) => ({
        label: name, short: name.slice(0, 3), value: recent.filter(e => (new Date(e.at).getDay() + 6) % 7 === i).length
    })), 'episodes');

    const counts = ORBIT_STATUSES.map(status => [status, items.filter(item => (item.watchStatus || 'Watching') === status).length]);
    const top = Math.max(1, ...counts.map(([, n]) => n));
    $('statusBars').innerHTML = counts.map(([status, n]) => `<div class="hbar"><span>${status}</span><span class="track" aria-hidden="true"><span class="fill" style="width:${n / top * 100}%;display:block"></span></span><b>${n}</b></div>`).join('');

    $('topRated').innerHTML = rated.sort((a, b) => b.rating - a.rating).slice(0, 6)
        .map(item => `<li><span>${escapeHtml(item.title)}</span><span>${item.rating}/10</span></li>`).join('') || '<li class="empty">No ratings yet.</li>';
    const tags = new Map();
    items.forEach(item => (item.tags || []).forEach(tag => tags.set(tag, (tags.get(tag) || 0) + 1)));
    $('topTags').innerHTML = [...tags].sort((a, b) => b[1] - a[1]).slice(0, 6)
        .map(([tag, n]) => `<li><span>${escapeHtml(tag)}</span><span>${n} anime</span></li>`).join('') || '<li class="empty">No tags yet.</li>';
}

(async () => {
    const stored = await chrome.storage.local.get(['animeOrbitWatchlist', 'animeOrbitSettings']);
    library = (stored.animeOrbitWatchlist || []).map(migrateLibraryItem);
    if (stored.animeOrbitSettings?.theme === 'light') document.documentElement.dataset.theme = 'light';
    const seasons = [...new Set(library.map(item => `${item.season} ${item.year}`))]
        .sort((a, b) => Number(b.split(' ')[1]) - Number(a.split(' ')[1]) || ['Winter', 'Spring', 'Summer', 'Fall'].indexOf(b.split(' ')[0]) - ['Winter', 'Spring', 'Summer', 'Fall'].indexOf(a.split(' ')[0]));
    $('scope').innerHTML += seasons.map(season => `<option value="${escapeHtml(season)}">${escapeHtml(season)}</option>`).join('');
    $('scope').addEventListener('change', render);
    render();
})();
