// Everything over the map, laid out like Google Maps: search, the panel under it, layers, buttons, and the names on
// the map. Buttons, chips, lists and switches are Google's Material Web, packed with its icons in material.js.
'use strict';

// Kept in this browser; without storage (private windows) everything still works, just not remembered.
const saved = (() => { try { return JSON.parse(localStorage.getItem('feathermap')) ?? {}; } catch { return {}; } })();
const keep = () => { try { localStorage.setItem('feathermap', JSON.stringify(saved)); } catch { /* not remembered */ } };
saved.layers = layers;
const small = matchMedia('(max-width: 700px)');

let players = [], unseen = [], pins = [], allAreas = [], info = { title: 'FeatherMap', players: true };
let following = null, spot = null, flight = null, offline = false;
let view = null; // what the panel shows: 'players', 'pins', 'areas', 'place' (one block, marker, area or player), or null
// What was chosen by name or coordinates: { kind: 'pin' | 'coords' | 'area' | 'player', label, ... }; null for a clicked block.
let chosen = null, cameFrom = null;

const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; e.append(...kids); return e; };
const hex = rgb => '#' + rgb.toString(16).padStart(6, '0');
function icon(name, slot) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  s.setAttribute('viewBox', '0 -960 960 960'); s.setAttribute('class', 'i'); s.setAttribute('aria-hidden', 'true');
  p.setAttribute('d', ICONS[name]); s.append(p);
  if (slot) s.slot = slot;
  return s;
}
const name = (e, text) => { e.title = text; e.setAttribute('aria-label', text); return e; };
function iconButton(id, text, onclick, tag = 'md-icon-button') {
  const b = name(el(tag, '', icon(id)), text);
  b.onclick = onclick;
  return b;
}
/** The player's face from the server; left out if the server has none. */
function face(p) {
  const img = el('img', 'face'); img.alt = ''; img.src = `${baseOf(p.server)}api/head/${encodeURIComponent(p.uuid)}.png`;
  img.onerror = () => img.replaceWith(Object.assign(icon('person'), { slot: img.slot }));
  return img;
}
const middle = a => a.points.reduce((m, [x, z]) => [m[0] + x / a.points.length, m[1] + z / a.points.length], [0, 0]);
// Markers as other plugins may give them: a picture in a coloured circle; without one, the red pin.
const MARKS = { shop: 'storefront', home: 'home', warp: 'cyclone', flag: 'flag', star: 'star', info: 'info', warning: 'warning', castle: 'castle', train: 'train', boat: 'sailing', mine: 'hardware', farm: 'agriculture', event: 'celebration' };
function markOf(p) {
  const e = MARKS[p.icon] ? el('span', 'mark', icon(MARKS[p.icon] + '-fill')) : icon('location_on-fill');
  if (!MARKS[p.icon]) e.classList.add('drop');
  if (p.rgb !== undefined) e.style.setProperty('--c', hex(p.rgb));
  return e;
}
/** What sort of marker or area it is: one of the built-in ones, or the name its plugin gave the group. */
const sortOf = (kind, id = server) => T[kind] ?? serverOf(id)?.groups?.find(g => g.id === kind)?.name ?? '';
const baseOf = id => id === 'this' ? '' : `s/${id}/`;
const serverOf = id => servers.find(s => s.id === id);
const isHere = o => o.server === server && o.world === world;
/** Where something is, as far as that is not where the page is: "Creative · Nether". */
function whereabouts(o) { return isHere(o) ? '' : placeName(o, o.server !== server); }
function placeName(o, withServer) {
  const s = serverOf(o.server), w = worldName(s?.worlds?.find(w => w.name === o.world) ?? { name: o.world });
  return !withServer ? w : `${s?.name ?? o.server} · ${w}`;
}
const worldName = w => w.label ? w.label : /^world(_nether|_the_end)?$/.test(w.name) ? T.envs[w.env] ?? w.name : w.name;

// ---- moving the camera ----
/** Glides to a place; far places are jumped to, since the land between would have to load. */
function fly(x, z, dist = cam.dist, y) {
  stopFollowing();
  zooming = coast = null; stretch = 1;
  if (small.matches && view !== 'place') show(null);
  landing = true; landAt = { x, z, y };
  const by = besidePanel(dist);
  x += by[0]; z += by[1];
  if (Math.hypot(x - cam.x, z - cam.z) > 400) { Object.assign(cam, { x, z, dist }); moved(); }
  else flight = { from: { x: cam.x, z: cam.z, dist: cam.dist, yaw: cam.yaw, pitch: cam.pitch }, to: { x, z, dist, yaw: cam.yaw, pitch: cam.pitch }, start: performance.now() };
  redraw();
}
/** How far the camera stands off a place, so the place is in the middle of what the panel leaves free. */
function besidePanel(dist = cam.dist) {
  if ($('panel').hidden) return [0, 0];
  const { x, z, dist: was } = cam, h = canvas.clientHeight;
  cam.dist = dist;
  // On phones half the page: the sheet may still grow to that when the block is known.
  if (small.matches) shift(0, (h / 2 + 110) / 2 - h / 2);
  else shift(($('left').offsetLeft + $('panel').offsetWidth) / 2, 0);
  const by = [cam.x - x, cam.z - z];
  Object.assign(cam, { x, z, dist: was });
  return by;
}
function turn(yaw, pitch) {
  zooming = coast = null;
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
    const by = besidePanel(), dx = p ? p.x + by[0] - cam.x : 0, dz = p ? p.z + by[1] - cam.z : 0;
    if (p) landAt = { x: p.x, y: p.y, z: p.z };
    if (p && isHere(p) && Math.hypot(dx, dz) > 0.05) {
      cam.x += dx * 0.08; cam.z += dz * 0.08;
      moved();
    }
  }
}
for (const type of ['pointerdown', 'wheel']) canvas.addEventListener(type, () => { flight = null; }, { passive: true });

async function follow(p) {
  if (!isHere(p) && !await goTo(p.server, p.world, { x: p.x, y: p.y, z: p.z })) return;
  fly(p.x, p.z, Math.min(cam.dist, 80));
  following = p.uuid; lostAt = 0;
  snack();
  draw();
}
// ---- another world or server ----
let going = 0; // the newest wish to go somewhere; older ones still loading are dropped
/** Opens a world, on another server too; false if that is not possible or something else was chosen meanwhile. */
async function goTo(id, name, at) {
  const to = serverOf(id), mine = ++going;
  if (id !== server || !world) {
    if (!to?.up || !to.worlds?.length) { snack(T.away(to?.name ?? id)); return false; }
    const from = baseOf(id), [textures, words] = await Promise.all([loadTextures(from),
      fetch(`${from}api/names/${ja ? 'ja' : 'en'}.json`).then(r => r.ok ? r.json() : {}).catch(() => ({}))]); // without names ids are shown
    if (mine !== going) return false;
    server = id; base = from; names = words;
    useTextures(textures);
  }
  worlds = serverOf(id)?.worlds ?? to.worlds;
  const w = name === null ? worlds[0] : worlds.find(w => w.name === name);
  if (!w) return false;
  openWorld(w, at);
  showServer(); showTime();
  return true;
}
let lostAt = 0; // since when a followed player is on none of the servers, as while changing from one to another
function stopFollowing() {
  if (!following) return;
  following = null;
  snack(); draw();
}

// ---- the message at the bottom: a short word, or who is being followed ----
let snackTimer = 0;
function snack(text) {
  clearTimeout(snackTimer);
  const who = following && chosen?.uuid !== following && players.find(p => p.uuid === following);
  const [words, button] = $('snack').children;
  words.textContent = text ?? (who ? T.follow(who.name) : '');
  button.textContent = T.stop; button.hidden = !!text || !who;
  $('snack').hidden = !words.textContent;
  if (text) snackTimer = setTimeout(snack, 2000);
}
$('snack').lastElementChild.onclick = stopFollowing;

// ---- turning, zooming, scale ----
const isFlat = () => cam.pitch > Math.PI / 2 - 0.01;
function showView() {
  $('north').firstElementChild.style.transform = `rotate(${cam.yaw}rad)`;
  const flat = isFlat(), text = flat ? '3D' : '2D';
  if ($('flat').firstElementChild.textContent !== text) { $('flat').firstElementChild.textContent = text; name($('flat'), flat ? T.tilt : T.flat); }
}
$('north').onclick = () => turn(0, cam.pitch);
$('flat').onclick = () => {
  if (isFlat()) turn(null, savedPitch);
  else { savedPitch = cam.pitch; turn(null, Math.PI / 2 - 0.001); }
};
$('in').onclick = () => zoomTo(0.5);
$('out').onclick = () => zoomTo(2);
$('in').prepend(icon('add')); $('out').prepend(icon('remove'));
name($('north'), T.north); name($('in'), T.zoomIn); name($('out'), T.zoomOut);

/** The bar stands for a round number of blocks, at the middle of the view. */
let scaled = 0;
function showScale() {
  const per = 2 * cam.dist * Math.tan(FOV / 2) / canvas.clientHeight;
  if (per === scaled) return;
  scaled = per;
  const most = per * 100, ten = 10 ** Math.floor(Math.log10(most)), n = [5, 2, 1].map(k => k * ten).find(v => v <= most);
  $('scale').firstElementChild.textContent = T.blocks(n);
  $('scale').lastElementChild.style.width = Math.round(n / per) + 'px';
}

function theme() {
  const dark = saved.theme === 'dark';
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  SKY = dark ? [0.075, 0.086, 0.106] : [0.875, 0.906, 0.933];
  redraw();
}

// ---- pictures made of the game's textures ----
/** One side of a block, 16 by 16, in its biome's colours; null without the game's pictures. */
function tile(block, side, biome, shade = 255) {
  const tex = atlasFaces?.[block], slot = tex ? tex.f[side] : -1;
  if (slot < 0) return null;
  const c = el('canvas'), g = c.getContext('2d'), cols = atlasSize[0] / 16, t = tex.t[side];
  c.width = c.height = 16;
  const paint = () => g.drawImage(atlasPicture, slot % cols * 16, Math.floor(slot / cols) * 16, 16, 16, 0, 0, 16, 16);
  paint();
  g.globalCompositeOperation = 'multiply';
  const rgb = t >= 16 ? t & 0xffffff : t ? (biomeColours[biome] ?? biomeColours['minecraft:plains'])?.[t - 1] : undefined;
  if (rgb !== undefined) { g.fillStyle = hex(rgb); g.fillRect(0, 0, 16, 16); }
  g.fillStyle = `rgb(${shade} ${shade} ${shade})`; g.fillRect(0, 0, 16, 16);
  g.globalCompositeOperation = 'destination-in'; paint();
  return c;
}
/** A block as a cube seen from a corner, or one flat picture for plants and the like. */
function blockPicture(b) {
  if (!atlasFaces?.[b.name]) return null;
  const c = el('canvas'), g = c.getContext('2d');
  c.width = c.height = 128;
  g.imageSmoothingEnabled = false;
  const side = (i, shade, ...m) => { const p = tile(b.name, i, b.biome, shade); if (p) { g.setTransform(...m); g.drawImage(p, 0, 0); } };
  if (b.cube ?? atlasFaces[b.name].f[0] >= 0) {
    const w = 56 / 16, h = 28 / 16, tall = 66 / 16;
    side(0, 255, w, h, -w, h, 64, 3);
    side(3, 205, w, h, 0, tall, 8, 31);
    side(4, 155, w, -h, 0, tall, 64, 59);
  } else side(2, 255, 8, 0, 0, 8, 0, 0);
  return c;
}
/** A small piece of a world, for the layers button and the choice of worlds. */
const LOOKS = {
  normal: ['#7cb04f', 'ggggggsswggssswwgsswwwwwsswwwwww', { g: 'grass_block', s: 'sand', w: 'water' }],
  nether: ['#6b2a2a', 'nnnnnnllnnnnnlllcnnnnllncccnnnnn', { n: 'netherrack', l: 'lava', c: 'crimson_nylium' }],
  the_end: ['#dfe0a5', 'eeeeeeeeeeeeeoeeeeeeeeeeeeoeeeee', { e: 'end_stone', o: 'obsidian' }],
};
function paintWorld(c, env) {
  const [plain, plan, blocks] = LOOKS[env] ?? LOOKS.normal, g = c.getContext('2d');
  c.width = c.height = 64;
  g.fillStyle = plain; g.fillRect(0, 0, 64, 64);
  for (let i = 0; i < 16; i++) {
    const p = tile('minecraft:' + blocks[plan[(i >> 2) * 8 + (i & 3) + 2]], 0);
    if (p) g.drawImage(p, (i & 3) * 16, (i >> 2) * 16);
  }
}

// ---- lists ----
function item(start, headline, more, onclick) {
  const e = el('md-list-item', '', headline);
  start.slot = 'start'; e.append(start);
  if (more.below) { const s = el('span', '', more.below); s.slot = 'supporting-text'; e.append(s); }
  if (more.end) { const s = el('span', '', more.end); s.slot = 'trailing-supporting-text'; e.append(s); }
  if (onclick) { e.type = 'button'; e.onclick = onclick; }
  return e;
}
const list = rows => el('md-list', '', ...rows);
const swatch = c => { const i = el('span', 'swatch'); i.style.setProperty('--c', c); return i; };
const matches = (text, find) => text.toLowerCase().includes(find);
const playerRows = find => players.filter(p => matches(p.name, find)).map(p => item(face(p), p.name,
  { below: whereabouts(p), end: `${Math.floor(p.x)}, ${Math.floor(p.z)}` }, () => choosePlayer(p)))
  // Those who keep their place to themselves (/map hide): online, but there is nowhere to go.
  .concat(unseen.filter(p => matches(p.name, find)).map(p => item(face(p), p.name, { below: servers.length > 1 ? `${serverOf(p.server).name} · ${T.unseen}` : T.unseen })));
function pinRows(find) {
  const w = worlds.find(w => w.name === world), all = [...pins];
  if (w) all.unshift({ label: T.spawn, x: w.spawn[0], y: w.spawn[1], z: w.spawn[2], spawn: true });
  return all.filter(p => matches(p.label, find)).map(p => item(p.spawn ? icon('flag') : markOf(p), p.label, { below: p.group && sortOf(p.group), end: `${p.x}, ${p.z}` }, () => choosePin(p)));
}
const areaRows = find => allAreas.filter(a => a.label && a.kind !== 'border' && matches(a.label, find)).slice(0, 200).map(a => {
  const [x, z] = middle(a).map(Math.floor);
  return item(swatch(hex(a.rgb)), a.label, { below: sortOf(a.kind), end: `${x}, ${z}` }, () => chooseArea(a));
});

// Markers and areas of every world and server, for the search; asked for when the search is opened.
let everywhere = [], askedAll = 0;
async function lookEverywhere() {
  if (performance.now() - askedAll < 30000 && askedAll) return;
  askedAll = performance.now();
  const lists = await Promise.all(servers.filter(s => s.up).map(async s => {
    try {
      const [pins, areas] = await Promise.all(['pins', 'markers'].map(async n => (await fetch(`${baseOf(s.id)}api/${n}`)).json()));
      return [...pins.map(p => ({ ...p, server: s.id })), ...Object.entries(areas).flatMap(([world, l]) => l.filter(a => a.label && a.kind !== 'border').map(a => ({ ...a, server: s.id, world })))];
    } catch { return []; }
  }));
  everywhere = lists.flat();
  hints();
}
const elsewhereRows = find => everywhere.filter(o => !isHere(o) && matches(o.label, find)).slice(0, 30).map(o =>
  item(o.points ? swatch(hex(o.rgb)) : markOf(o), o.label, { below: [sortOf(o.points ? o.kind : o.group ?? 'pin', o.server), whereabouts(o)].join(' · ') }, async () => {
    if (!await goTo(o.server, o.world, null)) return;
    if (o.points) { gotAreas([o]); chooseArea(o); } else choosePin(o); // the rest of the areas follow in a moment
  }));
const placeRows = find => servers.flatMap(s => {
  const rows = servers.length > 1 && s.id !== server && matches(s.name, find) ? [item(icon('dns'), s.name, { below: s.up ? T.online(s.people?.length ?? 0) : T.down }, () => goTo(s.id, null, null))] : [];
  if (s.up) for (const w of s.worlds) if (!isHere({ server: s.id, world: w.name }) && matches(worldName(w), find)) rows.push(item(icon('public'), worldName(w), { below: servers.length > 1 ? s.name : T.worlds }, () => { show(null); goTo(s.id, w.name, null); }));
  return rows;
});

// ---- search ----
$('lens').append(icon('search'));
$('clear').append(icon('close')); name($('clear'), T.clear);
let hintsDrawn = '';
function hints(open = !$('hints').hidden) {
  // The name of what is chosen stands in the box; it is not a search of its own.
  const typed = $('search').value.trim(), text = typed === chosen?.label ? '' : typed, find = text.toLowerCase();
  $('clear').hidden = !typed;
  $('hints').hidden = !open;
  $('search').setAttribute('aria-expanded', String(open));
  const now = JSON.stringify([open, find, opened, players.map(p => [p.name, p.server, p.world]), unseen.map(p => [p.name, p.server]), pins, allAreas.length, everywhere.length, servers.map(s => [s.name, s.up])]);
  if (!open || now === hintsDrawn) { if (!open) hintsDrawn = ''; return; }
  hintsDrawn = now;
  // "x z" or "x y z" is a place to go to.
  const n = /^-?\d+(\.\d+)?([\s,]+-?\d+(\.\d+)?){1,2}$/.test(text) ? text.split(/[\s,]+/).map(v => Math.floor(v)) : null;
  let rows;
  if (n) {
    const x = n[0], z = n.at(-1), far = Math.max(Math.abs(x), Math.abs(z)) > 3e7;
    rows = far ? [] : [item(icon('travel_explore'), T.goTo(x, z), {}, () => chooseCoords(x, n.length > 2 ? n[1] : null, z))];
  } else {
    rows = [...playerRows(find), ...pinRows(find), ...(find ? [...areaRows(find), ...elsewhereRows(find), ...placeRows(find)] : [])].slice(0, find ? 30 : 6);
  }
  $('hints').replaceChildren(...(rows.length ? [list(rows)] : [el('p', '', T.nothing)]), ...(text ? [] : [el('p', '', T.hint)]));
}
$('search').onfocus = () => { layerBox(false); $('search').select(); hints(true); lookEverywhere(); };
$('search').oninput = () => hints(true);
$('search').onkeydown = e => { if (e.key === 'ArrowDown') { e.preventDefault(); $('hints').querySelector('md-list-item')?.focus(); } };
$('find').onsubmit = e => { e.preventDefault(); hints(true); $('hints').querySelector('md-list-item')?.click(); };
$('hints').onclick = e => { if (e.target.closest('md-list-item')) endSearch(); };
$('box').addEventListener('focusout', e => { if (!$('box').contains(e.relatedTarget)) hints(false); });
$('clear').onclick = () => { if (chosen) { stopFollowing(); show(null); } $('search').value = ''; $('search').focus(); hints(true); };
// A press inside the suggestions keeps the focus there, so they are still open when it ends.
$('hints').addEventListener('mousedown', e => e.preventDefault());
function endSearch() { $('search').value = chosen?.label ?? ''; hints(false); document.activeElement?.blur(); }

// ---- the panel: a list, or the chosen block ----
const chips = { players: ['group', T.players], pins: ['location_on', T.pins], areas: ['fence', T.areas] };
for (const id in chips) {
  const c = el('md-filter-chip', '', icon(chips[id][0], 'icon'));
  c.label = chips[id][1]; c.elevated = true; c.dataset.view = id;
  c.onclick = () => show(view === id ? null : id); // the chip has already changed its own look to match
  $('chips').append(c);
}
function show(what) {
  if (what !== 'place') { spot = null; choose(null); cameFrom = null; asked = null; if (areaLines) frameBlock(null); }
  view = what;
  $('panel').classList.remove('tall');
  layerBox(false);
  draw(true);
}
let drawn = '';
function draw(top) {
  for (const c of $('chips').children) {
    c.selected = c.dataset.view === view;
    c.hidden = c.dataset.view === 'players' ? !servers.some(s => s.players) : c.dataset.view === 'areas' && !allAreas.some(a => a.label && a.kind !== 'border');
  }
  $('panel').hidden = !view;
  document.body.classList.toggle('sheet', !!view);
  hints();
  // Only when something changed, so a list being scrolled or pressed is not replaced under the pointer.
  const now = view && JSON.stringify([view, opened, view === 'players' ? [players.map(p => [p.uuid, p.server, p.world, Math.floor(p.x), Math.floor(p.z)]), unseen.map(p => [p.uuid, p.server])] : view === 'pins' ? pins
    : view === 'areas' ? allAreas.map(a => [a.kind, a.label, a.points[0]]) : [spot, chosen, cameFrom, following, chosen?.kind === 'player' && players.find(p => p.uuid === chosen.uuid), allAreas.length, Object.keys(names).length, !!atlasFaces]]);
  if (now === drawn) return;
  drawn = now;
  if (!view) return;
  const at = top ? 0 : $('content').scrollTop;
  if (view === 'place') $('content').replaceChildren(...card());
  else {
    const rows = { players: playerRows, pins: pinRows, areas: areaRows }[view]('');
    $('content').replaceChildren(el('div', 'title', el('h1', '', chips[view][1]), iconButton('close', T.close, () => show(null))),
      rows.length ? list(rows) : el('p', 'note', view === 'players' ? T.nobody : T.noAreas));
  }
  $('content').scrollTop = at;
}

let names = {}; // the game's own names in the page's language: { blocks: { id: name }, biomes: ... }
const words = id => id.replace(/^\w+:/, '').split(/[_/]/).map(w => w[0].toUpperCase() + w.slice(1)).join(' ');
const nameOf = (kind, id) => names[kind]?.[id] ?? words(id);
function picked(hit) {
  layerBox(false);
  if (route) { if (hit) { route.push({ x: hit.x, y: hit.y, z: hit.z }); showRoute(); } return; }
  if (!hit || (spot && !chosen && hit.x === spot.x && hit.y === spot.y && hit.z === spot.z)) { if (view === 'place' || small.matches) show(null); return; }
  showSpot(hit);
}
// ---- measuring a distance: from the chosen place to every next one pressed ----
let route = null; // the points, or null when nothing is measured
function measure(from) {
  show(null);
  route = from ? [{ x: from.x, y: from.y ?? groundAt(from.x, from.z) - 1, z: from.z }] : null;
  showRoute();
}
/** Along the ground, as on a map: height is told apart. */
const lengthOf = points => points.reduce((sum, p, i) => i ? sum + Math.hypot(p.x - points[i - 1].x, p.z - points[i - 1].z) : 0, 0);
const roughly = n => Math.round(n).toLocaleString();
function showRoute() {
  $('measure').hidden = !route;
  document.body.classList.toggle('measuring', !!route);
  drawRoute(route ?? []);
  redraw();
  if (!route) return;
  const [a, b] = route, up = b && b.y - a.y;
  const more = route.length === 1 ? T.nextPoint : route.length === 2 ? `X ${roughly(Math.abs(b.x - a.x))} · Z ${roughly(Math.abs(b.z - a.z))} · ${T.height} ${up > 0 ? '+' : ''}${up}` : '';
  const undo = iconButton('undo', T.undo, () => { route.pop(); showRoute(); });
  undo.disabled = route.length < 2;
  $('measure').replaceChildren(icon('straighten'), el('div', '', el('b', '', T.blocks(roughly(lengthOf(route)))), ...(more ? [el('p', '', more)] : [])),
    el('div', '', undo, iconButton('close', T.close, () => measure(null))));
}
// ---- choosing by name or coordinates ----
const areaId = a => a.kind + a.label + a.points[0];
const isChosen = a => chosen?.kind === 'area' && chosen.id === areaId(a);
function choose(what) {
  const redo = chosen?.kind === 'area' || what?.kind === 'area';
  chosen = what;
  $('search').value = what?.label ?? '';
  if (redo) setAreas(allAreas); // the chosen area stands out
  hints();
}
/** Opens the panel for it; from a list there is a way back. */
function open(what, block = null) {
  if (route) measure(null);
  stopFollowing();
  if (view !== 'place') cameFrom = view;
  spot = block; asked = null; frameBlock(block);
  choose(what);
  show('place');
}
function choosePin(p) {
  open({ kind: 'pin', label: p.label, x: p.x, y: p.y, z: p.z, icon: p.icon, rgb: p.rgb, text: p.text, group: p.group });
  fly(p.x + 0.5, p.z + 0.5, Math.min(cam.dist, 100), p.y);
  ask({ x: p.x, y: p.y - 1, z: p.z, down: true }); // what one stands on there
}
function chooseCoords(x, y, z) {
  open({ kind: 'coords', label: (y === null ? [x, z] : [x, y, z]).join(', '), x, y, z });
  fly(x + 0.5, z + 0.5, Math.min(cam.dist, 100), y ?? undefined);
  ask(y === null ? { x, y: 1e6, z, down: true } : { x, y, z });
}
function chooseArea(a) {
  open({ kind: 'area', label: a.label, id: areaId(a) });
  seeArea(a);
}
function seeArea(a) {
  const xs = a.points.map(p => p[0]), zs = a.points.map(p => p[1]), x = (Math.min(...xs) + Math.max(...xs)) / 2, z = (Math.min(...zs) + Math.max(...zs)) / 2;
  const wide = Math.max(...a.points.map(p => Math.hypot(p[0] - x, p[1] - z))), room = Math.min(1, canvas.clientWidth / canvas.clientHeight);
  fly(x, z, Math.min(MAX_DIST, Math.max(40, wide * 2.8 / room)));
}
/** Opens the marker or player whose name or picture was pressed on the map. */
function openMark(x, y) {
  if (route) return false; // a point to measure to, whatever stands there
  let best = null, far = Infinity;
  for (const e of labels.values()) {
    if (!e.press) continue;
    const r = e.getBoundingClientRect();
    if (x < r.left - 4 || x > r.right + 4 || y < r.top - 4 || y > r.bottom + 4) continue;
    const d = Math.hypot(x - (r.left + r.right) / 2, y - (r.top + r.bottom) / 2);
    if (d < far) { best = e; far = d; }
  }
  if (!best) return false;
  layerBox(false);
  best.press();
  return true;
}
function choosePlayer(p) {
  open({ kind: 'player', label: p.name, uuid: p.uuid });
  follow(p);
}

// Which block is at a place: asked of the worker, again when the land there has loaded.
let asked = null, askId = 0;
function ask(place) { asked = place; askAgain(); }
function askAgain() { if (asked) worker.postMessage({ type: 'at', id: ++askId, ...asked }); }
function tileCame(tx, tz, none) {
  if (!asked || Math.floor(asked.x / S) !== tx || Math.floor(asked.z / S) !== tz) return;
  if (none) found(askId, { none: true }); else askAgain();
}
function found(id, hit) {
  if (id !== askId || !asked || !hit) return;
  asked = null;
  if (hit.none) { if (chosen) chosen.none = true; }
  else {
    spot = hit; frameBlock(hit);
    if (landAt && chosen?.kind === 'coords') { landAt.y = hit.y + 1; landing = true; redraw(); }
  }
  draw();
}

function showSpot(b) {
  open(null, b);
  uncover();
  if (!b.name) ask({ x: b.x, y: b.y, z: b.z }); // from a link, which has only the place
}
/** Moves the map when the panel covers the chosen block. */
function uncover() {
  // Sizes from the layout, not from where the panel is while it slides in.
  const at = vp && onPage(spot.x + 0.5, spot.y + 0.5, spot.z + 0.5), high = $('panel').offsetHeight, right = $('left').offsetLeft + $('panel').offsetWidth;
  const top = small.matches ? innerHeight - high : $('left').offsetTop + $('panel').offsetTop;
  if (!at || (small.matches ? at[1] < top - 30 : at[0] > right + 20 || at[1] > top + high + 40)) return;
  const { x, z } = cam;
  if (small.matches) pan(0, top / 2 + 50 - at[1]); else pan(right + 80 - at[0], 0);
  const to = { x: cam.x, z: cam.z };
  Object.assign(cam, { x, z });
  flight = { from: { x, z }, to, start: performance.now() };
  redraw();
}
/** Everything about what is chosen. */
function card() {
  const at = chosen?.kind === 'area' ? allAreas.find(isChosen) : chosen?.kind === 'player' ? players.find(p => p.uuid === chosen.uuid) : null;
  const act = (id, text, onclick) => el('label', '', iconButton(id, text, onclick, 'md-filled-tonal-icon-button'), text);
  const top = (title, more, picture) => el('div', 'hero', el('div', '', el('h1', '', title), ...(more ? [el('p', '', more)] : [])), ...(picture ? [picture] : []), iconButton('close', T.close, () => show(null)));
  const xyz = o => el('dl', 'xyz', ...Object.entries(o).filter(([, v]) => v !== null && v !== undefined).map(([n, v]) => el('div', '', el('dt', '', n.toUpperCase()), el('dd', '', String(v)))));
  const said = text => text ? [el('p', 'said', text)] : [];
  const parts = [];
  if (cameFrom) {
    const b = el('button', 'back', icon('arrow_back'), chips[cameFrom][1]), to = cameFrom;
    b.type = 'button'; b.onclick = () => show(to);
    parts.push(b);
  }
  if (chosen?.kind === 'area') {
    if (!at) return [top(chosen.label), el('p', 'note', T.nothing)];
    const xs = at.points.map(p => p[0]), zs = at.points.map(p => p[1]), a = [Math.min(...xs), Math.min(...zs)].map(Math.round), b = [Math.max(...xs), Math.max(...zs)].map(Math.round);
    const x = Math.floor((a[0] + b[0]) / 2), z = Math.floor((a[1] + b[1]) / 2);
    const mark = swatch(hex(at.rgb)); mark.classList.add('large');
    parts.push(top(at.label, sortOf(at.kind), mark), ...said(at.text), xyz({ x, z }),
      el('div', 'acts', act('content_copy', T.copyPos, () => copy(`${x} ${z}`)), act('link', T.copyLink, () => copy(link())), act('center_focus_strong', T.whole, () => seeArea(at))),
      list([item(icon('straighten'), T.blocks(`${b[0] - a[0]} × ${b[1] - a[1]}`), { below: T.size }), item(icon('grid_on'), `${a.join(', ')} → ${b.join(', ')}`, { below: T.span })]));
    return parts;
  }
  if (chosen?.kind === 'player') {
    if (!at) return [top(chosen.label, T.player)];
    const p = { x: Math.floor(at.x), y: Math.floor(at.y), z: Math.floor(at.z) };
    parts.push(top(at.name, placeName(at, servers.length > 1), face(at)), xyz(p),
      el('div', 'acts', act('content_copy', T.copyPos, () => copy(`${p.x} ${p.y} ${p.z}`)),
        following === at.uuid ? act('close', T.unchase, stopFollowing) : act('center_focus_strong', T.chase, () => follow(at))));
    return parts;
  }
  const b = spot ?? chosen, picture = spot?.name && blockPicture(spot), env = worlds.find(w => w.name === world)?.env, facts = [];
  const fact = (start, text, below) => facts.push(item(start, text, { below }));
  const place = chosen?.kind === 'pin' ? chosen : b, title = spot?.name ? nameOf('blocks', spot.name) : spot?.buried ? T.buried : T.block;
  if (chosen?.kind === 'pin') {
    const pin = markOf(chosen); pin.classList.add('large');
    parts.push(top(chosen.label, sortOf(chosen.group ?? 'pin'), pin), ...said(chosen.text));
    if (spot?.name) { const s = picture ?? icon('deployed_code'); fact(s, title, T.here); }
  } else parts.push(top(spot ? title : chosen.label, spot?.name, picture));
  if (chosen?.none) facts.push(item(icon('public'), T.empty, {}));
  if (spot?.biome) fact(icon('forest'), nameOf('biomes', spot.biome), T.biome);
  for (const a of allAreas) if (a.label && a.kind !== 'border' && inside(a, b.x + 0.5, b.z + 0.5)) facts.push(item(swatch(hex(a.rgb)), a.label, { below: sortOf(a.kind) }, () => chooseArea(a)));
  if (env === 'normal') fact(icon('local_fire_department'), `${Math.floor(b.x / 8)}, ${Math.floor(b.z / 8)}`, T.inNether);
  if (env === 'nether') fact(icon('public'), `${b.x * 8}, ${b.z * 8}`, T.inWorld);
  fact(icon('grid_on'), `${b.x >> 4}, ${b.z >> 4}`, T.chunk);
  parts.push(xyz({ x: place.x, y: place.y, z: place.z }),
    el('div', 'acts', act('content_copy', T.copyPos, () => copy([place.x, place.y, place.z].filter(v => v !== null).join(' '))), act('link', T.copyLink, () => copy(link())),
      act('straighten', T.measure, () => measure(place.y === null ? b : place)), act('center_focus_strong', T.closer, () => fly(b.x + 0.5, b.z + 0.5, Math.min(cam.dist, 40), place.y ?? undefined))),
    list(facts));
  return parts;
}
/** Whether the outline goes around this place. */
function inside(a, x, z) {
  let odd = false;
  a.points.forEach(([x0, z0], i) => {
    const [x1, z1] = a.points[(i + 1) % a.points.length];
    if (z0 > z !== z1 > z && x < (x1 - x0) * (z - z0) / (z1 - z0) + x0) odd = !odd;
  });
  return odd;
}
/** A link to this view, with the chosen block if there is one. */
function link() {
  const deg = r => Math.round(r * 180 / Math.PI), at = spot ?? { x: Math.floor(cam.x), z: Math.floor(cam.z) };
  return `${location.origin}${location.pathname}#${server === 'this' ? '' : server + '/'}${encodeURIComponent(world)}:${at.x},${at.z},${Math.round(cam.dist)},${deg(cam.yaw)},${deg(cam.pitch)}${spot ? `@${spot.x},${spot.y},${spot.z}` : ''}`;
}
async function copy(text) {
  try { await navigator.clipboard.writeText(text); }
  catch { // plain http pages have no clipboard of their own
    const t = el('textarea'); t.value = text; t.style.position = 'fixed'; t.style.opacity = 0;
    document.body.append(t); t.select(); document.execCommand('copy'); t.remove();
  }
  snack(T.copied);
}

// On phones the panel is pulled: up for more of it, down to close it.
let pull = null;
$('panel').addEventListener('pointerdown', e => {
  if (small.matches && e.target.closest('#grip, .hero, .title') && !e.target.closest('md-icon-button')) { pull = e.clientY; $('panel').setPointerCapture(e.pointerId); }
});
$('panel').addEventListener('pointermove', e => { if (pull !== null) $('panel').style.transform = `translateY(${Math.max(0, e.clientY - pull)}px)`; });
for (const type of ['pointerup', 'pointercancel']) $('panel').addEventListener(type, e => {
  if (pull === null) return;
  const by = e.clientY - pull;
  pull = null; $('panel').style.transform = '';
  if (type === 'pointercancel') return;
  if (by < -30) $('panel').classList.add('tall');
  else if (by > 60) { if ($('panel').classList.contains('tall')) $('panel').classList.remove('tall'); else show(null); }
});

// ---- layers: the world, what is on the map, the page's colours ----
name($('layers'), T.layers); $('layers').children[1].textContent = T.layers;
$('layers').onclick = () => { if (small.matches) show(null); layerBox($('layerbox').hidden || $('layerbox').dataset.of !== 'layers'); };
function layerBox(open) {
  $('layerbox').hidden = !open;
  $('layers').setAttribute('aria-expanded', String(open));
  $('servers').setAttribute('aria-expanded', 'false');
  $('time').setAttribute('aria-expanded', 'false');
  if (!open) return;
  $('layerbox').dataset.of = 'layers';
  const setting = (id, text, on, change) => {
    const s = name(el('md-switch'), text); s.selected = on;
    s.addEventListener('change', () => { change(s.selected); keep(); });
    return el('label', 'set', icon(id), el('span', '', text), s);
  };
  const kinds = [['players', 'person', servers.some(s => s.players)], ['pins', 'location_on', true], ...[['region', 'shield'], ['claim', 'fence'], ['border', 'public']].map(([k, i]) => [k, i, allAreas.some(a => a.kind === k)]),
    ...(serverOf(server)?.groups ?? []).map(g => [g.id, pins.some(p => p.group === g.id) ? 'location_on' : 'fence', pins.some(p => p.group === g.id) || allAreas.some(a => a.kind === g.id)])];
  $('layerbox').replaceChildren(el('h2', '', T.worlds),
    el('div', 'worlds', ...worlds.map(w => {
      const c = el('canvas'), b = el('button', '', c, worldName(w));
      paintWorld(c, w.env);
      b.type = 'button'; b.setAttribute('aria-pressed', String(w.name === world));
      b.onclick = () => { if (w.name !== world) { stopFollowing(); if (view === 'place') show(null); goTo(server, w.name, null); } layerBox(!small.matches); };
      return b;
    })),
    el('h2', '', T.shown),
    ...kinds.filter(k => k[2]).map(([k, i]) => setting(i, sortOf(k), layers[k] !== false, on => { layers[k] = on; setAreas(allAreas); redraw(); })),
    setting('dark_mode', T.dark, saved.theme === 'dark', on => { saved.theme = on ? 'dark' : 'light'; theme(); }));
}
// ---- the servers, when there is more than one ----
$('servers').prepend(icon('dns'));
$('servers').onclick = () => { if (small.matches) show(null); serverBox($('layerbox').hidden || $('layerbox').dataset.of !== 'servers'); };
function showServer() {
  const s = serverOf(server);
  $('servers').hidden = servers.length < 2;
  document.body.classList.toggle('many', servers.length > 1);
  $('servers').children[1].textContent = s?.name ?? '';
  name($('servers'), `${T.servers}: ${s?.name ?? ''}`);
}
// ---- the time in the world ----
$('time').prepend(icon('light_mode-fill'));
$('time').onclick = () => { if (small.matches) show(null); timeBox($('layerbox').hidden || $('layerbox').dataset.of !== 'time'); };
let clock = '';
function showTime() {
  const w = worlds.find(w => w.name === world);
  $('time').hidden = w?.env !== 'normal';
  if ($('time').hidden) return;
  // To the game's ten minutes, since the map hears of it only every two seconds (two of its minutes).
  const min = Math.floor((w.time + 6000) % 24000 * 0.06), text = `${Math.floor(min / 60)}:${String(Math.floor(min / 10) * 10 % 60).padStart(2, '0')}`;
  const now = JSON.stringify([text, w.rain, layers.time, Math.floor(w.time / 24000)]);
  if (now === clock) return;
  clock = now;
  const dark = w.time % 24000 >= 12800 && w.time % 24000 < 23200;
  $('time').firstElementChild.replaceWith(icon(dark ? 'bedtime-fill' : 'light_mode-fill'));
  $('time').children[1].textContent = text;
  name($('time'), `${T.time}: ${text}`);
  if (!$('layerbox').hidden && $('layerbox').dataset.of === 'time') timeBox(true);
}
function timeBox(open) {
  layerBox(false);
  if (!open) return;
  const w = worlds.find(w => w.name === world);
  $('layerbox').hidden = false; $('layerbox').dataset.of = 'time';
  $('time').setAttribute('aria-expanded', 'true');
  $('layerbox').replaceChildren(el('h2', '', [$('time').children[1].textContent, T.dayNo(Math.floor(w.time / 24000) + 1), ...(w.rain ? [T.rain] : [])].join(' · ')),
    list([['live', 'schedule'], ['day', 'light_mode'], ['night', 'bedtime']].map(([id, picture]) => {
      const on = (layers.time ?? 'live') === id, e = item(icon(picture), T[id], {}, () => { layers.time = id; keep(); layerBox(false); showTime(); redraw(); });
      if (on) { e.classList.add('now'); e.append(icon('check', 'end')); }
      return e;
    })));
}
function serverBox(open) {
  layerBox(false);
  if (!open) return;
  $('layerbox').hidden = false; $('layerbox').dataset.of = 'servers';
  $('servers').setAttribute('aria-expanded', 'true');
  $('layerbox').replaceChildren(el('h2', '', T.servers), list(servers.map(s => {
    const img = el('img', 'server'); img.alt = ''; img.src = baseOf(s.id) + 'api/icon.png';
    img.onerror = () => img.replaceWith(Object.assign(icon('dns'), { slot: 'start' }));
    const e = item(s.up ? img : icon('dns'), s.name, { below: !s.up ? T.down : s.players ? T.online(s.people.length) : '' },
      () => { layerBox(false); if (s.id !== server) { stopFollowing(); show(null); goTo(s.id, null, null); } });
    e.disabled = !s.up;
    if (s.id === server) e.classList.add('now');
    return e;
  })));
}
canvas.addEventListener('pointerdown', () => { layerBox(false); if (!$('hints').hidden) endSearch(); });

addEventListener('keydown', e => {
  if (e.key === 'Escape') {
    if (!$('hints').hidden) endSearch();
    else if (!$('layerbox').hidden) layerBox(false);
    else if (route) measure(null);
    else show(null);
    return;
  }
  if (e.target.closest?.('input, md-list, md-switch, md-chip-set') || e.metaKey || e.ctrlKey || e.altKey) return;
  if (e.key.startsWith('Arrow')) { flight = null; coast = null; keysDown.add(e.key); keysDown.shift = e.shiftKey; redraw(); }
  else if (e.key === '+' || e.key === '=') zoomTo(0.5);
  else if (e.key === '-') zoomTo(2);
  else if (e.key === '/') $('search').focus();
  else return;
  e.preventDefault();
});

// ---- what is under the mouse, in the corner; asked for at most every 60 ms ----
let hoverAt = 0, hoverTimer = 0;
function hover(x, y) {
  clearTimeout(hoverTimer);
  const wait = hoverAt + 60 - performance.now();
  if (wait > 0) { hoverTimer = setTimeout(hover, wait, x, y); return; }
  hoverAt = performance.now();
  pick(x, y, true);
}
function hovered(b) { $('under').textContent = b ? `${b.name ? nameOf('blocks', b.name) : T.block}  ${b.x}, ${b.y}, ${b.z}` : ''; }
canvas.addEventListener('pointerleave', () => { clearTimeout(hoverTimer); hoverId++; hovered(null); });

// ---- news from the server ----
function showStatus() { $('status').textContent = offline ? T.lost : serverOf(server)?.up === false ? T.away(serverOf(server).name) : inflight ? T.loading(inflight) : ''; }
function gotAreas(list) { allAreas = list; setAreas(list); draw(); }
async function loadPins() {
  const w = opened;
  try {
    const list = await (await fetch(`${base}api/pins/${encodeURIComponent(world)}`)).json();
    if (w === opened) { pins = list; draw(); redraw(); }
  } catch { /* the server may be restarting */ }
}
function worldOpened() {
  allAreas = []; pins = []; flight = null;
  if (route) measure(null);
  if (view === 'place' && chosen?.kind !== 'player') show(null);
  paintWorld($('layers').firstElementChild, worlds.find(w => w.name === world)?.env);
  loadAreas(); loadPins(); draw();
}
setInterval(() => { if (world && !document.hidden) loadPins(); }, 15000);
async function pollPlayers() {
  if (!document.hidden) {
    try {
      await loadServers();
      offline = false;
      const p = following && players.find(p => p.uuid === following);
      // Someone changing servers is on none of them for a moment.
      if (p || !following && players.some(p => p.uuid === chosen?.uuid)) lostAt = 0;
      else if (following || chosen?.kind === 'player') {
        lostAt ||= performance.now();
        if (performance.now() - lostAt > 10000 || unseen.some(p => p.uuid === (following ?? chosen.uuid))) { lostAt = 0; stopFollowing(); if (chosen?.kind === 'player') show(null); }
      }
      if (p && !isHere(p)) follow(p);
      redraw(); draw();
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
    e.style.transform = `translate(${at[0].toFixed(1)}px, ${at[1].toFixed(1)}px) translate(-50%, calc(-100% - 2px))`;
    seen.add(id);
  };
  // The names nearest the middle of the view, when close enough to read them.
  const near = (list, place, most) => list.map(o => [o, ...place(o)]).map(o => [...o, Math.hypot(o[1] - cam.x, o[2] - cam.z)])
    .filter(o => o[3] < cam.dist * 1.5 + 40).sort((a, b) => a[3] - b[3]).slice(0, most);
  if (cam.dist < 300) {
    for (const [a, x, z] of near(areas.filter(a => a.label), middle, 20)) put(`area:${a.kind}:${a.label}:${x}:${z}`, x, a.y1, z, () => el('div', 'label area', a.label));
  }
  const pinLabel = (p, on) => () => Object.assign(el('div', 'label pin' + (on ? ' on' : ''), p.label, markOf(p)), { press: on ? null : () => choosePin(p) });
  const look = p => `${p.label}:${p.x}:${p.y}:${p.z}:${p.icon}:${p.rgb}:${p.text}`;
  if (chosen?.kind === 'pin') put(`chosen:${look(chosen)}`, chosen.x + 0.5, chosen.y + 1, chosen.z + 0.5, pinLabel(chosen, true));
  for (const [p] of near(pins.filter(p => layers[p.group ?? 'pins'] !== false && (chosen?.kind !== 'pin' || p.label !== chosen.label || p.x !== chosen.x || p.z !== chosen.z)), p => [p.x, p.z], 50)) put(`pin:${look(p)}`, p.x + 0.5, p.y + 1, p.z + 0.5, pinLabel(p));
  if (layers.players !== false) for (const p of players) if (isHere(p)) put(p.uuid, p.x, p.y, p.z, () => Object.assign(el('div', 'label player', p.name, face(p)), { press: () => { const now = players.find(o => o.uuid === p.uuid); if (now) choosePlayer(now); } }));
  if (spot && chosen?.kind !== 'pin') put(`block:${spot.x}:${spot.y}:${spot.z}`, spot.x + 0.5, spot.y + 1, spot.z + 0.5, () => el('div', 'label block', `${spot.x}, ${spot.y}, ${spot.z}`));
  route?.forEach((p, i) => put(`route:${i}:${p.x}:${p.y}:${p.z}`, p.x + 0.5, p.y + 1.1, p.z + 0.5, () => el('div', 'label dot', i ? roughly(lengthOf(route.slice(0, i + 1))) : '')));
  for (const [id, e] of labels) if (!seen.has(id)) { e.remove(); labels.delete(id); }
}

async function loadServers() {
  const r = await fetch('api/servers');
  if (!r.ok) throw new Error(r.status);
  const got = await r.json();
  info = got; servers = got.servers;
  const online = servers.flatMap(s => (s.people ?? []).map(p => ({ ...p, server: s.id })));
  players = online.filter(p => !p.hidden); unseen = online.filter(p => p.hidden);
  const s = serverOf(server);
  if (world && s?.worlds?.length) worlds = s.worlds;
  showServer(); showTime();
}

const decoded = text => { try { return decodeURIComponent(text); } catch { return text; } }; // a link cut off or typed wrong
async function start() {
  if (!gl) { $('nogl').textContent = T.nogl; $('nogl').hidden = false; return; }
  setupGL();
  theme();
  draw();
  // Until at least one server has a world to show.
  while (true) {
    try { await loadServers(); offline = false; } catch { offline = true; }
    if (servers.some(s => s.up && s.worlds.length)) break;
    $('status').textContent = T.lost;
    await new Promise(r => setTimeout(r, 3000));
  }
  document.title = info.title;
  $('search').placeholder = T.search(info.title); $('search').setAttribute('aria-label', T.search(info.title));
  // #world:x,z,dist,yaw,pitch, or #server/world:... for another server's
  const usable = s => s?.up && s.worlds.length > 0;
  let s = servers.find(usable), w = s.worlds[0], at = null;
  const m = /^#(?:([\w-]+)\/)?([^:\/]+):(-?\d+),(-?\d+),(\d+),(-?\d+),(\d+)(?:@(-?\d+),(-?\d+),(-?\d+))?$/.exec(location.hash);
  if (m) {
    const on = serverOf(m[1] ?? 'this'), found = usable(on) && on.worlds.find(x => x.name === decoded(m[2]));
    if (found) {
      s = on; w = found;
      const r = d => +d * Math.PI / 180;
      at = { x: +m[3] + 0.5, z: +m[4] + 0.5, y: found.spawn[1], dist: Math.min(MAX_DIST, Math.max(6, +m[5])), yaw: r(m[6]), pitch: clampPitch(r(m[7])) };
    } else if (on && !on.up) snack(T.away(on.name));
  }
  await goTo(s.id, w.name, at);
  if (at && m[8] !== undefined) showSpot({ x: +m[8], y: +m[9], z: +m[10] });
  requestAnimationFrame(frame);
  pollPlayers();
  pollChanges();
  setInterval(schedule, 1000);
}
addEventListener('hashchange', () => location.reload()); // a link pasted into an open page
start();
