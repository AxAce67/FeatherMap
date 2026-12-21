// Fetches tiles, keeps their blocks, and builds the shapes the page draws, away from the page's own thread.
'use strict';

const S = 32;
const BOX = 0, CLEAR = 1, LEAVES = 2, PLANT = 3;
const WATERY = /kelp|seagrass|coral(?!_block)|sea_pickle/;
const UNKNOWN = -1; // below what the server sent: treated as solid ground

let world = null;
const tiles = new Map();
const key = (tx, tz) => tx + ',' + tz;

onmessage = e => {
  const m = e.data;
  if (m.type === 'world') { world = m.world; tiles.clear(); }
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
  let p = 4; // "SKA1"
  const tx = v.getInt32(p); p += 4;
  const tz = v.getInt32(p); p += 4;
  const minY = v.getInt16(p); p += 2;
  const varint = () => {
    let r = 0, s = 0, b;
    do { b = v.getUint8(p++); r |= (b & 0x7f) << s; s += 7; } while (b & 0x80);
    return r;
  };
  const text = new TextDecoder();
  const kinds = [];
  for (let n = varint(); n > 0; n--) {
    const len = v.getUint16(p); p += 2;
    const name = text.decode(new Uint8Array(buf, p, len)); p += len;
    const r = v.getUint8(p++), g = v.getUint8(p++), b = v.getUint8(p++);
    const shape = v.getUint8(p++), height = v.getUint8(p++);
    kinds.push({ name, r, g, b, shape, height, full: shape === BOX && height === 16 });
  }
  const runs = [];
  let yLo = Infinity, yHi = -Infinity;
  for (let c = 0; c < S * S; c++) {
    const col = [];
    for (let n = varint(); n > 0; n--) {
      const top = varint() + minY, len = varint(), k = varint();
      col.push(top, len, k);
      yHi = Math.max(yHi, top);
      yLo = Math.min(yLo, top - len + 1);
    }
    runs.push(col);
  }
  if (yLo > yHi) { yLo = 0; yHi = -1; }
  const h = yHi - yLo + 1;
  const cells = new Uint16Array(S * S * Math.max(h, 0));
  const lo = new Float64Array(S * S); // lowest y sent per column; -Infinity: nothing there at all
  const top = new Int16Array(S * S);
  for (let c = 0; c < S * S; c++) {
    const col = runs[c];
    if (col.length === 0) { lo[c] = -Infinity; top[c] = -32768; continue; }
    top[c] = col[0];
    lo[c] = col[col.length - 3] - col[col.length - 2] + 1;
    for (let i = 0; i < col.length; i += 3) {
      for (let y = col[i]; y > col[i] - col[i + 1]; y--) cells[((y - yLo) * S * S) + c] = col[i + 2] + 1;
    }
  }
  return { tx, tz, kinds, yLo, yHi, cells, lo, top };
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

class Mesh {
  constructor() { this.v = new ArrayBuffer(1 << 16); this.n = 0; this.i16 = new Int16Array(this.v); this.u8 = new Uint8Array(this.v); }
  vertex(x, y, z, r, g, b, a) {
    if ((this.n + 1) * 12 > this.v.byteLength) {
      const bigger = new ArrayBuffer(this.v.byteLength * 2);
      new Uint8Array(bigger).set(this.u8);
      this.v = bigger; this.i16 = new Int16Array(bigger); this.u8 = new Uint8Array(bigger);
    }
    const o = this.n * 6;
    this.i16[o] = x; this.i16[o + 1] = y; this.i16[o + 2] = z;
    const c = this.n * 12 + 8;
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
    return { v: this.v.slice(0, this.n * 12), i: idx.buffer };
  }
}

// Brightness of each side, so shapes read clearly without real lighting.
const SHADE = { up: 1.0, down: 0.5, north: 0.8, south: 0.8, east: 0.66, west: 0.66 };
// Darkening at corners where blocks meet (0 = open, 3 = tucked in).
const AO = [1.0, 0.86, 0.74, 0.62];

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

  // Four corners of a face, in sixteenths, given its side.
  const quad = (m, side, x, y, z, h, col, shade, ao) => {
    const X = x * 16, Y = y * 16, Z = z * 16, H = Y + h;
    const a = col.a;
    const c = i => {
      const f = shade * (ao ? ao[i] : 1);
      return [Math.round(col.r * f), Math.round(col.g * f), Math.round(col.b * f)];
    };
    let p;
    switch (side) {
      case 'up': p = [[X, H, Z], [X + 16, H, Z], [X + 16, H, Z + 16], [X, H, Z + 16]]; break;
      case 'down': p = [[X, Y, Z], [X, Y, Z + 16], [X + 16, Y, Z + 16], [X + 16, Y, Z]]; break;
      case 'north': p = [[X, Y, Z], [X + 16, Y, Z], [X + 16, H, Z], [X, H, Z]]; break;
      case 'south': p = [[X, Y, Z + 16], [X, H, Z + 16], [X + 16, H, Z + 16], [X + 16, Y, Z + 16]]; break;
      case 'west': p = [[X, Y, Z], [X, H, Z], [X, H, Z + 16], [X, Y, Z + 16]]; break;
      case 'east': p = [[X + 16, Y, Z], [X + 16, Y, Z + 16], [X + 16, H, Z + 16], [X + 16, H, Z]]; break;
    }
    // Turn the split so corner shading does not show a crease.
    let order = [0, 1, 2, 3];
    if (ao && ao[0] + ao[2] < ao[1] + ao[3]) order = [1, 2, 3, 0];
    for (const i of order) { const [r, g, b] = c(i); m.vertex(p[i][0], p[i][1], p[i][2], r, g, b, a); }
  };

  const upAO = (x, y, z) => {
    const s = (dx, dz) => solidFor(t, tx, tz, x + dx, y + 1, z + dz);
    const corner = (dx, dz) => {
      const a = s(dx, 0), b = s(0, dz);
      return AO[a && b ? 3 : a + b + s(dx, dz)];
    };
    return [corner(-1, -1), corner(1, -1), corner(1, 1), corner(-1, 1)];
  };

  for (let z = 0; z < S; z++) {
    for (let x = 0; x < S; x++) {
      const c = z * S + x;
      if (t.lo[c] === -Infinity) continue;
      for (let y = t.yHi; y >= t.lo[c]; y--) {
        const k = t.cells[(y - t.yLo) * S * S + c];
        if (!k) continue;
        const kind = t.kinds[k - 1];
        const col = { r: kind.r, g: kind.g, b: kind.b, a: kind.shape === CLEAR ? 205 : 255 };
        const m = kind.shape === CLEAR ? clear : solid;
        if (kind.shape === PLANT) { plant(solid, x, y, z, col); continue; }
        let h = kind.height;
        const above = cell(t, tx, tz, x, y + 1, z);
        if (kind.shape === CLEAR && kind.name === 'minecraft:water' && !(above > 0 && t.kinds[above - 1].name === kind.name)) h = 14;
        if (h < 16 || !hides(above, kind, t, tx, tz, x, z)) quad(m, 'up', x, y, z, h, col, SHADE.up, kind.shape === CLEAR ? null : upAO(x, y, z));
        if (!hides(cell(t, tx, tz, x, y - 1, z), kind, t, tx, tz, x, z)) quad(m, 'down', x, y, z, h, col, SHADE.down);
        for (const [side, dx, dz] of [['north', 0, -1], ['south', 0, 1], ['west', -1, 0], ['east', 1, 0]]) {
          if (!hides(cell(t, tx, tz, x + dx, y, z + dz), kind, t, tx, tz, x + dx, z + dz)) quad(m, side, x, y, z, h, col, SHADE[side]);
        }
      }
      // Below what was sent: fill the gap next to a lower neighbour with the bottom block, so nothing shows a hole.
      const bottom = t.cells[(t.lo[c] - t.yLo) * S * S + c];
      if (!bottom) continue;
      const bk = t.kinds[bottom - 1];
      const col = { r: bk.r, g: bk.g, b: bk.b, a: 255 };
      for (const [side, dx, dz] of [['north', 0, -1], ['south', 0, 1], ['west', -1, 0], ['east', 1, 0]]) {
        const nlo = columnLow(tx, tz, x + dx, z + dz);
        if (nlo === null || nlo === -Infinity) continue;
        for (let y = t.lo[c] - 1; y >= nlo; y--) {
          if (!hides(cell(t, tx, tz, x + dx, y, z + dz), bk, t, tx, tz, x + dx, z + dz)) quad(solid, side, x, y, z, 16, col, SHADE[side] * 0.9);
        }
      }
    }
  }
  return { solid: solid.done(), clear: clear.done() };
}

function plant(m, x, y, z, col) {
  const X = x * 16, Y = y * 16, Z = z * 16, H = Y + 13;
  const r = Math.round(col.r * 0.9), g = Math.round(col.g * 0.9), b = Math.round(col.b * 0.9);
  m.vertex(X + 2, Y, Z + 2, r, g, b, 255); m.vertex(X + 14, Y, Z + 14, r, g, b, 255);
  m.vertex(X + 14, H, Z + 14, col.r, col.g, col.b, 255); m.vertex(X + 2, H, Z + 2, col.r, col.g, col.b, 255);
  m.vertex(X + 14, Y, Z + 2, r, g, b, 255); m.vertex(X + 2, Y, Z + 14, r, g, b, 255);
  m.vertex(X + 2, H, Z + 14, col.r, col.g, col.b, 255); m.vertex(X + 14, H, Z + 2, col.r, col.g, col.b, 255);
}

function send(tx, tz) {
  const t = tiles.get(key(tx, tz));
  const mesh = build(tx, tz);
  const top = t.top.slice();
  postMessage({ type: 'mesh', world, tx, tz, solid: mesh.solid, clear: mesh.clear, top },
    [mesh.solid.v, mesh.solid.i, mesh.clear.v, mesh.clear.i, top.buffer]);
}
