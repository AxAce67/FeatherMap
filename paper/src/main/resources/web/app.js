// The map itself: camera, controls, tile loading and drawing with WebGL 2. Shapes are built in worker.js; the search,
// the panel, the buttons and the names on the map are in ui.js.
'use strict';

const S = 32;
const ja = (navigator.language || '').startsWith('ja');
const T = ja ? {
  search: t => `${t} を検索`, hint: '名前か座標（-100 265）でさがせます', goTo: (x, z) => `${x}, ${z} へ移動`, nothing: '見つかりません', clear: '消す',
  players: 'プレイヤー', pins: '目印', areas: '土地', region: '保護範囲', claim: '土地', border: 'ワールドの境界', spawn: 'スポーン地点',
  nobody: '今はだれもいません', unseen: '場所は非表示', noAreas: 'このワールドに土地はありません',
  servers: 'サーバー', down: '停止中', online: n => `${n} 人`, away: n => `${n} につながりません`, time: '時間帯', live: 'サーバーの時刻に合わせる', day: '昼', night: '夜', dayNo: n => `${n} 日目`, rain: '雨', layers: 'レイヤー', worlds: 'ワールド', shown: '地図に出すもの', dark: '暗い画面',
  flat: '真上から見る', tilt: '斜めから見る', north: '北を上にする', zoomIn: '拡大', zoomOut: '縮小', close: '閉じる',
  follow: n => `${n} を追っています`, stop: 'やめる',
  block: 'ブロック', copyPos: '座標をコピー', copyLink: 'リンクをコピー', closer: '近づく', whole: '全体を見る', chase: '追いかける', here: 'ここのブロック', size: '広さ', span: '範囲', empty: 'まだ作られていない場所です', player: 'プレイヤー', pin: '目印', unchase: '追うのをやめる', buried: '地中', copied: 'コピーしました', measure: '距離を測る', nextPoint: '測りたい場所を押してください', height: '高さ', undo: '1 つ戻す',
  biome: 'バイオーム', chunk: 'チャンク', inNether: 'ネザーでの座標', inWorld: '地上での座標', blocks: n => `${n} ブロック`,
  envs: { normal: 'オーバーワールド', nether: 'ネザー', the_end: 'エンド' }, loading: n => `読み込み中 ${n}`,
  nogl: 'このブラウザでは 3D の表示が使えません。', lost: 'サーバーにつながりません',
} : {
  search: t => `Search ${t}`, hint: 'Find by name or coordinates (-100 265)', goTo: (x, z) => `Go to ${x}, ${z}`, nothing: 'Nothing found', clear: 'Clear',
  players: 'Players', pins: 'Markers', areas: 'Areas', region: 'Regions', claim: 'Claims', border: 'World border', spawn: 'Spawn',
  nobody: 'No one is online', unseen: 'Place hidden', noAreas: 'This world has no areas',
  servers: 'Servers', down: 'Not running', online: n => `${n} online`, away: n => `No answer from ${n}`, time: 'Time of day', live: 'Follow the server', day: 'Day', night: 'Night', dayNo: n => `Day ${n}`, rain: 'rain', layers: 'Layers', worlds: 'World', shown: 'On the map', dark: 'Dark page',
  flat: 'From above', tilt: 'At an angle', north: 'Turn north up', zoomIn: 'Zoom in', zoomOut: 'Zoom out', close: 'Close',
  follow: n => `Following ${n}`, stop: 'Stop',
  block: 'Block', copyPos: 'Copy place', copyLink: 'Copy link', closer: 'Closer', whole: 'See all of it', chase: 'Follow', here: 'The block here', size: 'Size', span: 'From and to', empty: 'Nothing has been generated here yet', player: 'Player', pin: 'Marker', unchase: 'Stop following', buried: 'Underground', copied: 'Copied', measure: 'Measure', nextPoint: 'Press the place to measure to', height: 'Height', undo: 'Undo the last point',
  biome: 'Biome', chunk: 'Chunk', inNether: 'In the Nether', inWorld: 'In the Overworld', blocks: n => `${n} blocks`,
  envs: { normal: 'Overworld', nether: 'Nether', the_end: 'The End' }, loading: n => `Loading ${n}`,
  nogl: 'This browser cannot show the 3D map (WebGL 2 is needed).', lost: 'No answer from the server',
};
document.documentElement.lang = ja ? 'ja' : 'en';

const $ = id => document.getElementById(id);
const canvas = $('map');
const gl = canvas.getContext('webgl2', { alpha: false, antialias: true, powerPreference: 'high-performance' });
const touch = matchMedia('(pointer: coarse)').matches;
// Phones take the graphics away from pages in the background: start again, at the same place, when they are back.
canvas.addEventListener('webglcontextlost', e => e.preventDefault());
canvas.addEventListener('webglcontextrestored', () => location.reload());
let SKY = [0.875, 0.906, 0.933]; // follows the light or dark page
const MOON = [0.29, 0.34, 0.50];
// Worlds without a sky: the colour of the air, and how bright it is away from lamps and lava.
const AIR = { nether: { sky: [0.20, 0.06, 0.055], shade: [0.80, 0.70, 0.67] }, the_end: { sky: [0.075, 0.055, 0.10], shade: null } };

// ---- camera ----
const cam = { x: 0, y: 64, z: 0, yaw: 0, pitch: 0.75, dist: 120 };
const FOV = 50 * Math.PI / 180;
const MAX_DIST = touch ? 400 : 600;
let servers = [], server = 'this', base = ''; // all servers; the one shown and where its answers come from
let worlds = [], world = null, opened = 0, savedPitch = 0.75;
const layers = (() => { try { return JSON.parse(localStorage.getItem('feathermap'))?.layers ?? {}; } catch { return {}; } })(); // kind -> false when switched off

// Near: full blocks. Beyond, out to the view's edge: the light far view.
// Full blocks are worth it only while a block is a few pixels or more on screen: the farther the camera, the smaller
// this circle, and from high up everything is the far view.
function nearRadius() {
  const eye = touch ? 250 : 280;
  return Math.min(touch ? 128 : 176, Math.sqrt(Math.max(0, eye * eye - cam.dist * cam.dist)));
}
let stretch = 1; // how much farther to show than the distance says; see standOnGround
function viewRadius() {
  return Math.min(touch ? 640 : 960, 192 + cam.dist * stretch * 2.5);
}

// ---- small matrix helpers (column-major) ----
function perspective(fovy, aspect, near, far) {
  const f = 1 / Math.tan(fovy / 2), nf = 1 / (near - far);
  return new Float32Array([f / aspect, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) * nf, -1, 0, 0, 2 * far * near * nf, 0]);
}
function lookAt(e, up) {
  // Looks from e at the origin.
  let zx = e[0], zy = e[1], zz = e[2];
  let l = Math.hypot(zx, zy, zz); zx /= l; zy /= l; zz /= l;
  let xx = up[1] * zz - up[2] * zy, xy = up[2] * zx - up[0] * zz, xz = up[0] * zy - up[1] * zx;
  l = Math.hypot(xx, xy, xz); xx /= l; xy /= l; xz /= l;
  const yx = zy * xz - zz * xy, yy = zz * xx - zx * xz, yz = zx * xy - zy * xx;
  return new Float32Array([
    xx, yx, zx, 0, xy, yy, zy, 0, xz, yz, zz, 0,
    -(xx * e[0] + xy * e[1] + xz * e[2]), -(yx * e[0] + yy * e[1] + yz * e[2]), -(zx * e[0] + zy * e[1] + zz * e[2]), 1]);
}
function mul(a, b) {
  const o = new Float32Array(16);
  for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) {
    o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
  }
  return o;
}
function eyeOffset() {
  const cp = Math.cos(cam.pitch);
  return [cam.dist * cp * Math.sin(cam.yaw), cam.dist * Math.sin(cam.pitch), cam.dist * cp * Math.cos(cam.yaw)];
}

// ---- WebGL ----
let prog, loc;
function setupGL() {
  // Vertex layout: see Mesh in worker.js.
  const vs = `#version 300 es
    in uvec2 aP; in vec4 aCol;
    uniform mat4 uVP; uniform vec3 uOrigin; uniform vec3 uEye; uniform vec2 uFog;
    out vec4 vCol; out float vFog; out float vGlow; out vec2 vUV; flat out float vSlot;
    void main() {
      uint y = (aP.x >> 20u) | (((aP.y >> 22u) & 15u) << 12u);
      vec3 q = vec3(float(aP.x & 1023u) - 64.0, float(y), float((aP.x >> 10u) & 1023u) - 64.0);
      vec3 p = q / 16.0 + uOrigin;
      gl_Position = uVP * vec4(p, 1.0);
      vCol = aCol;
      uint slot = aP.y & 4095u;
      vSlot = slot == 4095u ? 65535.0 : float(slot);
      vUV = vec2(float((aP.y >> 12u) & 31u), float((aP.y >> 17u) & 31u));
      vGlow = float(aP.y >> 26u) / 60.0;
      vFog = clamp((length(p.xz - uEye.xz) - uFog.x) / (uFog.y - uFog.x), 0.0, 1.0);
    }`;
  const fs = `#version 300 es
    precision highp float; // phones get the picture positions wrong with less (stripes, holes)
    in vec4 vCol; in float vFog; in float vGlow; in vec2 vUV; flat in float vSlot;
    uniform float uNight; uniform vec3 uShade; uniform vec3 uSky; uniform sampler2D uTex; uniform float uCut; uniform vec2 uAtlas; out vec4 o;
    void main() {
      vec4 c = vCol;
      if (vSlot < 65000.0) {
        // Stay inside this block's own picture, so the one next to it on the sheet never shows as a line.
        float cols = uAtlas.x / 16.0;
        vec2 cell = vec2(mod(vSlot, cols), floor(vSlot / cols)) * 16.0;
        vec2 uv = (cell + clamp(vUV, 0.02, 15.98)) / uAtlas;
        vec2 d = vUV / uAtlas;
        vec4 t = textureGrad(uTex, uv, dFdx(d), dFdy(d));
        float a = t.a;
        if (uCut >= 0.5 && vCol.a >= 0.98) {
          // Cut-out pictures (flowers, grass): give the edge a soft step one pixel wide; the screen's edge smoothing
          // then draws it without flicker.
          a = clamp((a - 0.5) / max(fwidth(a), 0.0001) + 0.5, 0.0, 1.0);
        }
        c = vec4(t.rgb * vCol.rgb, vCol.a < 0.98 ? vCol.a : a);
      }
      if (c.a < (uCut >= 0.5 ? 0.004 : uCut)) discard;
      if (uNight > 0.0) {
        // Moonlight, and the light of torches: weaker with distance as in the game, and warmer the weaker it is.
        float g = vGlow / (3.0 - 2.0 * vGlow);
        vec3 lamp = vec3(g, g * ((g * 0.6 + 0.4) * 0.6 + 0.4), g * (g * g * 0.6 + 0.4)) * 1.1;
        c.rgb *= mix(vec3(1.0), min(uShade + lamp, 1.0), uNight);
      }
      // The solid pass draws whole: its alpha only says how much of the pixel's edge the shape covers.
      o = vec4(mix(c.rgb, uSky, vFog), uCut >= 0.5 && vCol.a < 0.98 ? 1.0 : c.a);
    }`;
  const sh = (type, src) => {
    const s = gl.createShader(type);
    gl.shaderSource(s, src); gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
    return s;
  };
  prog = gl.createProgram();
  gl.attachShader(prog, sh(gl.VERTEX_SHADER, vs));
  gl.attachShader(prog, sh(gl.FRAGMENT_SHADER, fs));
  gl.linkProgram(prog);
  if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(prog));
  loc = {};
  for (const n of ['uVP', 'uOrigin', 'uEye', 'uFog', 'uSky', 'uNight', 'uShade', 'uAtlas', 'uTex', 'uCut']) loc[n] = gl.getUniformLocation(prog, n);
  loc.aP = gl.getAttribLocation(prog, 'aP');
  loc.aCol = gl.getAttribLocation(prog, 'aCol');
  gl.enable(gl.DEPTH_TEST);
  // Only the front of each face: thin shapes like flower petals have a front and a back at the same height, which
  // would otherwise take turns showing (a lighter top, a darker underside) as the view moves.
  gl.enable(gl.CULL_FACE);
  gl.clearColor(SKY[0], SKY[1], SKY[2], 1);
}

// Every mesh is quads, so all share one index list: 0 1 2, 0 2 3, then the next four.
let quadIndex = null, quadCap = 0;
function quadIndices(quads) {
  if (quads <= quadCap) return quadIndex;
  quadCap = Math.max(quads, quadCap * 2, 1 << 14);
  const idx = new Uint32Array(quadCap * 6);
  for (let q = 0; q < quadCap; q++) {
    const b = q * 4, o = q * 6;
    idx[o] = b; idx[o + 1] = b + 1; idx[o + 2] = b + 2; idx[o + 3] = b; idx[o + 4] = b + 2; idx[o + 5] = b + 3;
  }
  if (!quadIndex) quadIndex = gl.createBuffer();
  gl.bindVertexArray(null);
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, quadIndex);
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, idx, gl.STATIC_DRAW);
  return quadIndex;
}

function upload(buf) {
  const quads = buf.byteLength / 48;
  if (quads === 0) return null;
  const ib = quadIndices(quads);
  const vao = gl.createVertexArray();
  gl.bindVertexArray(vao);
  const vb = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, vb);
  gl.bufferData(gl.ARRAY_BUFFER, buf, gl.STATIC_DRAW);
  gl.enableVertexAttribArray(loc.aP);
  gl.vertexAttribIPointer(loc.aP, 2, gl.UNSIGNED_INT, 12, 0);
  gl.enableVertexAttribArray(loc.aCol);
  gl.vertexAttribPointer(loc.aCol, 4, gl.UNSIGNED_BYTE, true, 12, 8);
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib);
  gl.bindVertexArray(null);
  return { vao, vb, count: quads * 6, bytes: buf.byteLength };
}
function free(part) {
  if (!part) return;
  gl.deleteVertexArray(part.vao); gl.deleteBuffer(part.vb);
}

// ---- tiles ----
const worker = new Worker('worker.js');
const tiles = new Map(); // "tx,tz" -> { tx, tz, state, solid, clear, top, retry }
let inflight = 0, waiting = 0;
const MAX_INFLIGHT = 6;
const key = (tx, tz) => tx + ',' + tz;

worker.onmessage = e => {
  const m = e.data;
  if (m.error) console.error('FeatherMap worker:', m.error);
  if (m.world !== opened || m.type === 'error') return;
  if (m.type === 'picked') {
    if (m.hover) { if (m.id === hoverId) hovered(m.hit); } else if (m.id === pickId) picked(m.hit);
    return;
  }
  if (m.type === 'found') { found(m.id, m.hit); return; }
  if (m.type === 'fardone') {
    farInflight--;
    const got = new Set((m.got || []).map(([x, z]) => key(x, z)));
    for (const [x, z] of m.list) {
      const f = farTiles.get(key(x, z));
      if (f && !got.has(key(x, z)) && (f.state === 'loading' || f.state === 'stale')) {
        f.state = f.solid ? 'stale' : 'failed'; f.retry = performance.now() + 2000;
      }
    }
    schedule();
    return;
  }
  if (m.type === 'farmesh' || m.type === 'farnone') {
    const f = farTiles.get(key(m.tx, m.tz));
    if (!f) return;
    free(f.solid);
    f.solid = m.type === 'farmesh' ? upload(m.solid) : null;
    if (m.type === 'farmesh') quadIndices(m.solid.byteLength / 48);
    if (!m.edge) { f.state = f.changed ? 'stale' : 'ready'; f.retry = 0; f.changed = false; } // edge: only made again to fit a new neighbour
    f.base = m.base; f.yLo = m.yLo; f.yHi = m.yHi;
    redraw();
    return;
  }
  const t = tiles.get(key(m.tx, m.tz));
  if (!t) return;
  if (t.state === 'loading') inflight--;
  if (m.type === 'came') {
    if (t.state === 'loading') { t.state = 'came'; schedule(); }
    return;
  }
  if (m.type === 'mesh') {
    // A bigger tile than the shared index list covers: grow it before any VAO uses it.
    quadIndices(Math.max(m.solid.byteLength, m.clear.byteLength) / 48);
    free(t.solid); free(t.clear);
    t.solid = upload(m.solid); t.clear = upload(m.clear); t.top = m.top; t.state = 'ready';
    t.base = m.base; t.yLo = m.yLo; t.yHi = m.yHi;
  } else if (m.type === 'empty') {
    free(t.solid); free(t.clear);
    t.solid = t.clear = null; t.state = 'empty';
  } else if (t.state === 'ready') {
    t.again = performance.now() + 3000; // it changed, but the new one could not be had yet
  } else {
    // Busy server: try again soon. Anything else: a little later.
    t.state = 'failed'; t.retry = performance.now() + (m.busy ? 1500 : 5000);
  }
  schedule();
  redraw();
  if (m.type !== 'failed') tileCame(m.tx, m.tz, m.type === 'empty');
};

const farTiles = new Map(); // "tx,tz" -> { tx, tz, state, solid, base, yLo, yHi, retry }
let farInflight = 0;
const FAR_BATCH = 32, MAX_FAR_INFLIGHT = 2;

function scheduleFar() {
  const r = viewRadius();
  const ctx = Math.floor(cam.x / S), ctz = Math.floor(cam.z / S), n = Math.ceil(r / S);
  const want = [];
  const now = performance.now();
  for (let dz = -n; dz <= n; dz++) for (let dx = -n; dx <= n; dx++) {
    const tx = ctx + dx, tz = ctz + dz;
    const d = Math.hypot((tx + 0.5) * S - cam.x, (tz + 0.5) * S - cam.z);
    if (d > r + S) continue;
    const f = farTiles.get(key(tx, tz));
    if (!f || ((f.state === 'failed' || f.state === 'stale') && now > f.retry)) want.push([d, tx, tz]);
  }
  want.sort((a, b) => a[0] - b[0]);
  while (want.length && farInflight < MAX_FAR_INFLIGHT) {
    const list = want.splice(0, FAR_BATCH).map(([, tx, tz]) => [tx, tz]);
    for (const [tx, tz] of list) {
      const f = farTiles.get(key(tx, tz));
      if (f) f.state = f.solid ? 'stale' : 'loading', f.retry = Infinity;
      else farTiles.set(key(tx, tz), { tx, tz, state: 'loading', solid: null, retry: Infinity });
    }
    worker.postMessage({ type: 'far', list });
    farInflight++;
  }
  for (const [k, f] of farTiles) {
    if (f.state === 'loading' || f.retry === Infinity) continue;
    if (Math.hypot((f.tx + 0.5) * S - cam.x, (f.tz + 0.5) * S - cam.z) > r + 3 * S) {
      free(f.solid);
      farTiles.delete(k);
      worker.postMessage({ type: 'fardrop', tx: f.tx, tz: f.tz });
    }
  }
}

function schedule() {
  scheduleFar();
  // From high up, no full tiles at all (r = -S keeps even the centre tile out).
  const r = nearRadius() < 24 ? -S : nearRadius();
  const ctx = Math.floor(cam.x / S), ctz = Math.floor(cam.z / S), n = Math.ceil(r / S);
  const want = [];
  for (let dz = -n; dz <= n; dz++) for (let dx = -n; dx <= n; dx++) {
    const tx = ctx + dx, tz = ctz + dz;
    const d = Math.hypot((tx + 0.5) * S - cam.x, (tz + 0.5) * S - cam.z);
    if (d > r + S) continue;
    const t = tiles.get(key(tx, tz));
    if (!t || (t.state === 'failed' && performance.now() > t.retry)) want.push([d, tx, tz]);
    else if (t.again < performance.now() && t.state !== 'loading' && t.state !== 'came') { t.again = undefined; worker.postMessage({ type: 'load', tx, tz }); }
  }
  want.sort((a, b) => a[0] - b[0]);
  for (const [, tx, tz] of want) {
    if (inflight >= MAX_INFLIGHT) break;
    tiles.set(key(tx, tz), { tx, tz, state: 'loading' });
    worker.postMessage({ type: 'load', tx, tz });
    inflight++;
  }
  // The worker shapes a tile once those beside it are there, so it needs to know which will come.
  const coming = want.map(([, tx, tz]) => key(tx, tz));
  for (const [k, t] of tiles) if (t.state === 'loading') coming.push(k);
  if (coming.length || waiting) worker.postMessage({ type: 'coming', list: coming });
  waiting = coming.length;
  for (const [k, t] of tiles) {
    if (t.state === 'loading') continue;
    if (Math.hypot((t.tx + 0.5) * S - cam.x, (t.tz + 0.5) * S - cam.z) > r + 3 * S) {
      free(t.solid); free(t.clear);
      tiles.delete(k);
      worker.postMessage({ type: 'drop', tx: t.tx, tz: t.tz });
    }
  }
  showStatus();
}

function groundAt(x, z) {
  const t = tiles.get(key(Math.floor(x / S), Math.floor(z / S)));
  if (!t || !t.top) return null;
  const v = t.top[(Math.floor(z) - t.tz * S) * S + (Math.floor(x) - t.tx * S)];
  return v === -32768 ? null : v + 1;
}

// Asks the worker, which holds the blocks, for the one under this point of the map; the answer goes to picked().
let pickId = 0, hoverId = 0;
function pick(px, py, hover) {
  const { eye, dir } = sight(px, py);
  worker.postMessage({ type: 'pick', id: hover ? ++hoverId : ++pickId, hover, eye, dir, max: cam.dist + viewRadius() * 1.5 });
}
/** The line of sight through a point of the page. */
function sight(px, py) {
  const eye = eyeOffset(), n = Math.hypot(...eye), f = eye.map(v => -v / n);
  const right = [Math.cos(cam.yaw), 0, -Math.sin(cam.yaw)];
  const up = [-right[2] * f[1], right[2] * f[0] - right[0] * f[2], right[0] * f[1]];
  const h = Math.tan(FOV / 2), sx = (px / canvas.clientWidth * 2 - 1) * h * canvas.clientWidth / canvas.clientHeight, sy = (1 - py / canvas.clientHeight * 2) * h;
  const d = f.map((v, i) => v + right[i] * sx + up[i] * sy), len = Math.hypot(...d);
  return { eye: [cam.x + eye[0], cam.y + eye[1], cam.z + eye[2]], dir: d.map(v => v / len) };
}

// ---- drawing ----
// How much of a night it is, 0 to 1. The game's day has 24000 ticks and starts at six in the morning.
let night = 0;
function nightNow() {
  const w = worlds.find(w => w.name === world);
  if (w?.env !== 'normal' || layers.time === 'day') return 0;
  if (layers.time === 'night') return 1;
  const t = w.time % 24000;
  return Math.max(0, Math.min(1, t < 18000 ? (t - 11800) / 1800 : (24000 - t) / 1800));
}
function dusk() {
  const to = nightNow();
  if (night === to) return;
  night = Math.abs(to - night) < 0.01 || calm.matches ? to : night + (to - night) * 0.12;
  redraw();
}
let needDraw = true, vp = null;
function redraw() { needDraw = true; }

function resize() {
  const dpr = Math.min(devicePixelRatio || 1, touch ? 1.5 : 2);
  const w = Math.round(canvas.clientWidth * dpr), h = Math.round(canvas.clientHeight * dpr);
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; redraw(); }
}

// ?debug in the address shows frames per second and how much is drawn, to check phones.
const DEBUG = new URLSearchParams(location.search).has('debug');
const frameTimes = [];
let lastFrame = 0;

function frame(now) {
  requestAnimationFrame(frame);
  if (DEBUG) {
    if (lastFrame) frameTimes.push(now - lastFrame);
    if (frameTimes.length > 60) frameTimes.shift();
    lastFrame = now;
  }
  resize();
  // Ease the camera height to the ground under it.
  steer(now);
  glide();
  standOnGround();
  dusk();
  if (!needDraw) return;
  needDraw = false;
  const r = viewRadius();
  const eye = eyeOffset();
  const proj = perspective(FOV, canvas.width / canvas.height, Math.max(0.5, cam.dist * 0.02), r * 1.5 + cam.dist * 2);
  vp = mul(proj, lookAt(eye, [0, 1, 0]));
  gl.viewport(0, 0, canvas.width, canvas.height);
  gl.useProgram(prog);
  gl.uniformMatrix4fv(loc.uVP, false, vp);
  gl.uniform3fv(loc.uEye, eye);
  gl.uniform2f(loc.uFog, r * 0.65, r);
  const air = AIR[worlds.find(w => w.name === world)?.env];
  const sky = air ? air.sky : SKY.map((v, i) => v + ([0.045, 0.065, 0.12][i] - v) * night);
  gl.clearColor(...sky, 1);
  gl.uniform3fv(loc.uSky, sky);
  gl.uniform1f(loc.uNight, air ? (air.shade ? 1 : 0) : night);
  gl.uniform3fv(loc.uShade, air?.shade ?? MOON);
  gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  gl.uniform2f(loc.uAtlas, atlasSize[0], atlasSize[1]);
  gl.uniform1i(loc.uTex, 0);
  gl.activeTexture(gl.TEXTURE0);
  gl.bindTexture(gl.TEXTURE_2D, atlasTexture);
  gl.uniform1f(loc.uCut, 0.5);
  const ready = [...tiles.values()].filter(t => t.state === 'ready' && onScreen(t));
  const draw = (t, part) => {
    gl.uniform3f(loc.uOrigin, t.tx * S - cam.x, t.base / 16 - cam.y, t.tz * S - cam.z);
    gl.bindVertexArray(part.vao);
    gl.drawElements(gl.TRIANGLES, part.count, gl.UNSIGNED_INT, 0);
  };
  gl.disable(gl.BLEND);
  gl.depthMask(true);
  gl.enable(gl.SAMPLE_ALPHA_TO_COVERAGE); // soft cut-out edges, see the picture shader
  for (const t of ready) if (t.solid) draw(t, t.solid);
  // The far view wherever the full tile is not ready (far away, or still loading).
  let farDrawn = 0;
  for (const f of farTiles.values()) {
    if (!f.solid || f.base === undefined) continue;
    const t = tiles.get(f.tx + ',' + f.tz);
    if (t && t.state === 'ready') continue;
    if (!onScreen(f)) continue;
    draw(f, f.solid);
    farDrawn++;
  }
  // Water and glass last, far to near, so what is behind shows through.
  const ex = cam.x + eye[0], ez = cam.z + eye[2];
  const dist = t => Math.hypot((t.tx + 0.5) * S - ex, (t.tz + 0.5) * S - ez);
  gl.disable(gl.SAMPLE_ALPHA_TO_COVERAGE);
  gl.enable(gl.BLEND);
  // Keep the picture itself opaque, so the page behind never shows through water.
  gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE);
  gl.depthMask(false);
  gl.uniform1f(loc.uCut, 0.02);
  for (const t of ready.filter(t => t.clear).sort((a, b) => dist(b) - dist(a))) draw(t, t.clear);
  drawAreas();
  gl.depthMask(true);
  gl.bindVertexArray(null);
  placeLabels();
  if (DEBUG) {
    const avg = frameTimes.reduce((a, b) => a + b, 0) / Math.max(1, frameTimes.length);
    let tris = 0;
    for (const t of ready) tris += ((t.solid ? t.solid.count : 0) + (t.clear ? t.clear.count : 0)) / 3;
    let bytes = 0;
    for (const t of tiles.values()) bytes += (t.solid ? t.solid.bytes : 0) + (t.clear ? t.clear.bytes : 0);
    for (const f of farTiles.values()) bytes += f.solid ? f.solid.bytes : 0;
    $('debug').textContent = `${Math.round(1000 / avg)} fps · ${ready.length} + ${farDrawn} far tiles · ${(tris / 1e6).toFixed(2)}M tris · ${Math.round(bytes / 1e6)} MB`;
  }
  showScale();
}

// False when the tile's box is wholly outside one edge of the view, so it need not be drawn.
function onScreen(t) {
  const x0 = t.tx * S - cam.x, z0 = t.tz * S - cam.z, y0 = t.yLo - cam.y, y1 = t.yHi + 1 - cam.y;
  let left = 0, right = 0, below = 0, above = 0, behind = 0;
  for (let i = 0; i < 8; i++) {
    const x = x0 + (i & 1 ? S : 0), y = i & 2 ? y1 : y0, z = z0 + (i & 4 ? S : 0);
    const cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12];
    const cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13];
    const cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
    if (cx < -cw) left++;
    if (cx > cw) right++;
    if (cy < -cw) below++;
    if (cy > cw) above++;
    if (cw <= 0) behind++;
  }
  return left < 8 && right < 8 && below < 8 && above < 8 && behind < 8;
}

// ---- changes while the page is open ----
let changesSince = 0;
async function pollChanges() {
  if (!document.hidden && world) {
    try {
      const w = opened;
      const r = await (await fetch(`${base}api/changes?world=${encodeURIComponent(world)}&since=${changesSince}`)).json();
      if (w === opened) {
        if (changesSince) {
          // After a long time in the background the server no longer knows what changed: then everything is looked at again.
          const changed = r.missed ? [...tiles.values(), ...farTiles.values()].map(t => [t.tx, t.tz]) : r.tiles;
          for (const [tx, tz] of changed) {
            const t = tiles.get(key(tx, tz));
            if (t) t.again = 0; // one just on its way may still be the old one
            const f = farTiles.get(key(tx, tz));
            if (f && f.state === 'ready') { f.state = 'stale'; f.retry = 0; }
            else if (f) f.changed = true;
          }
          if (changed.length) schedule();
        }
        changesSince = r.now;
      }
    } catch (e) { /* the server may be restarting */ }
  }
  setTimeout(pollChanges, 5000);
}

// ---- areas: borders, regions, claims (from /api/markers) ----
// Each area is a low see-through wall along its outline with a line on top and at the bottom. The lines keep the same
// width on screen, so the outline is there from straight above too; behind hills the top line shows faintly.
let areaProg = null, areaLoc = null, areaLines = null, boxLines = null, routeEdge = null, routeLines = null, areas = [];
function setupAreas() {
  const vs = `#version 300 es
    in vec3 aPos; in vec3 aEnd; in float aSide; in vec4 aCol;
    uniform mat4 uVP; uniform vec3 uOff; uniform vec2 uView; uniform float uWide, uAlpha; out vec4 vCol;
    void main() {
      vec4 p = uVP * vec4(aPos + uOff, 1.0);
      if (aSide != 0.0) { // a line: moved sideways on screen, away from the way to its other end
        vec4 q = uVP * vec4(aEnd + uOff, 1.0);
        const float near = 0.05; // cut a line that goes behind the camera
        if (p.w < near && q.w > near) p = mix(q, p, (q.w - near) / (q.w - p.w));
        else if (q.w < near && p.w > near) q = mix(p, q, (p.w - near) / (p.w - q.w));
        vec2 d = (q.xy / q.w - p.xy / p.w) * uView;
        d = d / max(length(d), 1e-4);
        p.xy += vec2(-d.y, d.x) * aSide * uWide / uView * p.w;
      }
      gl_Position = p;
      vCol = vec4(aCol.rgb, aCol.a * uAlpha);
    }`;
  const fs = `#version 300 es
    precision mediump float; in vec4 vCol; out vec4 o; void main() { o = vCol; }`;
  const sh = (type, src) => { const x = gl.createShader(type); gl.shaderSource(x, src); gl.compileShader(x); return x; };
  areaProg = gl.createProgram();
  gl.attachShader(areaProg, sh(gl.VERTEX_SHADER, vs));
  gl.attachShader(areaProg, sh(gl.FRAGMENT_SHADER, fs));
  gl.linkProgram(areaProg);
  areaLoc = Object.fromEntries(['uVP', 'uOff', 'uView', 'uWide', 'uAlpha'].map(n => [n, gl.getUniformLocation(areaProg, n)]));
  areaLines = lineLayer();
  boxLines = lineLayer();
  routeEdge = lineLayer(5); routeLines = lineLayer(2.4); // white on black, to be seen on snow and at night
}
function lineLayer(wide = 2.4) {
  const l = { wide, vao: gl.createVertexArray(), buf: gl.createBuffer(), walls: 0, faint: 0, count: 0 };
  gl.bindVertexArray(l.vao);
  gl.bindBuffer(gl.ARRAY_BUFFER, l.buf);
  for (const [name, n, type, at] of [['aPos', 3, gl.FLOAT, 0], ['aEnd', 3, gl.FLOAT, 12], ['aSide', 1, gl.FLOAT, 24], ['aCol', 4, gl.UNSIGNED_BYTE, 28]]) {
    const a = gl.getAttribLocation(areaProg, name);
    gl.enableVertexAttribArray(a);
    gl.vertexAttribPointer(a, n, type, type !== gl.FLOAT, 32, at);
  }
  gl.bindVertexArray(null);
  return l;
}
/** Fills a layer: walls, then lines that also show faintly through hills, then lines that do not. */
function fillLines(l, walls, faint, rest) {
  const all = [...walls, ...faint, ...rest], buf = new ArrayBuffer(all.length * 32), f = new Float32Array(buf), u = new Uint8Array(buf);
  all.forEach((v, i) => { f.set(v.slice(0, 7), i * 8); u.set(v.slice(7), i * 32 + 28); });
  gl.bindBuffer(gl.ARRAY_BUFFER, l.buf);
  gl.bufferData(gl.ARRAY_BUFFER, buf, gl.STATIC_DRAW);
  l.walls = walls.length; l.faint = faint.length; l.count = all.length;
  redraw();
}
function line(into, a, b, col, alpha) {
  const p = side => into.push([...a, ...b, side, ...col, alpha]);
  const q = side => into.push([...b, ...a, -side, ...col, alpha]); // seen from this end, left is right
  p(1); p(-1); q(1); q(1); p(-1); q(-1);
}
/** The frame around one block, or none. */
function frameBlock(b) {
  if (!areaProg) setupAreas();
  const edges = [], g = 0.02;
  if (b) {
    const c = [0, 1].map(i => [b.x, b.y, b.z].map(v => v + (i ? 1 + g : -g)));
    for (let axis = 0; axis < 3; axis++) for (const u of [0, 1]) for (const w of [0, 1]) {
      const from = [0, 0, 0], to = [0, 0, 0], [i, j] = [0, 1, 2].filter(n => n !== axis);
      from[axis] = c[0][axis]; to[axis] = c[1][axis];
      from[i] = to[i] = c[u][i]; from[j] = to[j] = c[w][j];
      line(edges, from, to, [255, 255, 255], 255);
    }
  }
  fillLines(boxLines, [], edges, []);
}
/** The line from point to point while a distance is measured. */
function drawRoute(points) {
  if (!areaProg) setupAreas();
  for (const [layer, c] of [[routeEdge, 0], [routeLines, 255]]) {
    const lines = [];
    for (let i = 1; i < points.length; i++) line(lines, ...[points[i - 1], points[i]].map(p => [p.x + 0.5, p.y + 1.1, p.z + 0.5]), [c, c, c], 255);
    fillLines(layer, [], lines, []);
  }
}
function setAreas(list) {
  areas = list = list.filter(a => layers[a.kind] !== false);
  const walls = [], tops = [], feet = [];
  for (const a of list) {
    const col = [(a.rgb >> 16) & 255, (a.rgb >> 8) & 255, a.rgb & 255];
    a.points.forEach(([x0, z0], i) => {
      const [x1, z1] = a.points[(i + 1) % a.points.length];
      const wall = (x, y, z) => walls.push([x, y, z, 0, 0, 0, 0, ...col, isChosen(a) ? 100 : 40]);
      wall(x0, a.y0, z0); wall(x1, a.y0, z1); wall(x1, a.y1, z1); wall(x0, a.y0, z0); wall(x1, a.y1, z1); wall(x0, a.y1, z0);
      for (const [into, y, alpha] of [[tops, a.y1, 235], [feet, a.y0, 130]]) {
        line(into, [x0, y, z0], [x1, y, z1], col, alpha);
      }
    });
  }
  if (!areaProg) setupAreas();
  fillLines(areaLines, walls, tops, feet);
}
async function loadAreas() {
  const w = opened;
  try {
    const list = await (await fetch(`${base}api/markers/${encodeURIComponent(world)}`)).json();
    if (w === opened) gotAreas(list);
  } catch (e) { /* the server may be restarting */ }
}
function drawAreas() {
  if (!areaProg) return;
  gl.useProgram(areaProg);
  gl.uniformMatrix4fv(areaLoc.uVP, false, vp);
  gl.uniform3f(areaLoc.uOff, -cam.x, -cam.y, -cam.z);
  gl.disable(gl.CULL_FACE); // both sides of the wall
  gl.uniform2f(areaLoc.uView, canvas.width, canvas.height);
  for (const l of [areaLines, boxLines, routeEdge, routeLines]) {
    if (!l.count) continue;
    gl.uniform1f(areaLoc.uWide, l.wide * canvas.width / canvas.clientWidth);
    gl.bindVertexArray(l.vao);
    gl.disable(gl.DEPTH_TEST);
    gl.uniform1f(areaLoc.uAlpha, 0.6);
    gl.drawArrays(gl.TRIANGLES, l.walls, l.faint); // through hills
    gl.enable(gl.DEPTH_TEST);
    gl.uniform1f(areaLoc.uAlpha, 1);
    gl.drawArrays(gl.TRIANGLES, 0, l.count);
  }
  gl.enable(gl.CULL_FACE);
  gl.useProgram(prog);
}
setInterval(() => { if (world && !document.hidden) loadAreas(); }, 15000);

// ---- controls ----
// Mouse, trackpad, fingers and keys do what they do on Google Maps. What was grabbed stays under the pointer, zooming
// goes to the pointer, and a quick swipe keeps gliding for a moment.
const WHEEL = 0.0025, TRACKPAD = 0.0035, PINCH = 0.012; // how much of a zoom one pixel of scrolling is
const TURN = 0.008, TILT = 0.006;                       // radians for one pixel of dragging
const TWIST = 0.2;                                      // a pinch turns the map only after this much twist (radians)
const COAST = 280;                                      // ms in which a glide loses most of its speed
const calm = matchMedia('(prefers-reduced-motion: reduce)');

const pointers = new Map(); // id -> { x, y, x0, y0 }
let grip = null;     // the hold in progress: { mode: 'pan' | 'turn' | 'two' | 'tilt' | 'quick', ... }
let coast = null;    // the glide after letting go: speed per ms of x, z, yaw, pitch
let zooming = null;  // { to: distance, anchor, px, py }
let press = null;    // from the first finger or button down to the last up: { t, fingers, button, moved }
let lastTap = null, tapTimer = 0;
const held = () => grip !== null || coast !== null || zooming !== null;

/** The place on the ground under this point of the page, or null for the sky. */
function groundUnder(px, py) {
  const { eye, dir } = sight(px, py), step = Math.max(0.25, cam.dist / 200);
  let [x, y, z] = eye;
  for (let gone = 0; gone < cam.dist * 4; gone += step) {
    x += dir[0] * step; y += dir[1] * step; z += dir[2] * step;
    const g = groundAt(x, z);
    if (g !== null && y <= g) return { x, y, z };
  }
  return atHeight(px, py, cam.y);
}
function atHeight(px, py, y) {
  const { eye, dir } = sight(px, py);
  if (dir[1] > -0.06) return null; // near the horizon a pixel is a very long way
  const t = (y - eye[1]) / dir[1];
  return t > 0 ? { x: eye[0] + dir[0] * t, y, z: eye[2] + dir[2] * t } : null;
}
/** Moves the camera so that the place is under this point of the page again. */
function hold(anchor, px, py) {
  const at = anchor && atHeight(px, py, anchor.y);
  if (!at) return false;
  cam.x += anchor.x - at.x; cam.z += anchor.z - at.z;
  return true;
}
const clampDist = d => Math.min(MAX_DIST, Math.max(6, d));
/** Zooms smoothly, toward a point of the page if one is given. */
function zoomTo(f, px, py) {
  flight = null; coast = null;
  const same = zooming && zooming.px === px && zooming.py === py;
  zooming = { to: clampDist((zooming ? zooming.to : cam.dist) * f), px, py,
    anchor: following || px === undefined ? null : same ? zooming.anchor : groundUnder(px, py) };
  redraw();
}

function grab() {
  const p = [...pointers.values()];
  if (p.length === 1) grip = { mode: 'pan', anchor: groundUnder(p[0].x, p[0].y), track: [] };
  else if (p.length === 2) {
    const [a, b] = p, mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
    for (const q of p) { q.x0 = q.x; q.y0 = q.y; }
    grip = { mode: 'two', sure: false, anchor: following ? null : groundUnder(mx, my), d: Math.hypot(a.x - b.x, a.y - b.y), dist: cam.dist, angle: Math.atan2(b.y - a.y, b.x - a.x), twist: 0, turned: 0, my, track: [] };
  } else grip = null;
}
canvas.addEventListener('contextmenu', e => e.preventDefault());
canvas.addEventListener('pointerdown', e => {
  canvas.setPointerCapture(e.pointerId);
  coast = null; zooming = null;
  const x = e.offsetX, y = e.offsetY, now = performance.now();
  if (pointers.size === 0) press = { t: now, fingers: 1, button: e.button, moved: false };
  else press.fingers = pointers.size + 1;
  pointers.set(e.pointerId, { x, y, x0: x, y0: y });
  grab();
  if (pointers.size === 1) {
    if (e.button === 2 || e.ctrlKey || e.shiftKey) grip.mode = 'turn';
    // Tap, then press again and slide: zooms with one finger.
    else if (e.pointerType === 'touch' && lastTap && now - lastTap.t < 300 && Math.hypot(x - lastTap.x, y - lastTap.y) < 40) { grip.mode = 'quick'; clearTimeout(tapTimer); }
  }
});
canvas.addEventListener('pointermove', e => {
  const p = pointers.get(e.pointerId), x = e.offsetX, y = e.offsetY;
  if (!p) { if (e.pointerType === 'mouse') hover(x, y); return; }
  const tap = press;
  if (!tap.moved) {
    // A click may shake a little, a finger more.
    if (Math.hypot(x - p.x0, y - p.y0) < (e.pointerType === 'mouse' ? 4 : 9)) return;
    tap.moved = true;
    if (pointers.size === 1) p.x = x, p.y = y, grip.anchor = grip.mode === 'pan' ? groundUnder(x, y) : grip.anchor;
    canvas.classList.add('dragging');
  }
  const dx = x - p.x, dy = y - p.y;
  p.x = x; p.y = y;
  if (!grip) return;
  if (grip.mode === 'pan') { stopFollowing(); if (!hold(grip.anchor, x, y)) pan(dx, dy); }
  else if (grip.mode === 'turn') { cam.yaw -= dx * TURN; cam.pitch = clampPitch(cam.pitch + dy * TILT); }
  else if (grip.mode === 'quick') { const py = p.y0; cam.dist = clampDist(cam.dist * Math.exp(-dy * 0.008)); if (!following) hold(grip.anchor, p.x0, py); }
  else twoFingers();
  const now = performance.now();
  grip.track.push({ t: now, x: cam.x, z: cam.z, yaw: cam.yaw, pitch: cam.pitch });
  while (grip.track.length > 2 && now - grip.track[0].t > 100) grip.track.shift();
  moved();
});
function twoFingers() {
  const [a, b] = [...pointers.values()], d = Math.max(10, Math.hypot(a.x - b.x, a.y - b.y)), my = (a.y + b.y) / 2;
  if (!grip.sure) {
    // Both fingers up or down together is a tilt; anything else is a pinch, which also moves and turns the map.
    const [u, v] = [a, b].map(p => [p.x - p.x0, p.y - p.y0]);
    if (Math.max(Math.hypot(...u), Math.hypot(...v)) < 8) return;
    const upright = m => Math.abs(m[1]) > Math.abs(m[0]) * 1.5;
    const together = Math.abs(d - grip.d) < 14 && Math.abs(a.x - b.x) > Math.abs(a.y - b.y);
    if (together && upright(u) && (Math.abs(v[1]) < 3)) return; // the second finger's move has not come in yet
    if (together && upright(v) && (Math.abs(u[1]) < 3)) return;
    grip.sure = true;
    if (together && upright(u) && upright(v) && u[1] * v[1] > 0) grip.mode = 'tilt';
    grip.my = my;
  }
  if (grip.mode === 'tilt') {
    cam.pitch = clampPitch(cam.pitch + (my - grip.my) * TILT);
    grip.my = my;
    return;
  }
  cam.dist = clampDist(grip.dist * grip.d / d);
  const angle = Math.atan2(b.y - a.y, b.x - a.x);
  grip.twist += Math.atan2(Math.sin(angle - grip.angle), Math.cos(angle - grip.angle));
  grip.angle = angle;
  const turned = Math.sign(grip.twist) * Math.max(0, Math.abs(grip.twist) - TWIST);
  cam.yaw -= turned - grip.turned;
  grip.turned = turned;
  hold(grip.anchor, (a.x + b.x) / 2, my);
}
function released(e) {
  const p = pointers.get(e.pointerId);
  if (!p) return;
  pointers.delete(e.pointerId);
  const last = grip, tap = press, now = performance.now();
  grab(); // a finger that stays takes hold where it is
  if (pointers.size) return;
  canvas.classList.remove('dragging');
  if (e.type === 'pointercancel') return;
  if (!tap.moved) {
    if (now - tap.t < 500) tapped(p.x0, p.y0, tap, now);
    return;
  }
  // Let go while moving: glide on, slowing down.
  const from = last?.track[0], to = last?.track.at(-1);
  if (calm.matches || !from || tap.fingers > 1 || last.mode === 'quick' || now - to.t > 40 || to.t - from.t < 10) return;
  const v = {};
  for (const n of ['x', 'z', 'yaw', 'pitch']) v[n] = (to[n] - from[n]) / (to.t - from.t);
  const most = cam.dist * 0.006, speed = Math.hypot(v.x, v.z);
  if (speed > most) { v.x *= most / speed; v.z *= most / speed; }
  coast = v;
  redraw();
}
for (const type of ['pointerup', 'pointercancel']) canvas.addEventListener(type, released);
/** One tap chooses the block, two zoom in; two fingers or two right clicks zoom out. */
function tapped(x, y, tap, now) {
  clearTimeout(tapTimer);
  if (tap.fingers === 2) { lastTap = null; zoomTo(2, x, y); return; }
  if (lastTap && now - lastTap.t < 350 && lastTap.button === tap.button && Math.hypot(x - lastTap.x, y - lastTap.y) < 40) {
    lastTap = null;
    zoomTo(tap.button === 2 ? 2 : 0.5, x, y);
    return;
  }
  lastTap = { x, y, t: now, button: tap.button };
  if (tap.button === 0) tapTimer = setTimeout(() => openMark(x, y) || pick(x, y), 240); // unless a second tap makes it a zoom
}

let wheelKind = TRACKPAD, wheelAt = 0;
canvas.addEventListener('wheel', e => {
  e.preventDefault();
  let d = e.deltaMode === 1 ? e.deltaY * 33 : e.deltaMode === 2 ? e.deltaY * 400 : e.deltaY;
  // A wheel moves in steps, a trackpad in small uneven bits. Decided once for each run of scrolling.
  if (e.timeStamp - wheelAt > 200) wheelKind = e.deltaMode || (e.deltaX === 0 && (Math.abs(d) >= 80 || d % 4.000244140625 === 0)) ? WHEEL : TRACKPAD;
  wheelAt = e.timeStamp;
  d *= e.ctrlKey ? PINCH : wheelKind; // a pinch on a trackpad arrives as scrolling with Ctrl
  zoomTo(Math.exp(Math.max(-0.6, Math.min(0.6, d))), e.offsetX, e.offsetY);
}, { passive: false });
// Elsewhere on the page a pinch would enlarge the whole page.
addEventListener('wheel', e => { if (e.ctrlKey) e.preventDefault(); }, { passive: false });

const keysDown = new Set(); // arrow keys held, with Shift to turn; see the key handler in ui.js
addEventListener('keyup', e => keysDown.delete(e.key));
addEventListener('blur', () => keysDown.clear());

/**
 * The camera turns around a place on the ground. After a jump its height is eased to the ground there. After the map was
 * moved by hand, that place is found again along the line of sight instead, so nothing on the page moves by itself.
 */
let landing = true, wasHeld = false;
let landAt = null; // the place whose ground counts, when it is not in the middle of the page: { x, z, y if known }
function standOnGround() {
  if (held() || keysDown.size) { landing = false; landAt = null; wasHeld = true; }
  else if (flight || following) landing = true;
  else if (wasHeld) {
    wasHeld = false;
    const at = groundUnder(canvas.clientWidth / 2, canvas.clientHeight / 2), e = eyeOffset();
    const dist = at && Math.hypot(cam.x + e[0] - at.x, cam.y + e[1] - at.y, cam.z + e[2] - at.z);
    if (at && dist > 6 && dist < MAX_DIST) {
      stretch = Math.max(1, stretch * cam.dist / dist); // a nearer hill in the middle must not hide what is far away
      Object.assign(cam, at, { dist }); moved();
    }
  }
  if (landing) {
    const g = landAt?.y ?? groundAt((landAt ?? cam).x, (landAt ?? cam).z);
    if (g !== null && Math.abs(g - cam.y) > 0.05) { cam.y += (g - cam.y) * 0.15; needDraw = true; }
    else if (g !== null && !flight && !following) landing = false;
  }
  // Never inside a hill.
  const e = eyeOffset(), under = groundAt(cam.x + e[0], cam.z + e[2]);
  if (under !== null && cam.y + e[1] < under + 2) { cam.y = under + 2 - e[1]; needDraw = true; }
}

/** Zooming, gliding and held keys, one step for every picture. */
let steered = 0;
function steer(now) {
  const dt = Math.min(50, now - steered);
  steered = now;
  if (zooming) {
    const k = calm.matches ? 1 : 1 - Math.exp(-dt / 70), left = Math.log(zooming.to / cam.dist);
    cam.dist = Math.abs(left) < 0.002 ? zooming.to : cam.dist * Math.exp(left * k);
    hold(zooming.anchor, zooming.px, zooming.py);
    if (cam.dist === zooming.to) zooming = null;
    moved();
  }
  if (coast) {
    for (const n in coast) { cam[n] += coast[n] * dt; coast[n] *= Math.exp(-dt / COAST); }
    cam.pitch = clampPitch(cam.pitch);
    if (Math.hypot(coast.x, coast.z) < cam.dist * 0.00003 && Math.hypot(coast.yaw, coast.pitch) < 0.00003) coast = null;
    moved();
  }
  if (keysDown.size) {
    const on = k => keysDown.has(k) ? 1 : 0, h = on('ArrowRight') - on('ArrowLeft'), v = on('ArrowDown') - on('ArrowUp');
    if (keysDown.shift) { cam.yaw += h * dt * 0.0015; cam.pitch = clampPitch(cam.pitch - v * dt * 0.001); }
    else pan(-h * dt * 0.7, -v * dt * 0.7);
    moved();
  }
}

function pan(dx, dy) { stopFollowing(); shift(dx, dy); }
function shift(dx, dy) {
  const s = 2 * cam.dist * Math.tan(FOV / 2) / canvas.clientHeight;
  const rx = Math.cos(cam.yaw), rz = -Math.sin(cam.yaw);
  const fx = -Math.sin(cam.yaw), fz = -Math.cos(cam.yaw);
  const k = 1 / Math.max(0.35, Math.sin(cam.pitch));
  cam.x += -rx * dx * s + fx * dy * s * k;
  cam.z += -rz * dx * s + fz * dy * s * k;
}
function clampPitch(p) { return Math.min(Math.PI / 2 - 0.001, Math.max(0.12, p)); }

let hashTimer = 0;
function moved() {
  redraw();
  showView();
  schedule();
  clearTimeout(hashTimer);
  hashTimer = setTimeout(() => {
    const deg = r => Math.round(r * 180 / Math.PI);
    history.replaceState(null, '', `#${server === 'this' ? '' : server + '/'}${encodeURIComponent(world)}:${Math.round(cam.x)},${Math.round(cam.z)},${Math.round(cam.dist)},${deg(cam.yaw)},${deg(cam.pitch)}`);
  }, 400);
}

function openWorld(w, at) {
  for (const t of tiles.values()) { free(t.solid); free(t.clear); }
  tiles.clear();
  for (const f of farTiles.values()) free(f.solid);
  farTiles.clear();
  farInflight = 0;
  inflight = 0;
  changesSince = 0;
  world = w.name; opened++;
  setAreas([]);
  worldOpened();
  worker.postMessage({ type: 'world', world: { id: opened, name: world, base, dark: AIR[worlds.find(w => w.name === world)?.env]?.sky.map(v => Math.round(v * 255)) ?? [22, 22, 26] } });
  if (at) Object.assign(cam, at);
  else { cam.x = w.spawn[0] + 0.5; cam.y = w.spawn[1]; cam.z = w.spawn[2] + 0.5; }
  landing = true; landAt = null; stretch = 1;
  moved();
}

// ---- block pictures ----
let atlasTexture = null, atlasFaces = null, atlasPicture = null, biomeColours = {}, atlasSize = [16, 16], avg = null;

// One colour per picture (the average of its seen pixels), for the far view.
function averages(img) {
  const c = document.createElement('canvas');
  c.width = img.width; c.height = img.height;
  const g = c.getContext('2d', { willReadFrequently: true });
  g.drawImage(img, 0, 0);
  const px = g.getImageData(0, 0, img.width, img.height).data;
  const cols = img.width / 16, slots = cols * (img.height / 16);
  const out = new Uint8Array(slots * 3);
  for (let s = 0; s < slots; s++) {
    const x0 = (s % cols) * 16, y0 = Math.floor(s / cols) * 16;
    let r = 0, gg = 0, b = 0, n = 0;
    for (let y = 0; y < 16; y++) for (let x = 0; x < 16; x++) {
      const o = ((y0 + y) * img.width + x0 + x) * 4;
      if (px[o + 3] === 0) continue; // water is half see-through everywhere: count it too
      r += px[o]; gg += px[o + 1]; b += px[o + 2]; n++;
    }
    if (n) { out[s * 3] = r / n; out[s * 3 + 1] = gg / n; out[s * 3 + 2] = b / n; }
  }
  return out;
}

// The smaller copies of the pictures used further away. Made here rather than by the browser: colours only from the
// filled pixels (no dark rims), and gaps that do not grow, so sparse pictures like flower petals stay as thick
// as up close instead of fading out and blinking as the view moves.
function uploadSmaller(img) {
  const c = document.createElement('canvas');
  c.width = img.width; c.height = img.height;
  const x = c.getContext('2d', { willReadFrequently: true });
  x.drawImage(img, 0, 0);
  let w = img.width, h = img.height, px = x.getImageData(0, 0, w, h).data;
  for (let level = 1; level <= 4; level++) {
    const nw = w >> 1, nh = h >> 1, out = new Uint8Array(nw * nh * 4);
    for (let y = 0; y < nh; y++) for (let xx = 0; xx < nw; xx++) {
      let r = 0, g = 0, b = 0, a = 0;
      for (const [dx, dy] of [[0, 0], [1, 0], [0, 1], [1, 1]]) {
        const o = ((y * 2 + dy) * w + xx * 2 + dx) * 4, al = px[o + 3];
        r += px[o] * al; g += px[o + 1] * al; b += px[o + 2] * al; a += al;
      }
      const o = (y * nw + xx) * 4;
      if (a > 0) { out[o] = r / a; out[o + 1] = g / a; out[o + 2] = b / a; }
      out[o + 3] = Math.min(255, a / 4 * 2); // twice the average: a half-filled square counts as filled
    }
    gl.texImage2D(gl.TEXTURE_2D, level, gl.RGBA, nw, nh, 0, gl.RGBA, gl.UNSIGNED_BYTE, out);
    w = nw; h = nh; px = out;
  }
}

// The block pictures and biome colours, if the server has them; without them the map uses plain colours.
async function loadTextures(from) {
  const get = async url => {
    try {
      const r = await fetch(url);
      return r.ok ? r : null;
    } catch (e) { return null; }
  };
  const [atlasRes, biomesRes, shapesRes] = await Promise.all([get(from + 'api/atlas.json'), get(from + 'api/biomes.json'), get(from + 'api/blocks.json')]);
  const biomes = biomesRes ? await biomesRes.json() : {};
  const shapes = shapesRes ? await shapesRes.json() : null;
  const atlas = atlasRes ? await atlasRes.json() : null;
  if (!atlas) return { biomes };
  const img = new Image();
  img.src = from + 'api/atlas.png';
  try { await img.decode(); } catch { return { biomes }; }
  return { atlas, img, biomes, shapes };
}
function useTextures({ atlas, img, biomes, shapes }) {
  if (atlasTexture) gl.deleteTexture(atlasTexture);
  atlasFaces = atlasPicture = avg = null; biomeColours = {}; atlasSize = [16, 16];
  atlasTexture = gl.createTexture();
  gl.bindTexture(gl.TEXTURE_2D, atlasTexture);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, 1, 1, 0, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array([255, 255, 255, 255]));
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
  if (atlas) {
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img);
    uploadSmaller(img);
    // Sharp pixels up close; smaller copies far away so the ground does not shimmer.
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST_MIPMAP_LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAX_LEVEL, 4);
    atlasSize = atlas.size; atlasFaces = atlas.blocks; atlasPicture = img; biomeColours = biomes;
    avg = averages(img);
  }
  worker.postMessage({ type: 'meta', atlas, biomes, shapes, avg });
}

// ---- start ----
