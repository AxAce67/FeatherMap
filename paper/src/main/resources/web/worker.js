// Fetches tiles, keeps their blocks, and builds the shapes the page draws, away from the page's own thread.
'use strict';

const S = 32;
const BOX = 0, CLEAR = 1, LEAVES = 2, PLANT = 3;
const WATERY = /kelp|seagrass|coral(?!_block)|sea_pickle/;
const TOPSOIL = /^minecraft:(grass_block|podzol|mycelium|dirt_path|snow_block|snow)$/;
const UNKNOWN = -1; // below what the server sent: treated as solid ground
const SIDES = ['up', 'down', 'north', 'south', 'east', 'west'];
const UP = 0, DOWN = 1, NORTH = 2;
const NO_TEXTURE = 65535;

let world = null;
let atlas = null;   // { size: [w, h], blocks: { name: { f: [6 slots], t: [6 tints] } } } or null: plain colours
let biomes = {};    // name -> [grass, foliage, water]
const tiles = new Map();
const key = (tx, tz) => tx + ',' + tz;

onmessage = e => {
  const m = e.data;
  if (m.type === 'meta') { atlas = m.atlas; biomes = m.biomes || {}; }
  else if (m.type === 'world') { world = m.world; tiles.clear(); }
  else if (m.type === 'load') {
    const w = world;
    load(w, m.tx, m.tz).catch(err => {
      postMessage({ type: 'failed', world: w, tx: m.tx, tz: m.tz, error: String(err && err.stack || err) });
    });
  }
  else if (m.type === 'drop') tiles.delete(key(m.tx, m.tz));
};

async function load(w, tx, tz) {
  let res;
  try {
    res = await fetch(`api/tile/${encodeURIComponent(w)}/${tx}/${tz}`, { signal: AbortSignal.timeout(35000) });
  } catch (err) {
    postMessage({ type: 'failed', world: w, tx, tz });
    return;
  }
  if (w !== world) return;
  if (res.status === 204) {
    postMessage({ type: 'empty', world: w, tx, tz });
    return;
  }
  if (!res.ok) {
    postMessage({ type: 'failed', world: w, tx, tz });
    return;
  }
  let buf;
  try {
    buf = await res.arrayBuffer();
  } catch (err) {
    postMessage({ type: 'failed', world: w, tx, tz });
    return;
  }
  if (w !== world) return;
  tiles.set(key(tx, tz), decode(buf));
  send(tx, tz);
  // Neighbours lose the walls they drew along the shared edge.
  for (const [dx, dz] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) {
    if (!tiles.has(key(tx + dx, tz + dz))) continue;
    try {
      send(tx + dx, tz + dz);
    } catch (err) {
      postMessage({ type: 'error', world, error: String(err && err.stack || err) });
    }
  }
}

// ---- reading a tile (format in docs/設計.md) ----

function decode(buf) {
  const v = new DataView(buf);
  let p = 4; // "SKA4"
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
    const name = utf();
    const r = v.getUint8(p++), g = v.getUint8(p++), b = v.getUint8(p++);
    const shape = v.getUint8(p++), height = v.getUint8(p++);
    const tex = atlas && atlas.blocks[name];
    kinds.push({ name, r, g, b, shape, height, full: shape === BOX && height === 16, tex, tint: tex ? null : plainTint(name),
      hidden: name === 'skyatlas:hidden' });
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
  return { tx, tz, kinds, yLo, yHi, cells, lo, top, biome, colours };
}

// Without textures, the plain colour of grass, leaves and water still follows the biome.
function plainTint(name) {
  if (name === 'minecraft:water') return 3;
  if (/^minecraft:(spruce|birch|cherry|azalea|flowering_azalea|pale_oak)_leaves$/.test(name)) return 0;
  if (name.endsWith('_leaves') || name === 'minecraft:vine') return 2;
  if (/^minecraft:(grass_block|short_grass|tall_grass|fern|large_fern)$/.test(name)) return 1;
  return 0;
}

// Cell at tile-local x, z (may step one tile over): kind index + 1, 0 for air, UNKNOWN below what was sent.
// A tile that is not loaded counts as air, so the edge of what is loaded shows a clean cut.
function cell(t, tx, tz, x, y, z) {
  if (x < 0 || x >= S || z < 0 || z >= S) {
    const nx = tx + Math.floor(x / S), nz = tz + Math.floor(z / S);
    t = tiles.get(key(nx, nz));
    if (!t) return 0;
    x = ((x % S) + S) % S;
    z = ((z % S) + S) % S;
  }
  const c = z * S + x;
  if (y < t.lo[c]) return UNKNOWN;
  if (y > t.yHi || y < t.yLo) return 0;
  return t.cells[(y - t.yLo) * S * S + c];
}

function kindAt(t, tx, tz, x, z, k) {
  if (x >= 0 && x < S && z >= 0 && z < S) return t.kinds[k - 1];
  return tiles.get(key(tx + Math.floor(x / S), tz + Math.floor(z / S))).kinds[k - 1];
}

function columnLow(tx, tz, x, z) {
  const t = tiles.get(key(tx + Math.floor(x / S), tz + Math.floor(z / S)));
  if (!t) return null;
  return t.lo[(((z % S) + S) % S) * S + (((x % S) + S) % S)];
}

// ---- building the shapes ----

// Vertex: x, y, z (int16, sixteenths of a block), picture number (uint16), u, v on the picture (uint8, 0..16),
// 2 spare bytes, r, g, b, a.
const STRIDE = 16;
class Mesh {
  constructor() { this.grow(1 << 16); this.n = 0; }
  grow(bytes) {
    const old = this.u8;
    this.v = new ArrayBuffer(bytes);
    this.i16 = new Int16Array(this.v); this.u16 = new Uint16Array(this.v); this.u8 = new Uint8Array(this.v);
    if (old) this.u8.set(old);
  }
  vertex(x, y, z, slot, u, v, r, g, b, a) {
    if ((this.n + 1) * STRIDE > this.v.byteLength) this.grow(this.v.byteLength * 2);
    const o = this.n * 8;
    this.i16[o] = x; this.i16[o + 1] = y; this.i16[o + 2] = z;
    this.u16[o + 3] = slot < 0 ? NO_TEXTURE : slot;
    this.u8[this.n * STRIDE + 8] = u; this.u8[this.n * STRIDE + 9] = v;
    const c = this.n * STRIDE + 12;
    this.u8[c] = r; this.u8[c + 1] = g; this.u8[c + 2] = b; this.u8[c + 3] = a;
    this.n++;
  }
  done() {
    const quads = this.n / 4;
    const idx = new Uint32Array(quads * 6);
    for (let q = 0; q < quads; q++) {
      const b = q * 4, o = q * 6;
      idx[o] = b; idx[o + 1] = b + 1; idx[o + 2] = b + 2; idx[o + 3] = b; idx[o + 4] = b + 2; idx[o + 5] = b + 3;
    }
    return { v: this.v.slice(0, this.n * STRIDE), i: idx.buffer };
  }
}

// Brightness of each side, so shapes read clearly without real lighting.
const SHADE = [1.0, 0.5, 0.8, 0.8, 0.66, 0.66];
// Darkening at corners where blocks meet (0 = open, 3 = tucked in).
const AO = [1.0, 0.86, 0.74, 0.62];

// Corners of each side (in sixteenths, h = height of the block) and where each corner sits on the picture (0..16).
function corners(side, X, Y, Z, H, h) {
  const X1 = X + 16, Z1 = Z + 16, t = 16 - h;
  switch (side) {
    case UP: return [[X, H, Z, 0, 0], [X1, H, Z, 16, 0], [X1, H, Z1, 16, 16], [X, H, Z1, 0, 16]];
    case DOWN: return [[X, Y, Z, 0, 16], [X, Y, Z1, 0, 0], [X1, Y, Z1, 16, 0], [X1, Y, Z, 16, 16]];
    case NORTH: return [[X, Y, Z, 16, 16], [X1, Y, Z, 0, 16], [X1, H, Z, 0, t], [X, H, Z, 16, t]];
    case 3: return [[X, Y, Z1, 0, 16], [X, H, Z1, 0, t], [X1, H, Z1, 16, t], [X1, Y, Z1, 16, 16]];
    case 4: return [[X1, Y, Z, 16, 16], [X1, Y, Z1, 0, 16], [X1, H, Z1, 0, t], [X1, H, Z, 16, t]];
    case 5: return [[X, Y, Z, 0, 16], [X, H, Z, 0, t], [X, H, Z1, 16, t], [X, Y, Z1, 16, 16]];
  }
}

// The colour a side is multiplied by: the biome colour for tinted sides, white for plain textures,
// or the block's own colour when there is no texture.
function baseColour(kind, side, t, c) {
  const tint = kind.tex ? kind.tex.t[side] : kind.tint;
  const b = t.colours[t.biome[c]];
  let rgb = null;
  if (tint >= 16) rgb = tint & 0xffffff;
  else if (tint >= 1 && tint <= 3 && b) rgb = b[tint - 1];
  if (rgb !== null) return [(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255];
  if (kind.tex && kind.tex.f[side] >= 0) return [255, 255, 255];
  return [kind.r, kind.g, kind.b];
}

let dirt = null;
function dirtKind() {
  if (!dirt) {
    const tex = atlas && atlas.blocks['minecraft:dirt'];
    dirt = { name: 'minecraft:dirt', r: 151, g: 109, b: 77, shape: BOX, height: 16, full: true, tex, tint: 0 };
  }
  return dirt;
}

function hides(nk, kind, t, tx, tz, nx, nz) {
  if (nk === UNKNOWN) return true;
  if (nk === 0) return false;
  const other = kindAt(t, tx, tz, nx, nz, nk);
  if (other.full) return true;
  // Seaweed stands in water: no water face against it.
  if (kind.name === 'minecraft:water' && WATERY.test(other.name)) return true;
  // Water next to water, leaves next to leaves: no face between them.
  return other.name === kind.name && (kind.shape === CLEAR || kind.shape === LEAVES);
}

function solidFor(t, tx, tz, x, y, z) {
  const k = cell(t, tx, tz, x, y, z);
  if (k === UNKNOWN) return 1;
  if (k === 0) return 0;
  const kind = kindAt(t, tx, tz, x, z, k);
  return kind.full || kind.shape === LEAVES ? 1 : 0;
}

function build(tx, tz) {
  const t = tiles.get(key(tx, tz));
  const solid = new Mesh(), clear = new Mesh();

  const quad = (m, side, x, y, z, h, kind, c, alpha, shade, ao) => {
    const slot = kind.tex ? kind.tex.f[side] : -1;
    const [r, g, b] = baseColour(kind, side, t, c);
    const p = corners(side, x * 16, y * 16, z * 16, y * 16 + h, h);
    // Turn the split so corner shading does not show a crease.
    const order = ao && ao[0] + ao[2] < ao[1] + ao[3] ? [1, 2, 3, 0] : [0, 1, 2, 3];
    for (const i of order) {
      const f = shade * (ao ? ao[i] : 1);
      m.vertex(p[i][0], p[i][1], p[i][2], slot, p[i][3], p[i][4], Math.round(r * f), Math.round(g * f), Math.round(b * f), alpha);
    }
  };

  const upAO = (x, y, z) => {
    const s = (dx, dz) => solidFor(t, tx, tz, x + dx, y + 1, z + dz);
    const corner = (dx, dz) => {
      const a = s(dx, 0), b = s(0, dz);
      return AO[a && b ? 3 : a + b + s(dx, dz)];
    };
    return [corner(-1, -1), corner(1, -1), corner(1, 1), corner(-1, 1)];
  };

  const NEIGHBOURS = [[NORTH, 0, -1], [3, 0, 1], [5, -1, 0], [4, 1, 0]];

  for (let z = 0; z < S; z++) {
    for (let x = 0; x < S; x++) {
      const c = z * S + x;
      if (t.lo[c] === -Infinity) continue;
      for (let y = t.yHi; y >= t.lo[c]; y--) {
        const k = t.cells[(y - t.yLo) * S * S + c];
        if (!k) continue;
        const kind = t.kinds[k - 1];
        if (kind.hidden) continue;
        if (kind.shape === PLANT) { plant(solid, x, y, z, kind, t, c); continue; }
        const m = kind.shape === CLEAR ? clear : solid;
        // Water uses its own see-through amount (below 250 tells the page to ignore the picture's); glass keeps the picture's.
        const alpha = kind.name === 'minecraft:water' ? 215 : kind.shape === CLEAR && !kind.tex ? 205 : 255;
        let h = kind.height;
        const above = cell(t, tx, tz, x, y + 1, z);
        if (kind.name === 'minecraft:water' && !(above > 0 && t.kinds[above - 1].name === kind.name)) h = 14;
        if (h < 16 || !hides(above, kind, t, tx, tz, x, z)) {
          quad(m, UP, x, y, z, h, kind, c, alpha, SHADE[UP], kind.shape === CLEAR ? null : upAO(x, y, z));
        }
        if (!hides(cell(t, tx, tz, x, y - 1, z), kind, t, tx, tz, x, z)) quad(m, DOWN, x, y, z, h, kind, c, alpha, SHADE[DOWN]);
        for (const [side, dx, dz] of NEIGHBOURS) {
          if (!hides(cell(t, tx, tz, x + dx, y, z + dz), kind, t, tx, tz, x + dx, z + dz)) {
            quad(m, side, x, y, z, h, kind, c, alpha, SHADE[side]);
          }
        }
      }
      // On the tile's edge the server could not see the next tile, so a column may stop above a lower neighbour there.
      // Fill that gap with the bottom block (dirt under grass) so nothing shows a hole. Inside a tile the server already
      // sent everything down to the neighbours, and air below is a cave: leave it alone.
      if (x > 0 && x < S - 1 && z > 0 && z < S - 1) continue;
      const bottom = t.cells[(t.lo[c] - t.yLo) * S * S + c];
      if (!bottom) continue;
      let bk = t.kinds[bottom - 1];
      if (bk.shape === CLEAR || bk.shape === PLANT || bk.hidden) continue;
      if (TOPSOIL.test(bk.name)) bk = dirtKind();
      for (const [side, dx, dz] of NEIGHBOURS) {
        const nx = x + dx, nz = z + dz;
        if (nx >= 0 && nx < S && nz >= 0 && nz < S) continue;
        const nlo = columnLow(tx, tz, x + dx, z + dz);
        if (nlo === null || nlo === -Infinity) continue;
        for (let y = t.lo[c] - 1; y >= nlo; y--) {
          if (!hides(cell(t, tx, tz, x + dx, y, z + dz), bk, t, tx, tz, x + dx, z + dz)) {
            quad(solid, side, x, y, z, 16, bk, c, 255, SHADE[side] * 0.9);
          }
        }
      }
    }
  }
  return { solid: solid.done(), clear: clear.done() };
}

// Grass, flowers and torches: two crossed pictures.
function plant(m, x, y, z, kind, t, c) {
  const slot = kind.tex ? kind.tex.f[NORTH] : -1;
  const [r, g, b] = baseColour(kind, NORTH, t, c);
  const X = x * 16, Y = y * 16, Z = z * 16, H = Y + (slot >= 0 ? 16 : 13);
  const dark = 0.8;
  const v = (px, py, pz, u, w, f) => {
    m.vertex(px, py, pz, slot, u, w, Math.round(r * f), Math.round(g * f), Math.round(b * f), 255);
  };
  v(X + 2, Y, Z + 2, 0, 16, dark); v(X + 14, Y, Z + 14, 16, 16, dark); v(X + 14, H, Z + 14, 16, 0, 1); v(X + 2, H, Z + 2, 0, 0, 1);
  v(X + 14, Y, Z + 2, 0, 16, dark); v(X + 2, Y, Z + 14, 16, 16, dark); v(X + 2, H, Z + 14, 16, 0, 1); v(X + 14, H, Z + 2, 0, 0, 1);
}

function send(tx, tz) {
  const t = tiles.get(key(tx, tz));
  const mesh = build(tx, tz);
  const top = t.top.slice();
  postMessage({ type: 'mesh', world, tx, tz, solid: mesh.solid, clear: mesh.clear, top },
    [mesh.solid.v, mesh.solid.i, mesh.clear.v, mesh.clear.i, top.buffer]);
}
