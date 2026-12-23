// Fetches tiles, keeps their blocks, and builds the shapes the page draws, away from the page's own thread.
'use strict';

const S = 32;
const CLEAR = 1, LEAVES = 2, PLANT = 3;
const UNKNOWN = -1; // below what the server sent: treated as solid ground
const UP = 0, DOWN = 1, NORTH = 2, SOUTH = 3, EAST = 4, WEST = 5;
const DIRS = [[0, 1, 0], [0, -1, 0], [0, 0, -1], [0, 0, 1], [1, 0, 0], [-1, 0, 0]];
const NO_TEXTURE = 4095;
const WATER = 'minecraft:water';
const SOURCE = 16 * 8 / 9; // height of still water's surface, in sixteenths
// How much water hides what is behind it (of 255), by how deep it is: shallow water shows the bottom, deep water
// hardly at all, as in the game. Below 250, so the page uses this rather than the picture's own.
const waterAlpha = depth => Math.min(248, 185 + depth * 9);

let world = null;   // { id, name, base, dark }: a new one each time a world is opened, so late answers for another are told apart
let atlas = null;   // { size, blocks: { name: { f: [6 slots], t: [6 tints] } } } or null: plain colours
let biomes = {};    // name -> [grass, foliage, water]
let shapes = null;  // blocks.json: { states, models, tints } or null: boxes only
let avg = null;     // average colour of each picture on the sheet, [r, g, b, r, g, b, ...], for the far view
const tiles = new Map();
const key = (tx, tz) => tx + ',' + tz;

onmessage = e => {
  const m = e.data;
  if (m.type === 'meta') { atlas = m.atlas; biomes = m.biomes || {}; shapes = m.shapes || null; avg = m.avg || null; water = null; dirt = null; }
  else if (m.type === 'world') { world = m.world; tiles.clear(); pending.clear(); far.clear(); coming.clear(); }
  else if (m.type === 'far') {
    const w = world;
    loadFar(w, m.list).catch(err => {
      postMessage({ type: 'fardone', world: w.id, list: m.list, error: String(err && err.stack || err) });
    });
  }
  else if (m.type === 'coming') { coming = new Set(m.list); if (!flushTimer && pending.size) flushTimer = setTimeout(flush, 40); }
  else if (m.type === 'fardrop') far.delete(key(m.tx, m.tz));
  else if (m.type === 'load') {
    const w = world;
    load(w, m.tx, m.tz).catch(err => {
      postMessage({ type: 'failed', world: w.id, tx: m.tx, tz: m.tz, error: String(err && err.stack || err) });
    });
  }
  else if (m.type === 'pick') postMessage({ type: 'picked', world: world.id, id: m.id, hover: m.hover, hit: pickBlock(m.eye, m.dir, m.max) });
  else if (m.type === 'at') postMessage({ type: 'found', world: world.id, id: m.id, hit: blockIn(m) });
  else if (m.type === 'drop') { tiles.delete(key(m.tx, m.tz)); pending.delete(key(m.tx, m.tz)); }
};

async function load(w, tx, tz) {
  let res, buf;
  try {
    res = await fetch(`${w.base}api/tile/${encodeURIComponent(w.name)}/${tx}/${tz}`, { signal: AbortSignal.timeout(35000) });
    if (res.ok && res.status !== 204) buf = await res.arrayBuffer();
  } catch (err) {
    res = null;
  }
  if (w !== world) return;
  coming.delete(key(tx, tz));
  if (!res || (!res.ok && res.status !== 204)) {
    postMessage({ type: 'failed', world: w.id, tx, tz, busy: !!res && res.status === 503 });
    return;
  }
  if (res.status === 204) {
    tiles.delete(key(tx, tz));
    postMessage({ type: 'empty', world: w.id, tx, tz });
    return;
  }
  tiles.set(key(tx, tz), decode(buf));
  postMessage({ type: 'came', world: w.id, tx, tz }); // so the page asks for the next while this one waits for its shape
  // Build this tile and rebuild its neighbours (walls along the shared edge, shade and light at the corners), batched so a tile that gets
  // several new neighbours at once is built only once.
  later(tx, tz);
  for (const [dx, dz] of AROUND) if (tiles.has(key(tx + dx, tz + dz))) later(tx + dx, tz + dz);
}

const AROUND = [[1, 0], [-1, 0], [0, 1], [0, -1], [1, 1], [1, -1], [-1, 1], [-1, -1]];
let coming = new Set();     // tiles the page still waits for
const pending = new Map();  // tile -> when it began to wait for its shape
const PATIENCE = 1500;
let flushTimer = 0;
function later(tx, tz) {
  if (!pending.has(key(tx, tz))) pending.set(key(tx, tz), performance.now());
  if (!flushTimer) flushTimer = setTimeout(flush, 40);
}
function flush() {
  flushTimer = 0;
  const now = performance.now();
  for (const [k, since] of [...pending]) {
    const t = tiles.get(k);
    // A neighbour on its way would change this tile's edge again, so its shape waits for it, but not for long.
    if (t && now - since < PATIENCE && AROUND.some(([dx, dz]) => coming.has(key(t.tx + dx, t.tz + dz)))) continue;
    pending.delete(k);
    if (!t) continue;
    try {
      send(t);
    } catch (err) {
      postMessage({ type: 'failed', world: world.id, tx: t.tx, tz: t.tz, error: String(err && err.stack || err) });
    }
  }
  if (pending.size) flushTimer = setTimeout(flush, 200);
}

// ---- the far view: one height and block per 2×2 blocks, many tiles per request ----

const FAR = 16;
const far = new Map(); // "tx,tz" -> { top: Int16Array, colour: Uint8Array (rgb per sample) }

async function loadFar(w, list) {
  let buf = null;
  try {
    const q = list.map(([x, z]) => x + ',' + z).join(';');
    const res = await fetch(`${w.base}api/far/${encodeURIComponent(w.name)}?t=${q}`, { signal: AbortSignal.timeout(40000) });
    if (res.ok) buf = await res.arrayBuffer();
  } catch (err) {
    buf = null;
  }
  if (w !== world) return;
  const done = [], redo = new Set(); // redo: tiles beside new ones, whose edges were made without them
  if (buf) {
    const v = new DataView(buf);
    let p = 0;
    while (p < buf.byteLength) {
      const tx = v.getInt32(p), tz = v.getInt32(p + 4), len = v.getInt32(p + 8);
      p += 12;
      if (len < 0) continue; // not ready: asked again later
      done.push([tx, tz]);
      if (len === 0) { far.delete(key(tx, tz)); postMessage({ type: 'farnone', world: w.id, tx, tz }); continue; }
      const bytes = await new Response(new Blob([new Uint8Array(buf, p, len)]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer();
      if (w !== world) return; // another world was opened meanwhile
      p += len;
      const changed = far.has(key(tx, tz));
      far.set(key(tx, tz), decodeFar(bytes));
      for (const [x, z] of [[tx - 1, tz], [tx + 1, tz], [tx, tz - 1], [tx, tz + 1]]) {
        const n = far.get(key(x, z));
        if (n && (changed || n.open)) redo.add(key(x, z));
      }
    }
  }
  // Build after the whole answer is in, so walls along shared edges see their neighbours.
  for (const [tx, tz] of done) redo.delete(key(tx, tz));
  for (const [tx, tz, edge] of [...done, ...[...redo].map(k => [...k.split(',').map(Number), true])]) {
    const f = far.get(key(tx, tz));
    if (!f) continue;
    const mesh = buildFar(tx, tz, f);
    postMessage({ type: 'farmesh', world: w.id, tx, tz, edge, solid: mesh, base: f.base, yLo: f.base / 16, yHi: f.hi }, [mesh]);
  }
  postMessage({ type: 'fardone', world: w.id, list, got: done });
}

function decodeFar(buf) {
  const v = new DataView(buf);
  let p = 12; // "SKF5", x, z (already known)
  const minY = v.getInt16(p); p += 2;
  const varint = () => {
    let r = 0, s = 0, b;
    do { b = v.getUint8(p++); r |= (b & 0x7f) << s; s += 7; } while (b & 0x80);
    return r;
  };
  const text = new TextDecoder();
  const utf = () => {
    const len = v.getUint16(p); p += 2;
    const s = text.decode(new Uint8Array(buf, p, len)); p += len;
    return s;
  };
  const kinds = [];
  for (let n = varint(); n > 0; n--) {
    const name = utf();
    kinds.push({ name, r: v.getUint8(p++), g: v.getUint8(p++), b: v.getUint8(p++) });
  }
  const biomeNames = [];
  for (let n = varint(); n > 0; n--) biomeNames.push(utf());
  const colours = biomeNames.map(b => biomes[b] || biomes['minecraft:plains'] || null);
  const N = FAR * FAR, NONE = -32768;
  // Heights in sixteenths of a block; NONE where a layer is missing. Colours as rgb per sample.
  const f = {
    ground: new Int16Array(N).fill(NONE), water: new Int16Array(N).fill(NONE),
    canopy: new Int16Array(N).fill(NONE), canopyLow: new Int16Array(N).fill(NONE),
    gCol: new Uint8Array(N * 3), wCol: new Uint8Array(N * 3), cCol: new Uint8Array(N * 3), lo: Infinity, hi: -Infinity,
    gKind: new Array(N).fill(null), cKind: new Array(N).fill(null), biome: new Array(N).fill(null),
  };
  const waterBase = { name: WATER, r: 63, g: 118, b: 228 };
  for (let i = 0; i < N; i++) {
    const k = varint();
    if (k === 0) continue;
    const gy = varint() + minY, biome = colours[varint()], depth = varint(), c = varint();
    f.ground[i] = (gy + 1) * 16;
    f.gKind[i] = kinds[k - 1]; f.biome[i] = biome;
    const g = farColour(kinds[k - 1], biome);
    f.gCol.set(g, i * 3);
    f.lo = Math.min(f.lo, gy); f.hi = Math.max(f.hi, gy + 1);
    if (depth > 0) {
      // The same mix as the near view: the water picture at its see-through amount (215 of 255) over the bottom.
      f.water[i] = (gy + depth) * 16 + 14;
      const w = farColour(waterBase, biome), t = waterAlpha(depth) / 255;
      for (let j = 0; j < 3; j++) f.wCol[i * 3 + j] = Math.min(255, w[j] * t + g[j] * (1 - t));
      f.hi = Math.max(f.hi, gy + depth + 1);
    }
    if (c > 0) {
      const top = gy + varint(), thick = varint();
      f.canopy[i] = (top + 1) * 16;
      f.canopyLow[i] = (top + 1 - thick) * 16;
      f.cCol.set(farColour(kinds[c - 1], biome), i * 3);
      f.cKind[i] = kinds[c - 1];
      f.hi = Math.max(f.hi, top + 1);
    }
  }
  f.light = new Uint8Array(buf, p, N);
  if (f.lo > f.hi) { f.lo = 0; f.hi = 0; }
  return f;
}

// The block's top picture averaged to one colour, tinted like the near view; its map colour without pictures.
function farColour(kind, biome) {
  const tex = atlas && atlas.blocks[kind.name];
  const slot = tex ? tex.f[UP] : -1;
  const tint = tex ? tex.t[UP] : plainTint(kind.name);
  let r = kind.r, g = kind.g, b = kind.b;
  if (slot >= 0 && avg) { r = avg[slot * 3]; g = avg[slot * 3 + 1]; b = avg[slot * 3 + 2]; }
  let rgb = null;
  if (tint >= 16) rgb = tint & 0xffffff;
  else if (tint >= 1 && tint <= 3 && biome) rgb = biome[tint - 1];
  if (rgb !== null) {
    if (slot >= 0 && avg) { r = r * ((rgb >> 16) & 255) / 255; g = g * ((rgb >> 8) & 255) / 255; b = b * (rgb & 255) / 255; }
    else { r = (rgb >> 16) & 255; g = (rgb >> 8) & 255; b = rgb & 255; }
  }
  return [r, g, b];
}

// The far data and sample index at a sample position, which may be in the next tile over; null if not loaded.
function farAt(tx, tz, sx, sz) {
  if (sx < 0 || sx >= FAR || sz < 0 || sz >= FAR) {
    tx += Math.floor(sx / FAR); tz += Math.floor(sz / FAR);
    sx = ((sx % FAR) + FAR) % FAR; sz = ((sz % FAR) + FAR) % FAR;
  }
  const f = far.get(key(tx, tz));
  return f ? [f, sz * FAR + sx] : null;
}
// The height of what is seen from above at a sample (water surface or ground), or null.
function farSurface(tx, tz, sx, sz) {
  const a = farAt(tx, tz, sx, sz);
  if (!a) return null;
  const [f, i] = a;
  if (f.ground[i] === -32768) return null;
  return f.water[i] !== -32768 ? f.water[i] : f.ground[i];
}

// The picture for the top of a far sample and the colour to give it: the tint (or white), like the near view; for
// water, the colour that makes the picture come out at the mixed colour on average. null: no picture.
function farTop(kind, biome, rgb) {
  const tex = atlas && atlas.blocks[kind.name];
  const slot = tex ? tex.f[UP] : -1;
  if (slot < 0 || !avg) return null;
  if (kind.name === WATER) {
    const c = [0, 1, 2].map(j => rgb[j] * 255 / Math.max(1, avg[slot * 3 + j]));
    const top = Math.max(255, ...c);
    return { slot, rgb: c.map(x => x * 255 / top) };
  }
  const tint = tex.t[UP];
  let t = null;
  if (tint >= 16) t = tint & 0xffffff;
  else if (tint >= 1 && tint <= 3 && biome) t = biome[tint - 1];
  return { slot, rgb: t === null ? [255, 255, 255] : [(t >> 16) & 255, (t >> 8) & 255, t & 255] };
}
const WATER_KIND = { name: WATER };

function buildFar(tx, tz, f) {
  // Walls go down to the land beside, which may lie far below this tile's own lowest spot.
  let low = f.lo * 16;
  for (let i = 0; i < FAR; i++) for (const [sx, sz] of [[-1, i], [FAR, i], [i, -1], [i, FAR]]) low = Math.min(low, farSurface(tx, tz, sx, sz) ?? low);
  f.base = low - 256; // room for the walls that go on below the ground
  f.open = false;     // whether a tile beside it is not here yet
  const m = new Mesh(f.base);
  const NONE = -32768;
  // A top made of the block's picture, stretched over the 2 by 2 blocks of a sample.
  const top = (X, H, Z, pic, k, alpha) => {
    const r = Math.min(255, Math.round(pic.rgb[0] * k)), g = Math.min(255, Math.round(pic.rgb[1] * k)), b = Math.min(255, Math.round(pic.rgb[2] * k));
    for (const q of faceCorners(UP, [X, H, Z], [X + 32, H, Z + 32])) m.vertex(q[0], q[1], q[2], pic.slot, (q[0] - X) / 2, (q[2] - Z) / 2, r, g, b, alpha);
  };
  const sides = [[NORTH, 0, -1], [SOUTH, 0, 1], [WEST, -1, 0], [EAST, 1, 0]];
  const quad = (pts, rgb, k) => {
    const r = Math.min(255, Math.round(rgb[0] * k)), g = Math.min(255, Math.round(rgb[1] * k)), b = Math.min(255, Math.round(rgb[2] * k));
    for (const q of pts) m.vertex(q[0], q[1], q[2], -1, 0, 0, r, g, b, 255);
  };
  const col = (arr, i) => [arr[i * 3], arr[i * 3 + 1], arr[i * 3 + 2]];
  for (let sz = 0; sz < FAR; sz++) for (let sx = 0; sx < FAR; sx++) {
    const i = sz * FAR + sx;
    if (f.ground[i] === NONE) continue;
    m.glow = f.light[i] * 4;
    const X = sx * 32, Z = sz * 32, a = [X, 0, Z], b = [X + 32, 0, Z + 32];
    const wet = f.water[i] !== NONE;
    const H = wet ? f.water[i] : f.ground[i];
    const rgb = wet ? col(f.wCol, i) : col(f.gCol, i);
    // Slopes facing the light (north-west) are a little brighter, so hills and valleys read.
    let shade = 1;
    if (!wet) {
      const h = (dx, dz) => { const n = farSurface(tx, tz, sx + dx, sz + dz); return n === null ? H : n; };
      shade = Math.max(0.78, Math.min(1.15, 1 + ((h(-1, 0) - h(1, 0)) + (h(0, -1) - h(0, 1))) / 16 * -0.035));
    }
    a[1] = H; b[1] = H;
    const pic = farTop(wet ? WATER_KIND : f.gKind[i], f.biome[i], rgb);
    if (pic) top(X, H, Z, pic, shade, 249); // just under see-through, so the picture's own gaps never show
    else quad(faceCorners(UP, a, b), rgb, shade);
    // The bottom under far water too, so near water next to it shows a bottom when seen at a slant (not the sky).
    if (wet) {
      const G = f.ground[i], bottom = farTop(f.gKind[i], f.biome[i], col(f.gCol, i));
      if (bottom) top(X, G, Z, bottom, 1, 249);
      else quad(faceCorners(UP, [X, G, Z], [X + 32, G, Z + 32]), col(f.gCol, i), 1);
    }
    for (const [side, dx, dz] of sides) {
      let n = farSurface(tx, tz, sx + dx, sz + dz);
      if (n === null) { n = H - 64; f.open ||= !farAt(tx, tz, sx + dx, sz + dz); } // unknown: a short wall, until the neighbour is here
      if (sx + dx < 0 || sx + dx >= FAR || sz + dz < 0 || sz + dz >= FAR) {
        // The tile beside may be a near one, whose true heights differ a little from the samples here. So no sky
        // shows between them: a wall that goes on below the ground, and one just behind the neighbour's own.
        if (n > H) {
          const nb = farAt(tx, tz, sx + dx, sz + dz), back = side ^ 1;
          const x = X + dx, z = Z + dz, at = [x + dx * 32, H - 16, z + dz * 32];
          quad(faceCorners(back, at, [at[0] + 32, n, at[2] + 32]), col(nb[0].water[nb[1]] !== NONE ? nb[0].wCol : nb[0].gCol, nb[1]), SHADE[back] * 0.8);
        }
        n = Math.min(n, H) - 128;
      }
      if (n >= H) continue;
      quad(faceCorners(side, [X, n, Z], [X + 32, H, Z + 32]), rgb, SHADE[side] * (wet ? 0.9 : 0.8));
    }
    // Tree tops: a slab of leaves floating over the ground.
    const up = f.canopy[i];
    if (up === NONE) continue;
    const low = f.canopyLow[i], leaf = col(f.cCol, i);
    // Leaves keep their gaps, so the darker underside shows through like in the game.
    const lpic = farTop(f.cKind[i], f.biome[i], leaf);
    if (lpic) top(X, up, Z, lpic, 1, 255);
    else quad(faceCorners(UP, [X, up, Z], [X + 32, up, Z + 32]), leaf, 1);
    quad(faceCorners(DOWN, [X, low, Z], [X + 32, low, Z + 32]), leaf, SHADE[DOWN]);
    for (const [side, dx, dz] of sides) {
      const nb = farAt(tx, tz, sx + dx, sz + dz);
      const nTop = nb ? nb[0].canopy[nb[1]] : NONE, nLow = nb ? nb[0].canopyLow[nb[1]] : NONE;
      const k = SHADE[side] * 0.9;
      if (nTop === NONE) { quad(faceCorners(side, [X, low, Z], [X + 32, up, Z + 32]), leaf, k); continue; }
      if (nTop < up) quad(faceCorners(side, [X, Math.max(low, nTop), Z], [X + 32, up, Z + 32]), leaf, k);
      if (nLow > low) quad(faceCorners(side, [X, low, Z], [X + 32, Math.min(up, nLow), Z + 32]), leaf, k);
    }
  }
  return m.done();
}

// ---- which block is under the pointer ----

/** The first block along this line of sight: { x, y, z, name, biome }, where the last two may be missing. */
function pickBlock(eye, dir, max) {
  const at = eye.map(Math.floor), step = dir.map(Math.sign), per = dir.map(d => Math.abs(1 / d));
  const next = eye.map((e, i) => dir[i] > 0 ? (at[i] + 1 - e) * per[i] : dir[i] < 0 ? (e - at[i]) * per[i] : Infinity);
  for (let t = 0; t < max;) {
    const hit = blockAt(at, eye, dir);
    if (hit) return { x: at[0], y: at[1], z: at[2], ...hit };
    const i = next[0] < next[1] ? (next[0] < next[2] ? 0 : 2) : (next[1] < next[2] ? 1 : 2);
    t = next[i]; next[i] += per[i]; at[i] += step[i];
  }
  return null;
}
/** The block at x, y, z, or with `down` the first one from there downward; null while its tile is not here. */
function blockIn({ x, y, z, down }) {
  const tx = Math.floor(x / S), tz = Math.floor(z / S), t = tiles.get(key(tx, tz));
  if (!t) return null;
  const c = (z - tz * S) * S + x - tx * S, biome = t.biomeNames[t.biome[c]];
  const kind = h => h > t.yHi || h < t.yLo ? undefined : t.kinds[t.cells[(h - t.yLo) * S * S + c] - 1];
  if (t.lo[c] === -Infinity) return { none: true };
  if (down) {
    y = Math.min(y, t.yHi);
    while (y >= t.lo[c] && !kind(y)) y--;
  }
  const k = kind(y);
  if (!k || k.hidden) return y < t.lo[c] || k ? { x, y, z, biome, buried: true } : { x, y, z, biome, name: 'minecraft:air' };
  return { x, y, z, name: k.name, biome, cube: k.full || k.water || k.shape === LEAVES || k.shape === CLEAR };
}
function blockAt([x, y, z], eye, dir) {
  const tx = Math.floor(x / S), tz = Math.floor(z / S), lx = x - tx * S, lz = z - tz * S, t = tiles.get(key(tx, tz));
  if (t) {
    const c = lz * S + lx;
    if (t.lo[c] === -Infinity || y > t.yHi) return null;
    if (y < t.lo[c]) return {}; // below what was sent: ground nobody can see
    const k = t.kinds[t.cells[(y - t.yLo) * S * S + c] - 1];
    if (!k) return null;
    const side = k.shape === PLANT ? 0.2 : 0, high = k.height > 0 && k.height < 16 && !k.top ? k.height / 16 : 1;
    if (!crosses(eye, dir, [x + side, y + (k.top && k.height < 16 ? 0.5 : 0), z + side], [x + 1 - side, y + high, z + 1 - side])) return null;
    return k.hidden ? {} : { name: k.name, biome: t.biomeNames[t.biome[c]], cube: k.full || k.water || k.shape === LEAVES || k.shape === CLEAR };
  }
  // Far away only heights and the kinds on top are known, one for every 2 by 2 blocks.
  const f = far.get(key(tx, tz));
  if (!f) return null;
  const i = (lz >> 1) * FAR + (lx >> 1), h = y * 16;
  if (f.cKind[i] && h < f.canopy[i] && h >= f.canopyLow[i]) return { name: f.cKind[i].name };
  if (h < f.water[i]) return { name: h < f.ground[i] ? f.gKind[i].name : WATER };
  return h < f.ground[i] ? { name: f.gKind[i].name } : null;
}
function crosses(eye, dir, lo, hi) {
  let from = 0, to = Infinity;
  for (let i = 0; i < 3; i++) {
    if (dir[i] === 0) { if (eye[i] < lo[i] || eye[i] > hi[i]) return false; continue; }
    const a = (lo[i] - eye[i]) / dir[i], b = (hi[i] - eye[i]) / dir[i];
    from = Math.max(from, Math.min(a, b)); to = Math.min(to, Math.max(a, b));
  }
  return from <= to;
}

// ---- reading a tile (format in docs/設計.md) ----

function decode(buf) {
  const v = new DataView(buf);
  let p = 4; // "SKA7"
  const tx = v.getInt32(p); p += 4;
  const tz = v.getInt32(p); p += 4;
  const minY = v.getInt16(p); p += 2;
  const varint = () => {
    let r = 0, s = 0, b;
    do { b = v.getUint8(p++); r |= (b & 0x7f) << s; s += 7; } while (b & 0x80);
    return r;
  };
  const text = new TextDecoder();
  const utf = () => {
    const len = v.getUint16(p); p += 2;
    const s = text.decode(new Uint8Array(buf, p, len)); p += len;
    return s;
  };
  const kinds = [];
  for (let n = varint(); n > 0; n--) {
    const name = utf(), state = utf();
    const r = v.getUint8(p++), g = v.getUint8(p++), b = v.getUint8(p++);
    const shape = v.getUint8(p++), height = v.getUint8(p++), flags = v.getUint8(p++);
    kinds.push(kindOf(name, state, r, g, b, shape, height, (flags & 1) !== 0, (flags & 2) !== 0));
  }
  const biomeNames = [];
  for (let n = varint(); n > 0; n--) biomeNames.push(utf());
  const colours = biomeNames.map(b => biomes[b] || biomes['minecraft:plains'] || null);
  const biome = new Uint16Array(S * S);
  const runs = [];
  const lo = new Float64Array(S * S); // lowest y read per column; -Infinity: nothing there at all
  let yLo = Infinity, yHi = -Infinity;
  for (let c = 0; c < S * S; c++) {
    biome[c] = varint();
    const col = [];
    const count = varint();
    const depth = count > 0 ? varint() : 0;
    for (let n = count; n > 0; n--) {
      const top = varint() + minY, len = varint(), k = varint();
      col.push(top, len, k);
      yHi = Math.max(yHi, top);
      yLo = Math.min(yLo, top - len + 1);
    }
    runs.push(col);
    lo[c] = count > 0 ? col[0] - depth : -Infinity;
    if (count > 0) yLo = Math.min(yLo, lo[c]);
  }
  if (yLo > yHi) { yLo = 0; yHi = -1; }
  const h = yHi - yLo + 1;
  const cells = new Uint16Array(S * S * Math.max(h, 0));
  const top = new Int16Array(S * S);
  for (let c = 0; c < S * S; c++) {
    const col = runs[c];
    if (col.length === 0) { top[c] = -32768; continue; }
    top[c] = col[0];
    for (let i = 0; i < col.length; i += 3) {
      for (let y = col[i]; y > col[i] - col[i + 1]; y--) cells[((y - yLo) * S * S) + c] = col[i + 2] + 1;
    }
  }
  // Light of torches and lamps, for the night: one number per cell from lightLo up; null where it is dark everywhere.
  let light = null, lightLo = 0, lightHi = -1;
  if (v.getUint8(p++)) {
    const glows = [];
    lightLo = Infinity; lightHi = -Infinity;
    for (let c = 0; c < S * S; c++) for (let n = varint(); n > 0; n--) {
      const y = varint() + minY, len = varint();
      glows.push(c, y, len, v.getUint8(p++));
      lightHi = Math.max(lightHi, y); lightLo = Math.min(lightLo, y - len + 1);
    }
    light = new Uint8Array(S * S * (lightHi - lightLo + 1));
    for (let i = 0; i < glows.length; i += 4) for (let y = glows[i + 1], n = glows[i + 2]; n > 0; n--, y--) light[(y - lightLo) * S * S + glows[i]] = glows[i + 3];
  }
  return { tx, tz, minY, kinds, yLo, yHi, cells, lo, top, biome, colours, biomeNames, light, lightLo, lightHi };
}

function kindOf(name, state, r, g, b, shape, height, full, wet) {
  const tex = atlas && atlas.blocks[name];
  const k = { name, state, r, g, b, shape, height, full, wet, tex, hidden: name === 'feathermap:hidden',
    water: name === WATER, tint: shapes && shapes.tints[name] !== undefined ? shapes.tints[name] : plainTint(name),
    parts: null, top: false };
  const props = {};
  if (state) for (const pair of state.split(',')) { const i = pair.indexOf('='); props[pair.slice(0, i)] = pair.slice(i + 1); }
  k.top = props.type === 'top';
  if (shapes && !k.water && !k.hidden && shape !== LEAVES) {
    const parts = partsFor(name, props);
    // Plain cubes keep the quick box drawing (with corner shading); anything else uses the game's shape.
    const turned = parts.some(q => q[1] || q[2]);
    const cube = full || (shape === CLEAR && height === 16);
    if (parts.length && (turned || !cube)) k.parts = parts;
  }
  return k;
}

// The game's models for a block state: the first matching variant, or every matching multipart piece.
function partsFor(name, props) {
  const st = shapes.states[name];
  if (!st) return [];
  if (st.v) {
    for (const [cond, parts] of st.v) {
      let ok = true;
      for (const k in cond) if (props[k] !== cond[k]) { ok = false; break; }
      if (ok) return parts;
    }
    return [];
  }
  const out = [];
  for (const [when, parts] of st.m) if (matches(when, props)) out.push(...parts);
  return out;
}
function matches(when, props) {
  for (const k in when) {
    const v = when[k];
    if (k === 'OR') { if (!v.some(w => matches(w, props))) return false; }
    else if (k === 'AND') { if (!v.every(w => matches(w, props))) return false; }
    else if (!String(v).split('|').includes(props[k])) return false;
  }
  return true;
}

// Without textures, the plain colour of grass, leaves and water still follows the biome.
function plainTint(name) {
  if (name === WATER) return 3;
  if (/^minecraft:(spruce|birch|cherry|azalea|flowering_azalea|pale_oak)_leaves$/.test(name)) return 0;
  if (name.endsWith('_leaves') || name === 'minecraft:vine') return 2;
  if (/^minecraft:(grass_block|short_grass|tall_grass|fern|large_fern)$/.test(name)) return 1;
  return 0;
}

let water = null, dirt = null;
function waterKind() {
  if (!water) water = kindOf(WATER, '', 63, 118, 228, CLEAR, 16, false, false);
  return water;
}

// Cell at tile-local x, z (may step one tile over): kind index + 1, 0 for air, UNKNOWN below what was sent.
// A tile that is not loaded counts as unknown: the far view stands there, and no wall shows along the edge.
function cell(t, x, y, z) {
  if (x < 0 || x >= S || z < 0 || z >= S) {
    t = tiles.get(key(t.tx + Math.floor(x / S), t.tz + Math.floor(z / S)));
    if (!t) return UNKNOWN;
    x = ((x % S) + S) % S;
    z = ((z % S) + S) % S;
  }
  const c = z * S + x;
  if (y < t.lo[c]) return UNKNOWN;
  if (y > t.yHi || y < t.yLo) return 0;
  return t.cells[(y - t.yLo) * S * S + c];
}

// The kind at a spot (null for air, UNKNOWN below what was sent).
function kindAt(t, x, y, z) {
  const k = cell(t, x, y, z);
  if (k <= 0) return k === UNKNOWN ? UNKNOWN : null;
  if (x >= 0 && x < S && z >= 0 && z < S) return t.kinds[k - 1];
  return tiles.get(key(t.tx + Math.floor(x / S), t.tz + Math.floor(z / S))).kinds[k - 1];
}

// Light of torches and lamps in a cell, 0 to 15.
function glow(t, x, y, z) {
  if (x < 0 || x >= S || z < 0 || z >= S) {
    t = tiles.get(key(t.tx + Math.floor(x / S), t.tz + Math.floor(z / S)));
    x = ((x % S) + S) % S; z = ((z % S) + S) % S;
  }
  return !t || !t.light || y > t.lightHi || y < t.lightLo ? 0 : t.light[(y - t.lightLo) * S * S + z * S + x];
}
/** Whether any light can fall on this tile's faces; most tiles have none, and then none of the below is worked out. */
function anyGlow(t) {
  for (const [dx, dz] of [[0, 0], ...AROUND]) if (tiles.get(key(t.tx + dx, t.tz + dz))?.light) return true;
  return false;
}
/**
 * Light on a corner of a face, 0 to 60: the middle of the open cells that meet there in front of the face, so light
 * fades smoothly over the ground. The corner is in sixteenths of a block within the tile.
 */
function glowOn(t, side, px, py, pz) {
  const d = DIRS[side], p = [px, py, pz], at = p.map((v, i) => d[i] ? [Math.floor((v + d[i]) / 16)] : [...new Set([Math.floor((v - 1) / 16), Math.floor((v + 1) / 16)])]);
  let sum = 0, n = 0;
  for (const x of at[0]) for (const y of at[1]) for (const z of at[2]) {
    const g = glow(t, x, y, z);
    if (!g) { const k = kindAt(t, x, y, z); if (k === UNKNOWN || (k !== null && k.full)) continue; }
    sum += g; n++;
  }
  return n ? Math.round(sum * 4 / n) : 0;
}

const wet = k => k !== null && k !== UNKNOWN && (k.water || k.wet);

function hides(other, kind) {
  if (other === UNKNOWN) return true;
  if (other === null) return false;
  if (other.full) return true;
  // Water next to water: no face between them.
  if (kind.water) return wet(other);
  // Glass next to the same glass, leaves next to leaves.
  return other.name === kind.name && (kind.shape === CLEAR || kind.shape === LEAVES) && !other.parts;
}

function solidFor(t, x, y, z) {
  const k = kindAt(t, x, y, z);
  return k === UNKNOWN || (k !== null && (k.full || k.shape === LEAVES)) ? 1 : 0;
}

// ---- building the shapes ----

// Vertex, 12 bytes: three 32-bit words.
//  0: x + 64 (10 bits), z + 64 (10 bits), low 12 bits of y above the tile's base, all in sixteenths of a block
//  1: picture number (12 bits, 4095 = none), u (5 bits), v (5 bits) on the picture (0..16), high 4 bits of y,
//     light of torches and lamps (6 bits, 0..60)
//  2: r, g, b, a
// Quads only: the page draws them with one shared index list.
class Mesh {
  constructor(base) { this.base = base; this.w = new Uint32Array(3 << 12); this.n = 0; this.glow = 0; }
  vertex(x, y, z, slot, u, v, r, g, b, a) {
    if ((this.n + 1) * 3 > this.w.length) { const old = this.w; this.w = new Uint32Array(old.length * 2); this.w.set(old); }
    const yr = Math.round(y) - this.base, o = this.n * 3;
    this.w[o] = (Math.round(x) + 64) | (Math.round(z) + 64) << 10 | (yr & 4095) << 20;
    this.w[o + 1] = (slot < 0 ? NO_TEXTURE : slot) | Math.round(u) << 12 | Math.round(v) << 17 | (yr >> 12) << 22 | this.glow << 26;
    this.w[o + 2] = r | g << 8 | b << 16 | a << 24;
    this.n++;
  }
  done() { return this.w.slice(0, this.n * 3).buffer; }
}

// Brightness of each side, so shapes read clearly without real lighting.
const SHADE = [1.0, 0.5, 0.8, 0.8, 0.66, 0.66];
// Darkening at corners where blocks meet (0 = open, 3 = tucked in).
const AO = [1.0, 0.86, 0.74, 0.62];

// Corners of a box side, in the game's order, with which picture corner each takes (0: u1 v1, 1: u1 v2, 2: u2 v2, 3: u2 v1).
function faceCorners(side, a, b) {
  switch (side) {
    case UP: return [[a[0], b[1], a[2]], [a[0], b[1], b[2]], [b[0], b[1], b[2]], [b[0], b[1], a[2]]];
    case DOWN: return [[a[0], a[1], b[2]], [a[0], a[1], a[2]], [b[0], a[1], a[2]], [b[0], a[1], b[2]]];
    case NORTH: return [[b[0], b[1], a[2]], [b[0], a[1], a[2]], [a[0], a[1], a[2]], [a[0], b[1], a[2]]];
    case SOUTH: return [[a[0], b[1], b[2]], [a[0], a[1], b[2]], [b[0], a[1], b[2]], [b[0], b[1], b[2]]];
    case WEST: return [[a[0], b[1], a[2]], [a[0], a[1], a[2]], [a[0], a[1], b[2]], [a[0], b[1], b[2]]];
    case EAST: return [[b[0], b[1], b[2]], [b[0], a[1], b[2]], [b[0], a[1], a[2]], [b[0], b[1], a[2]]];
  }
}
// The picture position the game gives a point on a side when no uv is set (also used for uvlock).
function autoUV(side, p) {
  switch (side) {
    case UP: return [p[0], p[2]];
    case DOWN: return [p[0], 16 - p[2]];
    case NORTH: return [16 - p[0], 16 - p[1]];
    case SOUTH: return [p[0], 16 - p[1]];
    case WEST: return [p[2], 16 - p[1]];
    default: return [16 - p[2], 16 - p[1]];
  }
}

// The colour a face is multiplied by: the biome colour for tinted faces, white for plain textures,
// or the block's own colour when there is no texture.
function tintColour(kind, tint, textured, t, c) {
  const b = t.colours[t.biome[c]];
  let rgb = null;
  if (tint >= 16) rgb = tint & 0xffffff;
  else if (tint >= 1 && tint <= 3 && b) rgb = b[tint - 1];
  if (rgb !== null) return [(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255];
  if (textured) return [255, 255, 255];
  return [kind.r, kind.g, kind.b];
}

function build(t) {
  const base = (t.yLo - 2) * 16;
  const solid = new Mesh(base), clear = new Mesh(base), lit = anyGlow(t);

  // One side of a plain box block; h: height in sixteenths, y0: bottom inside the block.
  const box = (m, side, x, y, z, y0, h, kind, c, alpha, shade, ao) => {
    const slot = kind.tex ? kind.tex.f[side] : -1;
    const tint = kind.tex ? kind.tex.t[side] : kind.tint;
    const [r, g, b] = tintColour(kind, tint, slot >= 0, t, c);
    const a = [x * 16, y * 16 + y0, z * 16], bb = [x * 16 + 16, y * 16 + y0 + h, z * 16 + 16];
    const p = faceCorners(side, a, bb);
    // Turn the split so corner shading does not show a crease.
    const order = ao && ao[0] + ao[2] < ao[1] + ao[3] ? [1, 2, 3, 0] : [0, 1, 2, 3];
    const own = lit ? glow(t, x, y, z) * 4 : 0; // of a lamp itself
    for (const i of order) {
      if (lit) m.glow = Math.max(own, glowOn(t, side, ...p[i]));
      const [u, v] = autoUV(side, [p[i][0] - x * 16, p[i][1] - y * 16, p[i][2] - z * 16]);
      const f = shade * (ao ? ao[i] : 1);
      m.vertex(p[i][0], p[i][1], p[i][2], slot, u, v, Math.round(r * f), Math.round(g * f), Math.round(b * f), alpha);
    }
  };

  const upAO = (x, y, z) => {
    const s = (dx, dz) => solidFor(t, x + dx, y + 1, z + dz);
    const corner = (dx, dz) => {
      const a = s(dx, 0), b = s(0, dz);
      return AO[a && b ? 3 : a + b + s(dx, dz)];
    };
    // Same corner order as faceCorners(UP): (-,-), (-,+), (+,+), (+,-).
    return [corner(-1, -1), corner(-1, 1), corner(1, 1), corner(1, -1)];
  };

  // Where the open space goes on into the dark, of which nothing was sent: darkness, not the sky.
  const dark = (x, y, z) => {
    for (const side of [DOWN, NORTH, SOUTH, WEST, EAST]) {
      const d = DIRS[side], nx = x + d[0], ny = y + d[1], nz = z + d[2];
      if (ny < t.minY || cell(t, nx, ny, nz) !== UNKNOWN) continue;
      if ((nx < 0 || nx >= S || nz < 0 || nz >= S) && !tiles.has(key(t.tx + Math.floor(nx / S), t.tz + Math.floor(nz / S)))) continue;
      solid.glow = 0;
      for (const q of faceCorners(side ^ 1, [nx * 16, ny * 16, nz * 16], [nx * 16 + 16, ny * 16 + 16, nz * 16 + 16])) solid.vertex(q[0], q[1], q[2], -1, 0, 0, ...world.dark, 255);
    }
  };

  for (let z = 0; z < S; z++) {
    for (let x = 0; x < S; x++) {
      const c = z * S + x;
      if (t.lo[c] === -Infinity) continue;
      for (let y = t.yHi; y >= t.lo[c]; y--) {
        const k = t.cells[(y - t.yLo) * S * S + c];
        if (!k) { if (y < t.top[c]) dark(x, y, z); continue; }
        const kind = t.kinds[k - 1];
        if (kind.hidden) continue;
        if (!kind.full) dark(x, y, z);
        // Shapes smaller than a block, and water, take the light of their own cell, or of the one above.
        if (lit) solid.glow = clear.glow = Math.max(glow(t, x, y, z), glow(t, x, y + 1, z)) * 4;
        if (kind.water || kind.wet) waterCell(t, clear, x, y, z, c);
        if (kind.water) continue;
        if (kind.parts) { model(t, kind.name.includes('glass') ? clear : solid, x, y, z, kind, c); continue; }
        if (kind.shape === PLANT) { plant(t, solid, x, y, z, kind, c); continue; }
        const m = kind.shape === CLEAR ? clear : solid;
        const alpha = kind.shape === CLEAR && !kind.tex ? 205 : 255;
        const h = kind.height, y0 = kind.top && h === 16 && !kind.full ? 8 : 0, hh = y0 ? 8 : h;
        if (hh < 16 || y0 || !hides(kindAt(t, x, y + 1, z), kind)) {
          box(m, UP, x, y, z, y0, hh, kind, c, alpha, SHADE[UP], kind.shape === CLEAR || hh < 16 ? null : upAO(x, y, z));
        }
        if (y0 || !hides(kindAt(t, x, y - 1, z), kind)) box(m, DOWN, x, y, z, y0, hh, kind, c, alpha, SHADE[DOWN]);
        for (let side = 2; side < 6; side++) {
          const d = DIRS[side];
          if (!hides(kindAt(t, x + d[0], y, z + d[2]), kind)) box(m, side, x, y, z, y0, hh, kind, c, alpha, SHADE[side]);
        }
      }
    }
  }
  return { solid: solid.done(), clear: clear.done() };
}

// ---- water ----

// Height of the water surface in a cell, in sixteenths: 16 under more water, lower for flowing water; null if no water.
function waterHeight(t, x, y, z) {
  const k = kindAt(t, x, y, z);
  if (!wet(k)) return null;
  if (wet(kindAt(t, x, y + 1, z))) return 16;
  return k.water && k.height < 16 ? k.height : SOURCE;
}

// Water corners lean towards the neighbours' levels, as in the game, so flowing water slopes.
function cornerHeight(t, x, y, z, dx, dz) {
  let sum = 0, weight = 0;
  for (const [ox, oz] of [[0, 0], [dx, 0], [0, dz], [dx, dz]]) {
    const h = waterHeight(t, x + ox, y, z + oz);
    if (h === 16) return 16;
    if (h !== null) {
      if (h >= SOURCE - 0.01) { sum += h * 10; weight += 10; } else { sum += h; weight += 1; }
    } else {
      const k = kindAt(t, x + ox, y, z + oz);
      if (k === null || (k !== UNKNOWN && !k.full)) weight += 1;
    }
  }
  return weight ? sum / weight : SOURCE;
}

function waterCell(t, m, x, y, z, c) {
  const kind = waterKind();
  const slot = kind.tex ? kind.tex.f[UP] : -1;
  const [r, g, b] = tintColour(kind, 3, slot >= 0, t, c);
  const above = kindAt(t, x, y + 1, z);
  const full = wet(above);
  // Corner heights: (-,-), (-,+), (+,+), (+,-), as in faceCorners(UP).
  const hc = full ? [16, 16, 16, 16]
    : [cornerHeight(t, x, y, z, -1, -1), cornerHeight(t, x, y, z, -1, 1), cornerHeight(t, x, y, z, 1, 1), cornerHeight(t, x, y, z, 1, -1)];
  const X = x * 16, Y = y * 16, Z = z * 16;
  // Depth of the water here: this block and the water under it.
  let depth = 1;
  while (depth < 12 && wet(kindAt(t, x, y - depth, z))) depth++;
  const alpha = waterAlpha(depth);
  const put = (px, py, pz, u, v, f) => m.vertex(px, py, pz, slot, u, v, Math.round(r * f), Math.round(g * f), Math.round(b * f), alpha);
  if (!full && !(above !== null && above !== UNKNOWN && above.full)) {
    put(X, Y + hc[0], Z, 0, 0, 1); put(X, Y + hc[1], Z + 16, 0, 16, 1);
    put(X + 16, Y + hc[2], Z + 16, 16, 16, 1); put(X + 16, Y + hc[3], Z, 16, 0, 1);
  }
  const below = kindAt(t, x, y - 1, z);
  if (!wet(below) && !hides(below, kind)) {
    put(X, Y, Z + 16, 0, 16, SHADE[DOWN]); put(X, Y, Z, 0, 0, SHADE[DOWN]);
    put(X + 16, Y, Z, 16, 0, SHADE[DOWN]); put(X + 16, Y, Z + 16, 16, 16, SHADE[DOWN]);
  }
  // Sides: [side, corner a, corner b] with corners as offsets and their index in hc.
  const sides = [[NORTH, [16, 0, 3], [0, 0, 0]], [SOUTH, [0, 16, 1], [16, 16, 2]], [WEST, [0, 0, 0], [0, 16, 1]], [EAST, [16, 16, 2], [16, 0, 3]]];
  for (const [side, a, b2] of sides) {
    const d = DIRS[side];
    const n = kindAt(t, x + d[0], y, z + d[2]);
    if (wet(n) || hides(n, kind)) continue;
    const ha = hc[a[2]], hb = hc[b2[2]], f = SHADE[side];
    put(X + a[0], Y + ha, Z + a[1], 0, 16 - ha, f); put(X + a[0], Y, Z + a[1], 0, 16, f);
    put(X + b2[0], Y, Z + b2[1], 16, 16, f); put(X + b2[0], Y + hb, Z + b2[1], 16, 16 - hb, f);
  }
}

// ---- the game's shapes ----

// Turns a point (sixteenths, inside the block) as the block state says: x quarter turns, then y quarter turns.
function turnBlock(p, rx, ry) {
  let [x, y, z] = [p[0] - 8, p[1] - 8, p[2] - 8];
  for (let i = 0; i < rx; i++) [y, z] = [z, -y];
  for (let i = 0; i < ry; i++) [x, z] = [-z, x];
  return [x + 8, y + 8, z + 8];
}
function turnDir(d, rx, ry) {
  let [x, y, z] = d;
  for (let i = 0; i < rx; i++) [y, z] = [z, -y];
  for (let i = 0; i < ry; i++) [x, z] = [-z, x];
  return [x, y, z];
}
function sideOf(d) {
  for (let i = 0; i < 6; i++) if (DIRS[i][0] === d[0] && DIRS[i][1] === d[1] && DIRS[i][2] === d[2]) return i;
  return -1;
}
// Turns a point of a box by its own tilt (plants' crossed pictures and the like).
function turnBox(p, turn) {
  if (!turn) return p;
  const [axis, angle, ox, oy, oz, rescale] = turn;
  const a = angle * Math.PI / 180, cos = Math.cos(a), sin = Math.sin(a);
  let x = p[0] - ox, y = p[1] - oy, z = p[2] - oz;
  if (axis === 0) [y, z] = [y * cos - z * sin, y * sin + z * cos];
  else if (axis === 1) [x, z] = [x * cos + z * sin, -x * sin + z * cos];
  else [x, y] = [x * cos - y * sin, x * sin + y * cos];
  if (rescale) {
    const s = 1 / Math.max(Math.abs(cos), 0.0001);
    if (axis !== 0) x *= s;
    if (axis !== 1) y *= s;
    if (axis !== 2) z *= s;
  }
  return [x + ox, y + oy, z + oz];
}

function model(t, m, x, y, z, kind, c) {
  const X = x * 16, Y = y * 16, Z = z * 16;
  for (const [mi, rx, ry, uvlock] of kind.parts) {
    for (const el of shapes.models[mi]) {
      const a = [el[0], el[1], el[2]], b = [el[3], el[4], el[5]], turn = el[6] || null;
      for (let side = 0; side < 6; side++) {
        const f = el[7 + side];
        if (!f) continue;
        const [slot, u1, v1, u2, v2, rot, tinted, cull] = f;
        let out = side;
        if (rx || ry) out = sideOf(turnDir(DIRS[side], rx, ry));
        if (cull >= 0) {
          const cd = rx || ry ? turnDir(DIRS[cull], rx, ry) : DIRS[cull];
          if (hides(kindAt(t, x + cd[0], y + cd[1], z + cd[2]), kind)) continue;
        }
        const uvs = [[u1, v1], [u1, v2], [u2, v2], [u2, v1]];
        const pts = faceCorners(side, a, b).map(p => turnBlock(turnBox(p, turn), rx, ry));
        // Brightness from which way the face looks.
        const e1 = [pts[1][0] - pts[0][0], pts[1][1] - pts[0][1], pts[1][2] - pts[0][2]];
        const e2 = [pts[2][0] - pts[0][0], pts[2][1] - pts[0][1], pts[2][2] - pts[0][2]];
        let nx = e1[1] * e2[2] - e1[2] * e2[1], ny = e1[2] * e2[0] - e1[0] * e2[2], nz = e1[0] * e2[1] - e1[1] * e2[0];
        const len = Math.hypot(nx, ny, nz) || 1;
        nx /= len; ny /= len; nz /= len;
        const shade = nx * nx * 0.66 + nz * nz * 0.8 + ny * ny * (ny > 0 ? 1 : 0.5);
        const [r, g, bl] = tintColour(kind, tinted ? kind.tint : 0, true, t, c);
        for (let i = 0; i < 4; i++) {
          const p = pts[i];
          let [u, v] = uvs[(i + rot) % 4];
          if (uvlock && out >= 0) [u, v] = autoUV(out, p);
          m.vertex(X + p[0], Y + p[1], Z + p[2], slot, Math.min(16, Math.max(0, u)), Math.min(16, Math.max(0, v)),
            Math.round(r * shade), Math.round(g * shade), Math.round(bl * shade), 255);
        }
      }
    }
  }
}

// Grass, flowers and torches without the game's shapes: two crossed pictures.
function plant(t, m, x, y, z, kind, c) {
  const slot = kind.tex ? kind.tex.f[NORTH] : -1;
  const [r, g, b] = tintColour(kind, kind.tex ? kind.tex.t[NORTH] : kind.tint, slot >= 0, t, c);
  const X = x * 16, Y = y * 16, Z = z * 16, H = Y + (slot >= 0 ? 16 : 13);
  const dark = 0.8;
  const v = (px, py, pz, u, w, f) => {
    m.vertex(px, py, pz, slot, u, w, Math.round(r * f), Math.round(g * f), Math.round(b * f), 255);
  };
  v(X + 2, Y, Z + 2, 0, 16, dark); v(X + 14, Y, Z + 14, 16, 16, dark); v(X + 14, H, Z + 14, 16, 0, 1); v(X + 2, H, Z + 2, 0, 0, 1);
  v(X + 14, Y, Z + 2, 0, 16, dark); v(X + 2, Y, Z + 14, 16, 16, dark); v(X + 2, H, Z + 14, 16, 0, 1); v(X + 14, H, Z + 2, 0, 0, 1);
}

function send(t) {
  const mesh = build(t);
  const top = t.top.slice(); // what one stands on, so without the grass
  let lo = Infinity;
  for (let c = 0; c < S * S; c++) {
    if (t.lo[c] === -Infinity) continue;
    lo = Math.min(lo, t.lo[c]);
    for (let y = top[c]; y >= t.lo[c]; y--) {
      const k = cell(t, c % S, y, Math.floor(c / S));
      if (k > 0 && t.kinds[k - 1].shape !== PLANT) { top[c] = y; break; }
    }
  }
  postMessage({ type: 'mesh', world: world.id, tx: t.tx, tz: t.tz, solid: mesh.solid, clear: mesh.clear, top,
    base: (t.yLo - 2) * 16, yLo: lo === Infinity ? t.yLo : lo, yHi: t.yHi + 1 }, [mesh.solid, mesh.clear, top.buffer]);
}
