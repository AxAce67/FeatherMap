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
const gl = canvas.getContext('webgl2', { antialias: true, powerPreference: 'high-performance' });
const touch = matchMedia('(pointer: coarse)').matches;
const SKY = [0.875, 0.906, 0.933];

// ---- camera ----
const cam = { x: 0, y: 64, z: 0, yaw: Math.PI * 0.75, pitch: 0.75, dist: 120 };
const FOV = 50 * Math.PI / 180;
const MAX_DIST = touch ? 400 : 600;
let worlds = [], world = null, savedPitch = 0.75;

function viewRadius() {
  return Math.min(touch ? 320 : 480, 96 + cam.dist * 1.2);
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
  const vs = `#version 300 es
    in vec3 aPos; in float aSlot; in vec2 aUV; in vec4 aCol;
    uniform mat4 uVP; uniform vec3 uOrigin; uniform vec3 uEye; uniform vec2 uFog;
    out vec4 vCol; out float vFog; out vec2 vUV; flat out float vSlot;
    void main() {
      vec3 p = aPos / 16.0 + uOrigin;
      gl_Position = uVP * vec4(p, 1.0);
      vCol = aCol;
      vSlot = aSlot;
      vUV = aUV;
      vFog = clamp((length(p.xz - uEye.xz) - uFog.x) / (uFog.y - uFog.x), 0.0, 1.0);
    }`;
  const fs = `#version 300 es
    precision mediump float;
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
        c = vec4(t.rgb * vCol.rgb, vCol.a < 0.98 ? vCol.a : t.a);
      }
      if (c.a < uCut) discard;
      o = vec4(mix(c.rgb, uSky, vFog), c.a);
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
  loc.aPos = gl.getAttribLocation(prog, 'aPos');
  loc.aUV = gl.getAttribLocation(prog, 'aUV');
  loc.aSlot = gl.getAttribLocation(prog, 'aSlot');
  loc.aCol = gl.getAttribLocation(prog, 'aCol');
  gl.enable(gl.DEPTH_TEST);
  gl.clearColor(SKY[0], SKY[1], SKY[2], 1);
}

function upload(part) {
  const count = part.i.byteLength / 4;
  if (count === 0) return null;
  const vao = gl.createVertexArray();
  gl.bindVertexArray(vao);
  const vb = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, vb);
  gl.bufferData(gl.ARRAY_BUFFER, part.v, gl.STATIC_DRAW);
  gl.enableVertexAttribArray(loc.aPos);
  gl.vertexAttribPointer(loc.aPos, 3, gl.SHORT, false, 16, 0);
  gl.enableVertexAttribArray(loc.aSlot);
  gl.vertexAttribPointer(loc.aSlot, 1, gl.UNSIGNED_SHORT, false, 16, 6);
  gl.enableVertexAttribArray(loc.aUV);
  gl.vertexAttribPointer(loc.aUV, 2, gl.UNSIGNED_BYTE, false, 16, 8);
  gl.enableVertexAttribArray(loc.aCol);
  gl.vertexAttribPointer(loc.aCol, 4, gl.UNSIGNED_BYTE, true, 16, 12);
  const ib = gl.createBuffer();
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib);
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, part.i, gl.STATIC_DRAW);
  gl.bindVertexArray(null);
  return { vao, vb, ib, count };
}
function free(part) {
  if (!part) return;
  gl.deleteVertexArray(part.vao); gl.deleteBuffer(part.vb); gl.deleteBuffer(part.ib);
}

// ---- tiles ----
const worker = new Worker('worker.js');
const tiles = new Map(); // "tx,tz" -> { tx, tz, state, solid, clear, top, retry }
let inflight = 0;
const MAX_INFLIGHT = 6;
const key = (tx, tz) => tx + ',' + tz;

worker.onmessage = e => {
  const m = e.data;
  if (m.error) console.error('SkyAtlas worker:', m.error);
  if (m.world !== world || m.type === 'error') return;
  const t = tiles.get(key(m.tx, m.tz));
  if (!t) return;
  if (t.state === 'loading') inflight--;
  if (m.type === 'mesh') {
    free(t.solid); free(t.clear);
    t.solid = upload(m.solid); t.clear = upload(m.clear); t.top = m.top; t.state = 'ready';
  } else if (m.type === 'empty') {
    t.state = 'empty';
  } else {
    t.state = 'failed'; t.retry = performance.now() + 5000;
  }
  schedule();
  redraw();
};

function schedule() {
  const r = viewRadius();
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
  const ready = [...tiles.values()].filter(t => t.state === 'ready');
  const draw = (t, part) => {
    gl.uniform3f(loc.uOrigin, t.tx * S - cam.x, -cam.y, t.tz * S - cam.z);
    gl.bindVertexArray(part.vao);
    gl.drawElements(gl.TRIANGLES, part.count, gl.UNSIGNED_INT, 0);
  };
  gl.disable(gl.BLEND);
  gl.depthMask(true);
  for (const t of ready) if (t.solid) draw(t, t.solid);
  // Water and glass last, far to near, so what is behind shows through.
  const ex = cam.x + eye[0], ez = cam.z + eye[2];
  const dist = t => Math.hypot((t.tx + 0.5) * S - ex, (t.tz + 0.5) * S - ez);
  gl.enable(gl.BLEND);
  gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
  gl.depthMask(false);
  gl.uniform1f(loc.uCut, 0.02);
  for (const t of ready.filter(t => t.clear).sort((a, b) => dist(b) - dist(a))) draw(t, t.clear);
  gl.depthMask(true);
  gl.bindVertexArray(null);
  placeLabels();
  if (DEBUG) {
    const avg = frameTimes.reduce((a, b) => a + b, 0) / Math.max(1, frameTimes.length);
    let tris = 0;
    for (const t of ready) tris += ((t.solid ? t.solid.count : 0) + (t.clear ? t.clear.count : 0)) / 3;
    $('debug').textContent = `${Math.round(1000 / avg)} fps · ${ready.length} tiles · ${(tris / 1e6).toFixed(2)}M tris`;
  }
  $('pos').textContent = `${Math.floor(cam.x)}, ${Math.floor(cam.y)}, ${Math.floor(cam.z)}`;
}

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
    if (!el) { el = document.createElement('div'); el.className = 'label'; $('labels').append(el); labels.set(p.uuid, el); }
    el.textContent = p.name;
    el.style.left = ((cx / cw) * 0.5 + 0.5) * canvas.clientWidth + 'px';
    el.style.top = (0.5 - (cy / cw) * 0.5) * canvas.clientHeight + 'px';
    seen.add(p.uuid);
  }
  for (const [id, el] of labels) if (!seen.has(id)) { el.remove(); labels.delete(id); }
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
    b.type = 'button'; b.textContent = p.name;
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
  inflight = 0;
  world = w.name;
  worker.postMessage({ type: 'world', world });
  $('world').value = world;
  if (at) Object.assign(cam, at);
  else { cam.x = w.spawn[0] + 0.5; cam.y = w.spawn[1]; cam.z = w.spawn[2] + 0.5; }
  topButton();
  moved();
}

// ---- block pictures ----
let atlasTexture = null, atlasSize = [16, 16];

// The block pictures and biome colours, if the server has them; without them the map uses plain colours.
async function loadTextures() {
  const get = async url => {
    try {
      const r = await fetch(url);
      return r.ok ? r : null;
    } catch (e) { return null; }
  };
  const [atlasRes, biomesRes] = await Promise.all([get('api/atlas.json'), get('api/biomes.json')]);
  const biomes = biomesRes ? await biomesRes.json() : {};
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
      gl.generateMipmap(gl.TEXTURE_2D);
      // Sharp pixels up close; smaller copies far away so the ground does not shimmer.
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST_MIPMAP_LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAX_LEVEL, 4);
      atlasSize = atlas.size;
    } catch (e) {
      atlas = null;
    }
  }
  worker.postMessage({ type: 'meta', atlas, biomes });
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
  setInterval(schedule, 1000);
}
start();
