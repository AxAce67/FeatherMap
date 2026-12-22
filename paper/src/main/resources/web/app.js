// The map page: camera, controls, tile loading and drawing with WebGL 2. Shapes are built in worker.js.
'use strict';

const S = 32;
const ja = (navigator.language || '').startsWith('ja');
const T = ja
  ? { top: '真上', tilt: '斜め', people: 'プレイヤー', nobody: 'だれもいません', loading: n => `読み込み中 ${n}`, nogl: 'このブラウザでは 3D の表示が使えません。' }
  : { top: 'Top', tilt: 'Tilt', people: 'Players', nobody: 'No one online', loading: n => `Loading ${n}`, nogl: 'This browser cannot show the 3D map (WebGL 2 is needed).' };
document.documentElement.lang = ja ? 'ja' : 'en';

const $ = id => document.getElementById(id);
const canvas = $('map');
const gl = canvas.getContext('webgl2', { alpha: false, antialias: true, powerPreference: 'high-performance' });
const touch = matchMedia('(pointer: coarse)').matches;
const SKY = [0.875, 0.906, 0.933];

// ---- camera ----
const cam = { x: 0, y: 64, z: 0, yaw: Math.PI * 0.75, pitch: 0.75, dist: 120 };
const FOV = 50 * Math.PI / 180;
const MAX_DIST = touch ? 400 : 600;
let worlds = [], world = null, savedPitch = 0.75;

// Near: full blocks. Beyond, out to the view's edge: the light far view.
// Full blocks are worth it only while a block is a few pixels or more on screen: the farther the camera, the smaller
// this circle, and from high up everything is the far view.
function nearRadius() {
  const eye = touch ? 250 : 280;
  return Math.min(touch ? 128 : 176, Math.sqrt(Math.max(0, eye * eye - cam.dist * cam.dist)));
}
function viewRadius() {
  return Math.min(touch ? 640 : 960, 192 + cam.dist * 2.5);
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
    out vec4 vCol; out float vFog; out vec2 vUV; flat out float vSlot;
    void main() {
      uint y = (aP.x >> 20u) | (((aP.y >> 22u) & 15u) << 12u);
      vec3 q = vec3(float(aP.x & 1023u) - 64.0, float(y), float((aP.x >> 10u) & 1023u) - 64.0);
      vec3 p = q / 16.0 + uOrigin;
      gl_Position = uVP * vec4(p, 1.0);
      vCol = aCol;
      uint slot = aP.y & 4095u;
      vSlot = slot == 4095u ? 65535.0 : float(slot);
      vUV = vec2(float((aP.y >> 12u) & 31u), float((aP.y >> 17u) & 31u));
      vFog = clamp((length(p.xz - uEye.xz) - uFog.x) / (uFog.y - uFog.x), 0.0, 1.0);
    }`;
  const fs = `#version 300 es
    precision highp float; // phones get the picture positions wrong with less (stripes, holes)
    in vec4 vCol; in float vFog; in vec2 vUV; flat in float vSlot;
    uniform vec3 uSky; uniform sampler2D uTex; uniform float uCut; uniform vec2 uAtlas; out vec4 o;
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
  for (const n of ['uVP', 'uOrigin', 'uEye', 'uFog', 'uSky', 'uAtlas', 'uTex', 'uCut']) loc[n] = gl.getUniformLocation(prog, n);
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
let inflight = 0;
const MAX_INFLIGHT = 6;
const key = (tx, tz) => tx + ',' + tz;

worker.onmessage = e => {
  const m = e.data;
  if (m.error) console.error('FeatherMap worker:', m.error);
  if (m.world !== world || m.type === 'error') return;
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
    f.state = 'ready'; f.base = m.base; f.yLo = m.yLo; f.yHi = m.yHi;
    redraw();
    return;
  }
  const t = tiles.get(key(m.tx, m.tz));
  if (!t) return;
  if (t.state === 'loading') inflight--;
  if (m.type === 'mesh') {
    // A bigger tile than the shared index list covers: grow it before any VAO uses it.
    quadIndices(Math.max(m.solid.byteLength, m.clear.byteLength) / 48);
    free(t.solid); free(t.clear);
    t.solid = upload(m.solid); t.clear = upload(m.clear); t.top = m.top; t.state = 'ready';
    t.base = m.base; t.yLo = m.yLo; t.yHi = m.yHi;
  } else if (m.type === 'empty') {
    free(t.solid); free(t.clear);
    t.solid = t.clear = null; t.state = 'empty';
  } else if (t.state !== 'ready') {
    // Busy server: try again soon. Anything else: a little later.
    t.state = 'failed'; t.retry = performance.now() + (m.busy ? 1500 : 5000);
  }
  schedule();
  redraw();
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
  }
  want.sort((a, b) => a[0] - b[0]);
  for (const [, tx, tz] of want) {
    if (inflight >= MAX_INFLIGHT) break;
    tiles.set(key(tx, tz), { tx, tz, state: 'loading' });
    worker.postMessage({ type: 'load', tx, tz });
    inflight++;
  }
  for (const [k, t] of tiles) {
    if (t.state === 'loading') continue;
    if (Math.hypot((t.tx + 0.5) * S - cam.x, (t.tz + 0.5) * S - cam.z) > r + 3 * S) {
      free(t.solid); free(t.clear);
      tiles.delete(k);
      worker.postMessage({ type: 'drop', tx: t.tx, tz: t.tz });
    }
  }
  $('status').textContent = inflight ? T.loading(inflight) : '';
}

function groundAt(x, z) {
  const t = tiles.get(key(Math.floor(x / S), Math.floor(z / S)));
  if (!t || !t.top) return null;
  const v = t.top[(Math.floor(z) - t.tz * S) * S + (Math.floor(x) - t.tx * S)];
  return v === -32768 ? null : v + 1;
}

// ---- drawing ----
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
  const g = groundAt(cam.x, cam.z);
  if (g !== null && Math.abs(g - cam.y) > 0.05) { cam.y += (g - cam.y) * 0.15; needDraw = true; }
  if (!needDraw) return;
  needDraw = false;
  const r = viewRadius();
  const eye = eyeOffset();
  const proj = perspective(FOV, canvas.width / canvas.height, Math.max(0.5, cam.dist * 0.02), r * 1.5 + cam.dist * 2);
  vp = mul(proj, lookAt(eye, [0, 1, 0]));
  gl.viewport(0, 0, canvas.width, canvas.height);
  gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  gl.useProgram(prog);
  gl.uniformMatrix4fv(loc.uVP, false, vp);
  gl.uniform3fv(loc.uEye, eye);
  gl.uniform2f(loc.uFog, r * 0.65, r);
  gl.uniform3fv(loc.uSky, SKY);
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
  $('pos').textContent = `${Math.floor(cam.x)}, ${Math.floor(cam.y)}, ${Math.floor(cam.z)}`;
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
      const w = world;
      const r = await (await fetch(`api/changes?world=${encodeURIComponent(w)}&since=${changesSince}`)).json();
      if (w === world) {
        if (changesSince) {
          for (const [tx, tz] of r.tiles) {
            const t = tiles.get(key(tx, tz));
            if (t && (t.state === 'ready' || t.state === 'empty')) worker.postMessage({ type: 'load', tx, tz });
            const f = farTiles.get(key(tx, tz));
            if (f && f.state === 'ready') { f.state = 'stale'; f.retry = 0; }
          }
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
let areaProg = null, areaLoc = null, areaVao = null, areaBuf = null, areaWalls = 0, areaCount = 0, areas = [];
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
  areaVao = gl.createVertexArray();
  areaBuf = gl.createBuffer();
  gl.bindVertexArray(areaVao);
  gl.bindBuffer(gl.ARRAY_BUFFER, areaBuf);
  for (const [name, n, type, at] of [['aPos', 3, gl.FLOAT, 0], ['aEnd', 3, gl.FLOAT, 12], ['aSide', 1, gl.FLOAT, 24], ['aCol', 4, gl.UNSIGNED_BYTE, 28]]) {
    const a = gl.getAttribLocation(areaProg, name);
    gl.enableVertexAttribArray(a);
    gl.vertexAttribPointer(a, n, type, type !== gl.FLOAT, 32, at);
  }
  gl.bindVertexArray(null);
}
function setAreas(list) {
  areas = list;
  const walls = [], tops = [], feet = [];
  for (const a of list) {
    const col = [(a.rgb >> 16) & 255, (a.rgb >> 8) & 255, a.rgb & 255];
    a.points.forEach(([x0, z0], i) => {
      const [x1, z1] = a.points[(i + 1) % a.points.length];
      const wall = (x, y, z) => walls.push([x, y, z, 0, 0, 0, 0, ...col, 40]);
      wall(x0, a.y0, z0); wall(x1, a.y0, z1); wall(x1, a.y1, z1); wall(x0, a.y0, z0); wall(x1, a.y1, z1); wall(x0, a.y1, z0);
      for (const [into, y, alpha] of [[tops, a.y1, 235], [feet, a.y0, 130]]) {
        const p = side => into.push([x0, y, z0, x1, y, z1, side, ...col, alpha]);
        const q = side => into.push([x1, y, z1, x0, y, z0, -side, ...col, alpha]); // seen from this end, left is right
        p(1); p(-1); q(1); q(1); p(-1); q(-1);
      }
    });
  }
  const all = [...walls, ...tops, ...feet];
  const buf = new ArrayBuffer(all.length * 32), f = new Float32Array(buf), u = new Uint8Array(buf);
  all.forEach((v, i) => { f.set(v.slice(0, 7), i * 8); u.set(v.slice(7), i * 32 + 28); });
  if (!areaProg) setupAreas();
  gl.bindBuffer(gl.ARRAY_BUFFER, areaBuf);
  gl.bufferData(gl.ARRAY_BUFFER, buf, gl.STATIC_DRAW);
  areaWalls = walls.length;
  areaCount = all.length;
  redraw();
}
async function loadAreas() {
  const w = world;
  try {
    const list = await (await fetch('api/markers/' + encodeURIComponent(w))).json();
    if (w === world) setAreas(list);
  } catch (e) { /* the server may be restarting */ }
}
function drawAreas() {
  if (!areaCount) return;
  gl.useProgram(areaProg);
  gl.uniformMatrix4fv(areaLoc.uVP, false, vp);
  gl.uniform3f(areaLoc.uOff, -cam.x, -cam.y, -cam.z);
  gl.disable(gl.CULL_FACE); // both sides of the wall
  gl.bindVertexArray(areaVao);
  gl.uniform2f(areaLoc.uView, canvas.width, canvas.height);
  gl.uniform1f(areaLoc.uWide, 2.4 * canvas.width / canvas.clientWidth);
  gl.disable(gl.DEPTH_TEST);
  gl.uniform1f(areaLoc.uAlpha, 0.6);
  gl.drawArrays(gl.TRIANGLES, areaWalls, (areaCount - areaWalls) / 2); // the top lines, through hills
  gl.enable(gl.DEPTH_TEST);
  gl.uniform1f(areaLoc.uAlpha, 1);
  gl.drawArrays(gl.TRIANGLES, 0, areaCount);
  gl.enable(gl.CULL_FACE);
  gl.useProgram(prog);
}
setInterval(() => { if (world && !document.hidden) loadAreas(); }, 15000);

// ---- players ----
let players = [];
const labels = new Map();
async function pollPlayers() {
  if (!document.hidden) {
    try {
      players = await (await fetch('api/players')).json();
      redraw();
      if (!$('list').hidden) showList();
    } catch (e) { /* the server may be restarting */ }
  }
  setTimeout(pollPlayers, 2000);
}
function placeLabels() {
  const seen = new Set();
  for (const p of players) {
    if (p.world !== world || !vp) continue;
    const x = p.x - cam.x, y = p.y + 2.2 - cam.y, z = p.z - cam.z;
    const cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12];
    const cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13];
    const cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
    if (cw <= 0) continue;
    let el = labels.get(p.uuid);
    if (!el) {
      el = document.createElement('div'); el.className = 'label';
      el.append(face(p), document.createElement('span'));
      $('labels').append(el); labels.set(p.uuid, el);
    }
    el.lastChild.textContent = p.name;
    el.style.left = ((cx / cw) * 0.5 + 0.5) * canvas.clientWidth + 'px';
    el.style.top = (0.5 - (cy / cw) * 0.5) * canvas.clientHeight + 'px';
    seen.add(p.uuid);
  }
  // Names of regions and claims near the middle of the view, when close enough to read them.
  if (vp && cam.dist < 300) {
    const near = areas.filter(ar => ar.label)
      .map(ar => {
        let x = 0, z = 0;
        for (const [px, pz] of ar.points) { x += px; z += pz; }
        x /= ar.points.length; z /= ar.points.length;
        return { ar, x, z, d: Math.hypot(x - cam.x, z - cam.z) };
      })
      .filter(o => o.d < cam.dist * 1.5).sort((p, q) => p.d - q.d).slice(0, 20);
    for (const { ar, x: wx, z: wz } of near) {
      const id = 'area:' + ar.kind + ':' + ar.label + ':' + wx + ':' + wz;
      const x = wx - cam.x, y = ar.y1 + 0.5 - cam.y, z = wz - cam.z;
      const cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12];
      const cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13];
      const cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
      if (cw <= 0) continue;
      let el = labels.get(id);
      if (!el) {
        el = document.createElement('div'); el.className = 'label area';
        el.style.setProperty('--c', '#' + ar.rgb.toString(16).padStart(6, '0'));
        el.textContent = ar.label;
        $('labels').append(el); labels.set(id, el);
      }
      el.style.left = ((cx / cw) * 0.5 + 0.5) * canvas.clientWidth + 'px';
      el.style.top = (0.5 - (cy / cw) * 0.5) * canvas.clientHeight + 'px';
      seen.add(id);
    }
  }
  for (const [id, el] of labels) if (!seen.has(id)) { el.remove(); labels.delete(id); }
}
// The player's face from the server; left out if the server has none.
function face(p) {
  const img = document.createElement('img');
  img.className = 'face'; img.alt = ''; img.src = 'api/head/' + p.uuid + '.png';
  img.onerror = () => img.remove();
  return img;
}
function showList() {
  const list = $('list');
  list.replaceChildren();
  const here = players.filter(p => p.world === world);
  if (!here.length) {
    const p = document.createElement('p'); p.textContent = T.nobody; list.append(p);
  }
  for (const p of here) {
    const b = document.createElement('button');
    b.type = 'button'; b.append(face(p), p.name);
    b.onclick = () => { cam.x = p.x; cam.z = p.z; cam.y = p.y; cam.dist = Math.min(cam.dist, 80); moved(); };
    list.append(b);
  }
}

// ---- controls ----
const pointers = new Map();
let gesture = null;
canvas.addEventListener('contextmenu', e => e.preventDefault());
canvas.addEventListener('pointerdown', e => {
  canvas.setPointerCapture(e.pointerId);
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY, rotate: e.button === 2 || e.ctrlKey || e.shiftKey });
  gesture = null;
});
canvas.addEventListener('pointerup', e => { pointers.delete(e.pointerId); gesture = null; });
canvas.addEventListener('pointercancel', e => { pointers.delete(e.pointerId); gesture = null; });
canvas.addEventListener('pointermove', e => {
  const p = pointers.get(e.pointerId);
  if (!p) return;
  const dx = e.clientX - p.x, dy = e.clientY - p.y;
  p.x = e.clientX; p.y = e.clientY;
  if (pointers.size === 1) {
    if (p.rotate) rotate(dx, dy);
    else pan(dx, dy);
  } else if (pointers.size === 2) {
    const [a, b] = [...pointers.values()];
    const now = { d: Math.hypot(a.x - b.x, a.y - b.y), ang: Math.atan2(b.y - a.y, b.x - a.x), my: (a.y + b.y) / 2 };
    if (gesture) {
      zoom(gesture.d / now.d);
      let da = now.ang - gesture.ang;
      if (da > Math.PI) da -= 2 * Math.PI;
      if (da < -Math.PI) da += 2 * Math.PI;
      cam.yaw -= da;
      cam.pitch = clampPitch(cam.pitch + (now.my - gesture.my) * 0.005);
    }
    gesture = now;
  }
  moved();
});
canvas.addEventListener('wheel', e => {
  e.preventDefault();
  zoom(Math.exp(e.deltaY * (e.deltaMode === 1 ? 0.05 : 0.0015)));
  moved();
}, { passive: false });

function pan(dx, dy) {
  const s = 2 * cam.dist * Math.tan(FOV / 2) / canvas.clientHeight;
  const rx = Math.cos(cam.yaw), rz = -Math.sin(cam.yaw);
  const fx = -Math.sin(cam.yaw), fz = -Math.cos(cam.yaw);
  const k = 1 / Math.max(0.35, Math.sin(cam.pitch));
  cam.x += -rx * dx * s + fx * dy * s * k;
  cam.z += -rz * dx * s + fz * dy * s * k;
}
function rotate(dx, dy) {
  cam.yaw -= dx * 0.006;
  cam.pitch = clampPitch(cam.pitch + dy * 0.006);
  topButton();
}
function zoom(f) { cam.dist = Math.min(MAX_DIST, Math.max(6, cam.dist * f)); }
function clampPitch(p) { return Math.min(Math.PI / 2 - 0.001, Math.max(0.12, p)); }

let hashTimer = 0;
function moved() {
  redraw();
  schedule();
  clearTimeout(hashTimer);
  hashTimer = setTimeout(() => {
    const deg = r => Math.round(r * 180 / Math.PI);
    history.replaceState(null, '', `#${encodeURIComponent(world)}:${Math.round(cam.x)},${Math.round(cam.z)},${Math.round(cam.dist)},${deg(cam.yaw)},${deg(cam.pitch)}`);
  }, 400);
}

function topButton() {
  const flat = cam.pitch > Math.PI / 2 - 0.01;
  $('top').textContent = flat ? T.tilt : T.top;
  $('top').setAttribute('aria-pressed', String(flat));
}
$('top').onclick = () => {
  if (cam.pitch > Math.PI / 2 - 0.01) { cam.pitch = savedPitch; }
  else { savedPitch = cam.pitch; cam.pitch = Math.PI / 2 - 0.001; }
  topButton();
  moved();
};
$('people').textContent = T.people;
$('people').onclick = () => {
  const list = $('list');
  list.hidden = !list.hidden;
  $('people').setAttribute('aria-pressed', String(!list.hidden));
  if (!list.hidden) showList();
};
$('world').onchange = () => {
  const w = worlds.find(w => w.name === $('world').value);
  openWorld(w, null);
};

function openWorld(w, at) {
  for (const t of tiles.values()) { free(t.solid); free(t.clear); }
  tiles.clear();
  for (const f of farTiles.values()) free(f.solid);
  farTiles.clear();
  farInflight = 0;
  inflight = 0;
  changesSince = 0;
  world = w.name;
  setAreas([]);
  loadAreas();
  worker.postMessage({ type: 'world', world });
  $('world').value = world;
  if (at) Object.assign(cam, at);
  else { cam.x = w.spawn[0] + 0.5; cam.y = w.spawn[1]; cam.z = w.spawn[2] + 0.5; }
  topButton();
  moved();
}

// ---- block pictures ----
let atlasTexture = null, atlasSize = [16, 16], avg = null;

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
async function loadTextures() {
  const get = async url => {
    try {
      const r = await fetch(url);
      return r.ok ? r : null;
    } catch (e) { return null; }
  };
  const [atlasRes, biomesRes, shapesRes] = await Promise.all([get('api/atlas.json'), get('api/biomes.json'), get('api/blocks.json')]);
  const biomes = biomesRes ? await biomesRes.json() : {};
  const shapes = shapesRes ? await shapesRes.json() : null;
  let atlas = atlasRes ? await atlasRes.json() : null;
  atlasTexture = gl.createTexture();
  gl.bindTexture(gl.TEXTURE_2D, atlasTexture);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, 1, 1, 0, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array([255, 255, 255, 255]));
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
  if (atlas) {
    const img = new Image();
    img.src = 'api/atlas.png';
    try {
      await img.decode();
      gl.bindTexture(gl.TEXTURE_2D, atlasTexture);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img);
      uploadSmaller(img);
      // Sharp pixels up close; smaller copies far away so the ground does not shimmer.
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST_MIPMAP_LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAX_LEVEL, 4);
      atlasSize = atlas.size;
      avg = averages(img);
    } catch (e) {
      atlas = null;
    }
  }
  worker.postMessage({ type: 'meta', atlas, biomes, shapes: atlas ? shapes : null, avg });
}

// ---- start ----
async function start() {
  if (!gl) { $('nogl').textContent = T.nogl; $('nogl').hidden = false; return; }
  setupGL();
  await loadTextures();
  worlds = await (await fetch('api/worlds')).json();
  for (const w of worlds) {
    const o = document.createElement('option');
    o.value = w.name; o.textContent = w.name;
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
start();
