// Everything around the map: the sidebar, the buttons, the clicked block, and the names shown on the map.
'use strict';

// Kept in this browser; without storage (private windows) everything still works, just not remembered.
const saved = (() => { try { return JSON.parse(localStorage.getItem('feathermap')) ?? {}; } catch { return {}; } })();
const keep = () => { try { localStorage.setItem('feathermap', JSON.stringify(saved)); } catch { /* not remembered */ } };
saved.layers = layers;
const small = matchMedia('(max-width: 600px)');

let players = [], pins = [], allAreas = [], info = { title: 'FeatherMap', players: true };
let following = null, spot = null, flight = null, offline = false, tab = saved.tab ?? 'players';

const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; e.append(...kids); return e; };
const hex = rgb => '#' + rgb.toString(16).padStart(6, '0');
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
for (const [id, text] of [['north', T.north], ['in', T.zoomIn], ['out', T.zoomOut], ['spotclose', T.close], ['shut', T.closePanel], ['menu', T.openPanel]]) { $(id).title = text; $(id).setAttribute('aria-label', text); }

function theme() {
  const dark = saved.theme ? saved.theme === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  SKY = dark ? [0.075, 0.086, 0.106] : [0.875, 0.906, 0.933];
  if (gl) gl.clearColor(...SKY, 1);
  redraw();
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', theme);

/** Hides the sidebar; on phones only its tabs stay, at the bottom. */
function fold(closed) {
  document.body.classList.toggle('closed', closed);
  showTabs();
  redraw();
}
$('shut').onclick = () => { fold(true); if (!small.matches) { saved.closed = true; keep(); } };
$('menu').onclick = () => { fold(false); saved.closed = false; keep(); };

// ---- coordinates ----
/** The middle of the view, unless someone is typing there. */
function showCoords() {
  if (!$('coords').contains(document.activeElement)) { $('cx').value = Math.floor(cam.x); $('cz').value = Math.floor(cam.z); }
}
for (const id of ['cx', 'cz']) {
  $(id).onfocus = e => e.target.select();
  $(id).oninput = e => e.target.classList.remove('wrong');
  $(id).onblur = () => setTimeout(() => { $(id).classList.remove('wrong'); showCoords(); }, 200); // not before the Go button had its click
  // "x z" or "x y z" pasted into either box fills both.
  $(id).onpaste = e => {
    const n = e.clipboardData.getData('text').match(/-?\d+(\.\d+)?/g) ?? [];
    if (n.length < 2) return;
    e.preventDefault();
    $('cx').value = Math.floor(n[0]); $('cz').value = Math.floor(n[n.length > 2 ? 2 : 1]);
  };
}
$('coords').onsubmit = e => {
  e.preventDefault();
  const [x, z] = ['cx', 'cz'].map(id => Number($(id).value.trim() || NaN));
  for (const [id, v] of [['cx', x], ['cz', z]]) $(id).classList.toggle('wrong', !(Math.abs(v) <= 3e7));
  if (!(Math.abs(x) <= 3e7 && Math.abs(z) <= 3e7)) return;
  document.activeElement.blur();
  fly(Math.floor(x) + 0.5, Math.floor(z) + 0.5);
};
$('go').textContent = T.go;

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

// ---- the clicked block ----
let names = {}; // the game's own names in the page's language: { blocks: { id: name }, biomes: ... }
const nameOf = (kind, id) => names[kind]?.[id] ?? words(id);
const words = id => id.replace(/^\w+:/, '').split(/[_/]/).map(w => w[0].toUpperCase() + w.slice(1)).join(' ');
function picked(hit) {
  if (!hit || (spot && hit.x === spot.x && hit.y === spot.y && hit.z === spot.z)) return hideSpot();
  showSpot(hit);
}
function showSpot(b) {
  spot = b;
  $('spotname').textContent = b.name ? nameOf('blocks', b.name) : T.block;
  $('spotbiome').textContent = b.biome ? nameOf('biomes', b.biome) : '';
  for (const n of ['x', 'y', 'z']) $('spot' + n).textContent = b[n];
  $('copypos').textContent = T.copyPos;
  $('copylink').textContent = T.copyLink;
  $('spot').hidden = false;
  frameBlock(b);
}
function hideSpot() {
  if (!spot) return;
  spot = null; $('spot').hidden = true;
  frameBlock(null);
}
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
  copy(e.currentTarget, `${location.origin}${location.pathname}#${encodeURIComponent(world)}:${spot.x},${spot.z},${Math.round(cam.dist)},${deg(cam.yaw)},${deg(cam.pitch)}@${spot.x},${spot.y},${spot.z}`);
};

// ---- the sidebar ----
const tabs = ['players', 'places', 'view'];
for (const id of tabs) {
  const b = el('button', '', el('span', '', T[id]), el('b'));
  b.type = 'button'; b.dataset.tab = id; b.setAttribute('role', 'tab');
  b.onclick = () => {
    if (small.matches && !document.body.classList.contains('closed') && tab === id && !$('search').value) return fold(true);
    tab = saved.tab = id; keep(); $('search').value = '';
    if (small.matches) fold(false);
    showTabs(); drawList();
  };
  $('tabs').append(b);
}
function showTabs() {
  const none = small.matches && document.body.classList.contains('closed') || $('search').value.trim() !== '';
  for (const b of $('tabs').children) b.setAttribute('aria-selected', String(!none && b.dataset.tab === tab));
}
const group = (title, kids) => el('section', '', ...(title ? [el('h2', '', title)] : []), ...kids);
function row(kids, note, onclick, on) {
  const b = el('button', 'row' + (on ? ' on' : ''), ...kids, el('small', '', note));
  b.type = 'button'; b.onclick = onclick;
  return b;
}
const square = c => { const i = el('i'); i.style.setProperty('--c', c); return i; };
const worldName = w => /^world(_nether|_the_end)?$/.test(w.name) ? T.envs[w.env] ?? w.name : w.name;

const playerRows = list => list.map(p => row([face(p), el('span', '', p.name)],
  p.world === world ? `${Math.floor(p.x)}, ${Math.floor(p.z)}` : worldName(worlds.find(w => w.name === p.world) ?? { name: p.world }), () => follow(p), p.uuid === following));
function placeRows(find) {
  const hit = name => name.toLowerCase().includes(find), out = [], w = worlds.find(w => w.name === world);
  const go = (x, z, dist) => () => fly(x + 0.5, z + 0.5, dist ?? Math.min(cam.dist, 100));
  const own = pins.filter(p => hit(p.label)).map(p => row([square('var(--ink)'), el('span', '', p.label)], `${p.x}, ${p.z}`, go(p.x, p.z)));
  if (w && hit(T.spawn)) own.unshift(row([square('var(--soft)'), el('span', '', T.spawn)], `${w.spawn[0]}, ${w.spawn[2]}`, go(w.spawn[0], w.spawn[2])));
  if (own.length) out.push(group(T.pins, own));
  for (const kind of ['region', 'claim']) {
    const list = allAreas.filter(a => a.kind === kind && a.label && hit(a.label));
    if (!list.length) continue;
    out.push(group(`${T[kind]} ${list.length}`, list.slice(0, 200).map(a => {
      const [x, z] = middle(a).map(Math.floor), wide = Math.max(...a.points.map(p => Math.hypot(p[0] - x, p[1] - z)));
      return row([square(hex(a.rgb)), el('span', '', a.label)], `${x}, ${z}`, go(x, z, Math.min(MAX_DIST, Math.max(60, wide * 3))));
    })));
  }
  return out;
}
function viewRows() {
  const kinds = [...(info.players ? ['players'] : []), 'pins', ...['region', 'claim', 'border'].filter(k => allAreas.some(a => a.kind === k))];
  const boxes = kinds.map(k => {
    const box = el('input'); box.type = 'checkbox'; box.checked = layers[k] !== false;
    box.onchange = () => { layers[k] = box.checked; keep(); setAreas(allAreas); };
    return el('label', 'row', el('span', '', T[k]), box);
  });
  const choice = el('div', 'choice', ...[[undefined, T.auto], ['light', T.light], ['dark', T.dark]].map(([value, text]) => {
    const b = el('button', '', text); b.type = 'button'; b.setAttribute('aria-pressed', String(saved.theme === value));
    b.onclick = () => { saved.theme = value; keep(); theme(); drawList(); };
    return b;
  }));
  return [group(T.layers, boxes), group(T.theme, [choice])];
}
let drawn = '';
function drawList() {
  const find = $('search').value.trim().toLowerCase();
  // Only when something changed, so a list being scrolled or clicked is not replaced under the pointer.
  const now = JSON.stringify([find, tab, saved.theme, following, world, info, players.map(p => [p.uuid, p.world, Math.floor(p.x), Math.floor(p.z)]), pins, allAreas.map(a => [a.kind, a.label, a.points[0]])]);
  if (now === drawn) return;
  drawn = now;
  $('tabs').firstElementChild.hidden = !info.players;
  if (!info.players && tab === 'players') tab = 'places';
  $('tabs').firstElementChild.lastElementChild.textContent = players.length || '';
  showTabs();
  let parts;
  if (find) {
    const who = playerRows(players.filter(p => p.name.toLowerCase().includes(find)));
    parts = [...(who.length ? [group(T.players, who)] : []), ...placeRows(find)];
    if (!parts.length) parts = [el('p', '', T.none)];
  } else if (tab === 'players') parts = players.length ? [group('', playerRows(players))] : [el('p', '', T.nobody)];
  else parts = tab === 'places' ? placeRows('') : viewRows();
  const top = $('list').scrollTop;
  $('list').replaceChildren(...parts);
  $('list').scrollTop = top;
}
$('search').placeholder = T.search;
$('search').setAttribute('aria-label', T.search);
$('search').oninput = drawList;
$('search').onkeydown = e => { if (e.key === 'Enter') $('list').querySelector('button.row')?.click(); };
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
    const at = onPage(spot.x + 0.5, spot.y + 1, spot.z + 0.5);
    $('spot').style.visibility = at ? '' : 'hidden';
    if (at) {
      // Kept inside the map: under the block when there is no room above it, and moved in from the sides.
      const half = $('spot').offsetWidth / 2 + 8, x = Math.max(half, Math.min(canvas.clientWidth - half, at[0]));
      const below = at[1] < $('spot').offsetHeight + 76, low = below && onPage(spot.x + 0.5, spot.y, spot.z + 0.5);
      $('spot').classList.toggle('below', below);
      $('spot').style.left = x + 'px'; $('spot').style.top = (low ? low[1] : at[1]) + 'px';
      $('spot').style.setProperty('--at', at[0] - x + 'px');
      $('spot').classList.toggle('off', Math.abs(at[0] - x) > half - 16);
    }
  }
}

async function start() {
  if (!gl) { $('nogl').textContent = T.nogl; $('nogl').hidden = false; return; }
  setupGL();
  theme();
  fold(small.matches || !!saved.closed);
  drawList();
  try { info = await (await fetch('api/info')).json(); } catch { /* the built-in name */ }
  fetch(`api/names/${ja ? 'ja' : 'en'}.json`).then(r => r.ok ? r.json() : {}).then(n => { names = n; if (spot) showSpot(spot); }).catch(() => { /* ids are shown */ });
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
  const m = /^#([^:]+):(-?\d+),(-?\d+),(\d+),(-?\d+),(\d+)(?:@(-?\d+),(-?\d+),(-?\d+))?$/.exec(location.hash);
  if (m) {
    const found = worlds.find(x => x.name === decodeURIComponent(m[1]));
    if (found) {
      w = found;
      const r = d => +d * Math.PI / 180;
      at = { x: +m[2] + 0.5, z: +m[3] + 0.5, y: found.spawn[1], dist: Math.min(MAX_DIST, Math.max(6, +m[4])), yaw: r(m[5]), pitch: clampPitch(r(m[6])) };
    }
  }
  openWorld(w, at);
  if (at && m[7] !== undefined) showSpot({ x: +m[7], y: +m[8], z: +m[9] });
  requestAnimationFrame(frame);
  pollPlayers();
  pollChanges();
  setInterval(schedule, 1000);
}
addEventListener('hashchange', () => location.reload()); // a link pasted into an open page
start();
