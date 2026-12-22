// Moving the map by hand. Mouse, trackpad, fingers and keys do what they do on Google Maps. What was grabbed stays
// under the pointer, zooming goes to the pointer, and a quick swipe keeps gliding for a moment.
'use strict';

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
