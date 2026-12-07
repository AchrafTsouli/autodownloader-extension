#!/usr/bin/env node
// A pretend DLNA TV for testing the Android app's casting without a TV.
//
//   node tools/fake-dlna-tv.cjs [--port 9300] [--speed 1]
//   adb reverse tcp:9300 tcp:9300
//   adb shell "run-as com.animeorbit.app.debug sh -c 'echo http://127.0.0.1:9300/desc.xml > files/dlna-devices.txt'"
//
// The debug app then lists "Fake TV" in its cast sheet. Like a real TV, this
// downloads what it is told to play, from the phone's relay, and checks it:
// a joined MPEG-TS stream must carry a sync byte every 188 bytes; an HLS
// playlist is followed down to a segment. --speed makes time pass faster, so
// an episode "ends" quickly and auto-next can be checked.
'use strict';
const http = require('node:http');

const args = process.argv.slice(2);
const option = (name, fallback) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : fallback; };
const port = Number(option('port', 9300));
const speed = Number(option('speed', 1));

const tv = { uri: '', metadata: '', state: 'NO_MEDIA_PRESENT', basePosition: 0, startedAt: 0, volume: 30, durationMs: 0, fetch: null };
const log = (...parts) => console.log(new Date().toISOString().slice(11, 23), ...parts);

function positionMs() {
    if (tv.state !== 'PLAYING') return tv.basePosition;
    const now = tv.basePosition + (Date.now() - tv.startedAt) * speed;
    if (tv.durationMs > 0 && now >= tv.durationMs) { tv.basePosition = tv.durationMs; tv.state = 'STOPPED'; log('EPISODE ENDED'); return tv.durationMs; }
    return now;
}

const time = ms => { const s = Math.floor(ms / 1000); return `${Math.floor(s / 3600)}:${String(Math.floor(s / 60) % 60).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`; };
const parseTime = text => { const [h, m, s] = text.split(':').map(Number); return ((h * 60 + m) * 60 + s) * 1000; };
const tag = (xml, name) => (xml.match(new RegExp(`<(?:\\w+:)?${name}>([\\s\\S]*?)</(?:\\w+:)?${name}>`)) || [])[1];
const unescape = text => text.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');

const description = `<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0"><specVersion><major>1</major><minor>0</minor></specVersion>
<device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
<friendlyName>Fake TV</friendlyName><manufacturer>Anime Orbit</manufacturer><modelName>Test renderer</modelName>
<UDN>uuid:fake-dlna-tv-0001</UDN><serviceList>
<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
<SCPDURL>/av.xml</SCPDURL><controlURL>/ctl/av</controlURL><eventSubURL>/evt/av</eventSubURL></service>
<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
<SCPDURL>/rc.xml</SCPDURL><controlURL>/ctl/rc</controlURL><eventSubURL>/evt/rc</eventSubURL></service>
</serviceList></device></root>`;

function soap(service, action, body) {
    return `<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">` +
        `<s:Body><u:${action}Response xmlns:u="${service}">${body}</u:${action}Response></s:Body></s:Envelope>`;
}

// ---- Behaving like a TV: download what we are told to play -----------------

async function get(url, init) {
    const response = await fetch(url, init);
    if (!response.ok && response.status !== 206) throw new Error(`HTTP ${response.status} for ${url}`);
    return response;
}

async function checkTs(url, abort) {
    const response = await get(url, { signal: abort.signal });
    log(`TV GET ${url} -> ${response.status} ${response.headers.get('content-type')} features=${response.headers.get('contentfeatures.dlna.org')}`);
    const reader = response.body.getReader();
    let total = 0, carry = Buffer.alloc(0), packets = 0, bad = 0, lastReport = 0;
    while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        total += value.length;
        let data = Buffer.concat([carry, Buffer.from(value)]);
        let offset = 0;
        for (; offset + 188 <= data.length; offset += 188) { packets++; if (data[offset] !== 0x47) bad++; }
        carry = data.subarray(offset);
        if (total - lastReport > 8 * 1024 * 1024) { lastReport = total; log(`TV received ${(total / 1048576).toFixed(1)} MB, ${packets} TS packets, ${bad} bad`); }
        // A TV buffers ahead, then waits; stop once the stream is proven playable.
        if (total > 24 * 1024 * 1024) { abort.abort(); break; }
    }
    log(`TV stream check: ${(total / 1048576).toFixed(1)} MB, ${packets} packets, ${bad} without sync byte -> ${bad === 0 && packets > 0 ? 'VALID MPEG-TS' : 'BROKEN'}`);
}

async function checkHls(url, abort) {
    let playlistUrl = url, text = '';
    for (let depth = 0; depth < 3; depth++) {
        const response = await get(playlistUrl, { signal: abort.signal });
        text = await response.text();
        log(`TV GET ${playlistUrl} -> ${response.headers.get('content-type')}, ${text.split('\n').length} lines; cors=${response.headers.get('access-control-allow-origin')}`);
        const hosts = text.match(/https?:\/\/[^\s"]+/g)?.filter(address => !address.startsWith(new URL(url).origin)) ?? [];
        if (hosts.length) log(`TV WARNING: playlist still points at hosts: ${hosts.slice(0, 2).join(', ')}`);
        const next = text.split('\n').find(line => line && !line.startsWith('#'));
        if (!next) break;
        const target = new URL(next.trim(), playlistUrl).href;
        if (!/\.m3u8$/.test(new URL(target).pathname)) {
            const segment = await get(target, { signal: abort.signal });
            const bytes = Buffer.from(await segment.arrayBuffer());
            log(`TV segment ${target}: ${bytes.length} bytes, type ${segment.headers.get('content-type')}, first byte 0x${bytes[0]?.toString(16)} -> ${bytes[0] === 0x47 ? 'MPEG-TS' : 'other'}`);
            return;
        }
        playlistUrl = target;
    }
}

function startFetching() {
    tv.fetch?.abort();
    const abort = new AbortController();
    tv.fetch = abort;
    const isHls = /\.m3u8(\?|$)/.test(tv.uri);
    (isHls ? checkHls(tv.uri, abort) : checkTs(tv.uri, abort)).catch(error => { if (error.name !== 'AbortError') log('TV fetch failed:', error.message); });
}

// ---- UPnP control -----------------------------------------------------------

function control(action, body) {
    const AV = 'urn:schemas-upnp-org:service:AVTransport:1';
    const RC = 'urn:schemas-upnp-org:service:RenderingControl:1';
    switch (action) {
        case 'SetAVTransportURI': {
            tv.uri = unescape(tag(body, 'CurrentURI') || '');
            tv.metadata = unescape(tag(body, 'CurrentURIMetaData') || '');
            const duration = tv.metadata.match(/duration="([\d:.]+)"/)?.[1];
            tv.durationMs = duration ? parseTime(duration) : 0;
            const offset = Number(new URL(tv.uri).searchParams.get('t') || 0) * 1000;
            tv.state = 'STOPPED'; tv.basePosition = 0;
            log(`SetAVTransportURI ${tv.uri}\n    title="${tag(tv.metadata, 'dc:title') || tag(tv.metadata, 'title')}" duration=${duration} protocol=${tv.metadata.match(/protocolInfo="([^"]+)"/)?.[1]} (stream starts at ${offset / 1000}s)`);
            return soap(AV, action, '');
        }
        case 'Play':
            if (tv.state !== 'PLAYING') { tv.startedAt = Date.now(); if (tv.state === 'STOPPED') startFetching(); }
            tv.state = 'PLAYING'; log('Play'); return soap(AV, action, '');
        case 'Pause': tv.basePosition = positionMs(); tv.state = 'PAUSED_PLAYBACK'; log('Pause at', time(tv.basePosition)); return soap(AV, action, '');
        case 'Stop': tv.basePosition = positionMs(); tv.state = 'STOPPED'; tv.fetch?.abort(); log('Stop'); return soap(AV, action, '');
        case 'Seek': {
            tv.basePosition = parseTime(tag(body, 'Target')); tv.startedAt = Date.now();
            log('Seek to', tag(body, 'Target')); return soap(AV, action, '');
        }
        case 'GetTransportInfo':
            positionMs();
            return soap(AV, action, `<CurrentTransportState>${tv.state}</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>`);
        case 'GetPositionInfo': {
            const relative = positionMs();
            return soap(AV, action, `<Track>1</Track><TrackDuration>${time(tv.durationMs)}</TrackDuration><TrackURI></TrackURI><RelTime>${time(relative)}</RelTime><AbsTime>NOT_IMPLEMENTED</AbsTime>`);
        }
        case 'GetVolume': return soap(RC, action, `<CurrentVolume>${tv.volume}</CurrentVolume>`);
        case 'SetVolume': tv.volume = Number(tag(body, 'DesiredVolume')); log('Volume', tv.volume); return soap(RC, action, '');
        default: return null;
    }
}

http.createServer((request, response) => {
    let body = '';
    request.on('data', chunk => { body += chunk; });
    request.on('end', () => {
        if (request.method === 'GET' && request.url === '/desc.xml') {
            log('description read by', request.headers['user-agent']);
            response.writeHead(200, { 'Content-Type': 'text/xml; charset="utf-8"' }).end(description);
            return;
        }
        if (request.method === 'POST' && request.url.startsWith('/ctl/')) {
            const action = (request.headers.soapaction || '').replace(/"/g, '').split('#')[1];
            const answer = control(action, body);
            if (answer) { response.writeHead(200, { 'Content-Type': 'text/xml; charset="utf-8"' }).end(answer); return; }
            log('unsupported action', action);
            response.writeHead(500, { 'Content-Type': 'text/xml' }).end(`<s:Envelope><s:Body><s:Fault><detail><UPnPError><errorCode>401</errorCode></UPnPError></detail></s:Fault></s:Body></s:Envelope>`);
            return;
        }
        response.writeHead(404).end();
    });
}).listen(port, '127.0.0.1', () => log(`Fake TV on http://127.0.0.1:${port}/desc.xml (speed x${speed})`));
