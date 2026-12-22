// Everything around the map: the panel, the buttons, the clicked place, and the names shown on the map.
'use strict';

// Kept in this browser; without storage (private windows) everything still works, just not remembered.
const saved = (() => { try { return JSON.parse(localStorage.getItem('feathermap')) ?? {}; } catch { return {}; } })();
const keep = () => { try { localStorage.setItem('feathermap', JSON.stringify(saved)); } catch { /* not remembered */ } };
saved.layers = layers;
const small = matchMedia('(max-width: 600px)');

let players = [], pins = [], allAreas = [], info = { title: 'FeatherMap', players: true };
let following = null, spot = null, flight = null, offline = false;

const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; e.append(...kids); return e; };
const hex = rgb => '#' + rgb.toString(16).padStart(6, '0');
const chevron = () => { const t = document.createElement('template'); t.innerHTML = '<svg viewBox="0 0 16 16"><path d="M4 6l4 4 4-4"/></svg>'; return t.content.firstChild; };
/** The player's face from the server; left out if the server has none. */
function face(p) {
  const img = el('img', 'face'); img.alt = ''; img.src = 'api/head/' + p.uuid + '.png';
  img.onerror = () => img.remove();
  return img;
}
const middle = a => a.points.reduce((m, [x, z]) => [m[0] + x / a.points.length, m[1] + z / a.points.length], [0, 0]);

// ---- moving the camera ----
/** Glides to a place; far places are jumped to, since the land between would have to load. */
function fly(x, z, dist = cam.dist) {
  stopFollowing();
  if (Math.hypot(x - cam.x, z - cam.z) > 400) { Object.assign(cam, { x, z, dist }); moved(); }
  else flight = { from: { x: cam.x, z: cam.z, dist: cam.dist, yaw: cam.yaw, pitch: cam.pitch }, to: { x, z, dist, yaw: cam.yaw, pitch: cam.pitch }, start: performance.now() };
  if (small.matches) fold(true);
  redraw();
}
function turn(yaw, pitch) {
  const from = { x: cam.x, z: cam.z, dist: cam.dist, yaw: Math.atan2(Math.sin(cam.yaw), Math.cos(cam.yaw)), pitch: cam.pitch };
  flight = { from, to: { ...from, yaw: yaw ?? from.yaw, pitch }, start: performance.now() };
  redraw();
}
/** One step of a glide or of following a player; called for every picture. */
function glide() {
  if (flight) {
    const t = Math.min(1, (performance.now() - flight.start) / 350), k = 1 - (1 - t) ** 3;
    for (const n in flight.to) cam[n] = flight.from[n] + (flight.to[n] - flight.from[n]) * k;
    if (t === 1) flight = null;
    moved();
  } else if (following) {
    const p = players.find(p => p.uuid === following);
    if (p && p.world === world && Math.hypot(p.x - cam.x, p.z - cam.z) > 0.05) {
      cam.x += (p.x - cam.x) * 0.08; cam.z += (p.z - cam.z) * 0.08;
      moved();
    }
  }
}
for (const type of ['pointerdown', 'wheel']) canvas.addEventListener(type, () => { flight = null; }, { passive: true });

function follow(p) {
  if (p.world !== world) openWorld(worlds.find(w => w.name === p.world), { x: p.x, y: p.y, z: p.z });
  fly(p.x, p.z, Math.min(cam.dist, 80));
  following = p.uuid;
  $('chip').firstElementChild.textContent = T.follow(p.name);
  $('chip').hidden = false;
  drawList();
}
function stopFollowing() {
  if (!following) return;
  following = null; $('chip').hidden = true;
  drawList();
}
$('chip').lastElementChild.textContent = T.stop;
$('chip').lastElementChild.onclick = stopFollowing;

// ---- buttons ----
const isFlat = () => cam.pitch > Math.PI / 2 - 0.01;
function showView() {
  $('north').firstElementChild.style.transform = `rotate(${cam.yaw}rad)`;
  const flat = isFlat();
  $('flat').textContent = flat ? '3D' : '2D';
  $('flat').title = flat ? T.tilt : T.flat;
}
$('north').onclick = () => turn(0, cam.pitch);
$('flat').onclick = () => {
  if (isFlat()) turn(null, savedPitch);
  else { savedPitch = cam.pitch; turn(null, Math.PI / 2 - 0.001); }
};
const zoomBy = f => { flight = { from: { dist: cam.dist }, to: { dist: Math.min(MAX_DIST, Math.max(6, cam.dist * f)) }, start: performance.now() }; redraw(); };
$('in').onclick = () => zoomBy(0.6);
$('out').onclick = () => zoomBy(1 / 0.6);
for (const [id, text] of [['north', T.north], ['in', T.zoomIn], ['out', T.zoomOut], ['spotclose', T.close]]) { $(id).title = text; $(id).setAttribute('aria-label', text); }

function theme() {
  const dark = saved.theme ? saved.theme === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  $('theme').textContent = dark ? T.light : T.dark;
  SKY = dark ? [0.075, 0.086, 0.106] : [0.875, 0.906, 0.933];
  if (gl) gl.clearColor(...SKY, 1);
  redraw();
  return dark;
}
$('theme').onclick = () => { saved.theme = document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark'; keep(); theme(); };
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', theme);

function fold(closed) {
  $('panel').classList.toggle('closed', closed);
  $('fold').setAttribute('aria-expanded', String(!closed));
}
$('fold').onclick = () => {
  const closed = !$('panel').classList.contains('closed');
  fold(closed);
  if (!small.matches) { saved.closed = closed; keep(); }
};

addEventListener('keydown', e => {
  if (e.key === 'Escape') { hideSpot(); $('search').blur(); return; }
  if (e.target.matches('input, select') || e.metaKey || e.ctrlKey || e.altKey) return;
  const step = 60, keys = { ArrowUp: [0, step], ArrowDown: [0, -step], ArrowLeft: [step, 0], ArrowRight: [-step, 0] };
  if (keys[e.key]) { flight = null; pan(...keys[e.key]); moved(); }
  else if (e.key === '+' || e.key === '=') zoomBy(0.6);
  else if (e.key === '-') zoomBy(1 / 0.6);
  else if (e.key === '/') { fold(false); $('search').focus(); }
  else return;
  e.preventDefault();
});

// ---- the clicked place ----
function clicked(x, y) {
  const at = pick(x, y);
  if (!at || spot) return hideSpot(); // a click elsewhere puts the open one away
  spot = at;
  $('spotpos').textContent = `${at.x}, ${at.y}, ${at.z}`;
  $('copypos').textContent = T.copyPos;
  $('copylink').textContent = T.copyLink;
  $('spot').hidden = false;
  redraw();
}
function hideSpot() { spot = null; $('spot').hidden = true; }
$('spotclose').onclick = hideSpot;
async function copy(button, text) {
  try { await navigator.clipboard.writeText(text); }
  catch { // plain http pages have no clipboard of their own
    const t = el('textarea'); t.value = text; t.style.position = 'fixed'; t.style.opacity = 0;
    document.body.append(t); t.select(); document.execCommand('copy'); t.remove();
  }
  button.textContent = T.copied;
}
$('copypos').onclick = e => copy(e.currentTarget, `${spot.x} ${spot.y} ${spot.z}`);
$('copylink').onclick = e => {
  const deg = r => Math.round(r * 180 / Math.PI);
  copy(e.currentTarget, `${location.origin}${location.pathname}#${encodeURIComponent(world)}:${spot.x},${spot.z},${Math.round(cam.dist)},${deg(cam.yaw)},${deg(cam.pitch)}`);
};

// ---- the list ----
const open = saved.open ??= { players: true, pins: true };
function section(id, title, count, rows, always) {
  const s = el('section', 'sect'), shown = always || open[id];
  const head = el('button', '', title, el('b', '', count === null ? '' : String(count)), chevron());
  head.type = 'button'; head.setAttribute('aria-expanded', String(!!shown));
  head.onclick = () => { open[id] = !open[id]; keep(); drawList(); };
  s.classList.toggle('open', !!shown);
  s.append(head);
  if (shown) s.append(rows.length ? el('ul', '', ...rows.map(r => el('li', '', r))) : el('p', 'empty', T.nobody));
  return s;
}
function row(kids, note, onclick, on) {
  const b = el('button', 'row' + (on ? ' on' : ''), ...kids, el('small', '', note));
  b.type = 'button'; b.onclick = onclick;
  return b;
}
const square = c => { const i = el('i'); i.style.setProperty('--c', c); return i; };
const worldName = w => /^world(_nether|_the_end)?$/.test(w.name) ? T.envs[w.env] ?? w.name : w.name;
let drawn = '';
function drawList() {
  const find = $('search').value.trim().toLowerCase(), hit = name => name.toLowerCase().includes(find);
  const places = allAreas.filter(a => a.label && hit(a.label)), here = pins.filter(p => hit(p.label)), who = players.filter(p => hit(p.name));
  // Only when something changed, so a list being scrolled or clicked is not replaced under the pointer.
  const now = JSON.stringify([find, open, layers, following, world, who.map(p => [p.uuid, p.world, Math.round(p.x), Math.round(p.z)]), here, places.map(a => [a.label, a.points[0]])]);
  if (now === drawn) return;
  drawn = now;
  const parts = [], spotAt = /^(-?\d+)[\s,]+(?:(-?\d+)[\s,]+)?(-?\d+)$/.exec(find);
  if (spotAt) parts.push(el('div', '', row([el('span', '', T.go)], `${spotAt[1]}, ${spotAt[3]}`, () => fly(+spotAt[1] + 0.5, +spotAt[3] + 0.5))));
  if (info.players && (!find || who.length)) {
    parts.push(section('players', T.players, who.length, who.map(p => row([face(p), el('span', '', p.name)],
      p.world === world ? `${Math.round(p.x)}, ${Math.round(p.z)}` : worldName(worlds.find(w => w.name === p.world) ?? { name: p.world }), () => follow(p), p.uuid === following)), find));
  }
  if (here.length) parts.push(section('pins', T.pins, here.length, here.map(p => row([square('var(--ink)'), el('span', '', p.label)], `${p.x}, ${p.z}`, () => fly(p.x + 0.5, p.z + 0.5, Math.min(cam.dist, 100)))), find));
  if (places.length) {
    parts.push(section('places', T.places, places.length, places.slice(0, 200).map(a => {
      const [x, z] = middle(a), wide = Math.max(...a.points.map(p => Math.hypot(p[0] - x, p[1] - z)));
      return row([square(hex(a.rgb)), el('span', '', a.label)], `${Math.round(x)}, ${Math.round(z)}`, () => fly(x, z, Math.min(MAX_DIST, Math.max(60, wide * 3))));
    }), find));
  }
  if (!find) {
    const kinds = [...(info.players ? ['players'] : []), ...(pins.length ? ['pins'] : []), ...['region', 'claim', 'border'].filter(k => allAreas.some(a => a.kind === k))];
    if (kinds.length) {
      parts.push(section('show', T.show, null, kinds.map(k => {
        const box = el('input'); box.type = 'checkbox'; box.checked = layers[k] !== false;
        box.onchange = () => { layers[k] = box.checked; keep(); setAreas(allAreas); drawList(); };
        return el('label', 'row', box, el('span', '', T[k]));
      })));
    }
  } else if (!parts.length) parts.push(el('p', 'empty', T.none));
  const top = $('list').scrollTop;
  $('list').replaceChildren(...parts);
  $('list').scrollTop = top;
}
$('search').placeholder = T.search;
$('search').setAttribute('aria-label', T.search);
$('search').oninput = drawList;
$('search').onkeydown = e => { if (e.key === 'Enter') $('list').querySelector('.row')?.click(); };
$('world').setAttribute('aria-label', T.world);
$('world').onchange = () => { stopFollowing(); openWorld(worlds.find(w => w.name === $('world').value), null); };

// ---- news from the server ----
function showStatus() { $('status').textContent = offline ? T.lost : inflight ? T.loading(inflight) : ''; }
function gotAreas(list) { allAreas = list; setAreas(list); drawList(); }
async function loadPins() {
  const w = world;
  try {
    const list = await (await fetch('api/pins/' + encodeURIComponent(w))).json();
    if (w === world) { pins = list; drawList(); redraw(); }
  } catch { /* the server may be restarting */ }
}
function worldOpened() {
  allAreas = []; pins = []; flight = null;
  hideSpot();
  loadAreas(); loadPins(); drawList();
}
setInterval(() => { if (world && !document.hidden) loadPins(); }, 15000);
async function pollPlayers() {
  if (!document.hidden) {
    try {
      players = await (await fetch('api/players')).json();
      offline = false;
      const p = following && players.find(p => p.uuid === following);
      if (following && !p) stopFollowing();
      else if (p && p.world !== world) follow(p);
      redraw(); drawList();
    } catch { offline = true; }
    showStatus();
  }
  setTimeout(pollPlayers, 2000);
}

// ---- names on the map ----
const labels = new Map();
/** Where a point of the world is on the page, or null when it is behind the camera. */
function onPage(wx, wy, wz) {
  const x = wx - cam.x, y = wy - cam.y, z = wz - cam.z, w = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
  if (w <= 0) return null;
  return [((vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / w * 0.5 + 0.5) * canvas.clientWidth, (0.5 - (vp[1] * x + vp[5] * y + vp[9] * z + vp[13]) / w * 0.5) * canvas.clientHeight];
}
function placeLabels() {
  if (!vp) return;
  const seen = new Set();
  const put = (id, x, y, z, make) => {
    const at = onPage(x, y, z);
    if (!at) return;
    let e = labels.get(id);
    if (!e) { e = make(); $('labels').append(e); labels.set(id, e); }
    e.style.transform = `translate(${at[0].toFixed(1)}px, ${at[1].toFixed(1)}px) translate(-50%, calc(-100% - 4px))`;
    seen.add(id);
  };
  // The names nearest the middle of the view, when close enough to read them.
  const near = (list, place, most) => list.map(o => [o, ...place(o)]).map(o => [...o, Math.hypot(o[1] - cam.x, o[2] - cam.z)])
    .filter(o => o[3] < cam.dist * 1.5 + 40).sort((a, b) => a[3] - b[3]).slice(0, most);
  if (cam.dist < 300) {
    for (const [a, x, z] of near(areas.filter(a => a.label), middle, 20)) {
      put(`area:${a.kind}:${a.label}:${x}:${z}`, x, a.y1, z, () => { const e = el('div', 'label area', a.label); e.style.setProperty('--c', hex(a.rgb)); return e; });
    }
  }
  if (layers.pins !== false) for (const [p] of near(pins, p => [p.x, p.z], 50)) put(`pin:${p.label}:${p.x}:${p.z}`, p.x + 0.5, p.y + 1, p.z + 0.5, () => el('div', 'label pin', p.label));
  if (layers.players !== false) for (const p of players) if (p.world === world) put(p.uuid, p.x, p.y + 2, p.z, () => el('div', 'label player', face(p), p.name));
  for (const [id, e] of labels) if (!seen.has(id)) { e.remove(); labels.delete(id); }
  if (spot) {
    const at = onPage(spot.x + 0.5, spot.y, spot.z + 0.5);
    $('spot').style.visibility = at ? '' : 'hidden';
    if (at) { $('spot').style.left = at[0] + 'px'; $('spot').style.top = at[1] + 'px'; }
  }
}

async function start() {
  if (!gl) { $('nogl').textContent = T.nogl; $('nogl').hidden = false; return; }
  setupGL();
  theme();
  fold(small.matches || !!saved.closed);
  try { info = await (await fetch('api/info')).json(); } catch { /* the built-in name */ }
  document.title = $('title').textContent = info.title;
  await loadTextures();
  worlds = await (await fetch('api/worlds')).json();
  for (const w of worlds) {
    const o = document.createElement('option');
    o.value = w.name; o.textContent = worldName(w);
    $('world').append(o);
  }
  // #world:x,z,dist,yaw,pitch
  let w = worlds[0], at = null;
  const m = /^#([^:]+):(-?\d+),(-?\d+),(\d+),(-?\d+),(\d+)$/.exec(location.hash);
  if (m) {
    const found = worlds.find(x => x.name === decodeURIComponent(m[1]));
    if (found) {
      w = found;
      const r = d => +d * Math.PI / 180;
      at = { x: +m[2] + 0.5, z: +m[3] + 0.5, y: found.spawn[1], dist: Math.min(MAX_DIST, Math.max(6, +m[4])), yaw: r(m[5]), pitch: clampPitch(r(m[6])) };
    }
  }
  openWorld(w, at);
  requestAnimationFrame(frame);
  pollPlayers();
  pollChanges();
  setInterval(schedule, 1000);
}
addEventListener('hashchange', () => location.reload()); // a link pasted into an open page
start();
