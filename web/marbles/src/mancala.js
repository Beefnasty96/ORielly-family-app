// 3D Mancala board with a googly-eyed, mustachioed face that heckles you.
// The app (Kotlin) owns the game rules and shared state and calls window.applyState(state).
// Tapping one of your pits calls Android.submitMove('{"pit":N}').

import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';

// ---------- bridge to the app ----------
const bridge = {
  submitMove: (j) => window.Android ? window.Android.submitMove(j) : console.log('move', j),
  ready: () => { console.log('BRIDGE:ready'); if (window.Android) window.Android.ready(); },
  error: (m) => { console.error('BRIDGE:error ' + m); if (window.Android && window.Android.error) window.Android.error(String(m)); },
};
window.addEventListener('error', (e) => bridge.error((e.message || 'error') + ' @' + (e.lineno || '?')));

const params = new URLSearchParams(location.search);
const dark = params.get('dark') === '1';
document.body.classList.toggle('dark', dark);

// ---------- rules helpers (mirror of the app's) ----------
const pitsOf = (p) => (p === 0 ? [0, 1, 2, 3, 4, 5] : [7, 8, 9, 10, 11, 12]);
const storeOf = (p) => (p === 0 ? 6 : 13);
const opposite = (i) => 12 - i;

// ---------- renderer ----------
const canvas = document.getElementById('c');
let renderer;
try {
  renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
} catch (e) {
  bridge.error('3D graphics (WebGL) are not available: ' + e.message);
  throw e;
}
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
renderer.shadowMap.enabled = true;
renderer.shadowMap.type = THREE.PCFSoftShadowMap;
renderer.toneMapping = THREE.ACESFilmicToneMapping;

const scene = new THREE.Scene();
scene.background = new THREE.Color(dark ? 0x15161a : 0xf3eee9);
const pmrem = new THREE.PMREMGenerator(renderer);
scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;

const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 100);
camera.position.set(0, 10.8, 7.6);
const controls = new OrbitControls(camera, canvas);
controls.target.set(0, 0, -0.1);
controls.enablePan = false;
controls.enableDamping = true;
controls.minDistance = 7;
controls.maxDistance = 18;
controls.minPolarAngle = 0.15;
controls.maxPolarAngle = 1.05;
controls.minAzimuthAngle = -0.6;
controls.maxAzimuthAngle = 0.6;
controls.update();

scene.add(new THREE.HemisphereLight(0xffffff, 0x8a7a6a, 0.55));
const sun = new THREE.DirectionalLight(0xffffff, 1.7);
sun.position.set(-3, 10, 4);
sun.castShadow = true;
sun.shadow.mapSize.set(1024, 1024);
Object.assign(sun.shadow.camera, { left: -6, right: 6, top: 6, bottom: -6, near: 1, far: 30 });
scene.add(sun);

// ---------- board ----------
const BOARD_W = 3.3, BOARD_L = 8.2, BOARD_H = 0.5, TOP = BOARD_H / 2;
const COL_X = 0.78;
const ROW_Z = (r) => -2.5 + r;             // row 0 is far from you, row 5 is nearest
const STORE_Z = 3.45;

function woodTexture() {
  const c = document.createElement('canvas');
  c.width = 256; c.height = 512;
  const g = c.getContext('2d');
  g.fillStyle = '#b9824a';
  g.fillRect(0, 0, 256, 512);
  for (let i = 0; i < 60; i++) {
    g.strokeStyle = `rgba(${90 + (i * 37) % 40}, ${50 + (i * 13) % 25}, 20, ${0.08 + ((i * 7) % 10) / 100})`;
    g.lineWidth = 1 + (i % 4);
    g.beginPath();
    const x = (i * 53) % 256;
    g.moveTo(x, 0);
    for (let y = 0; y <= 512; y += 16) g.lineTo(x + Math.sin(y / 40 + i) * 6, y);
    g.stroke();
  }
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}
const woodMat = new THREE.MeshStandardMaterial({ map: woodTexture(), roughness: 0.55 });
const board = new THREE.Mesh(new RoundedBoxGeometry(BOARD_W, BOARD_H, BOARD_L, 6, 0.22), woodMat);
board.castShadow = true;
board.receiveShadow = true;
scene.add(board);

const ground = new THREE.Mesh(new THREE.PlaneGeometry(40, 40), new THREE.ShadowMaterial({ opacity: dark ? 0.4 : 0.2 }));
ground.rotation.x = -Math.PI / 2;
ground.position.y = -BOARD_H / 2;
ground.receiveShadow = true;
scene.add(ground);

const holeMat = new THREE.MeshStandardMaterial({ color: 0x5a3416, roughness: 0.9 });
const rimMat = () => new THREE.MeshStandardMaterial({ color: 0xd9a86c, roughness: 0.5, emissive: 0x000000 });

// Positions for every board index, filled in once we know which side is "me"
let me = 0;
const spots = []; // {x, z, store, rim, hit}
const pitGroup = new THREE.Group();
scene.add(pitGroup);

function buildPits() {
  scene.remove(pitGroup);
  pitGroup.clear();
  scene.add(pitGroup);
  spots.length = 0;
  const myPits = pitsOf(me), theirPits = pitsOf(1 - me);
  for (let i = 0; i < 14; i++) spots.push(null);
  myPits.forEach((idx, r) => { spots[idx] = { x: COL_X, z: ROW_Z(r), store: false }; });
  theirPits.forEach((idx, k) => { spots[idx] = { x: -COL_X, z: ROW_Z(5 - k), store: false }; });
  spots[storeOf(me)] = { x: 0, z: STORE_Z, store: true };
  spots[storeOf(1 - me)] = { x: 0, z: -STORE_Z, store: true };

  spots.forEach((s, idx) => {
    const g = new THREE.Group();
    g.position.set(s.x, TOP, s.z);
    const sx = s.store ? 2.5 : 1, sz = s.store ? 0.95 : 1;
    const hole = new THREE.Mesh(new THREE.CircleGeometry(0.4, 40), holeMat);
    hole.rotation.x = -Math.PI / 2;
    hole.scale.set(sx, sz, 1);
    hole.position.y = 0.004;
    hole.receiveShadow = true;
    g.add(hole);
    const rim = new THREE.Mesh(new THREE.TorusGeometry(0.42, 0.05, 10, 48), rimMat());
    rim.rotation.x = -Math.PI / 2;
    rim.scale.set(sx, sz, 1);
    rim.position.y = 0.01;
    g.add(rim);
    const hit = new THREE.Mesh(new THREE.CylinderGeometry(0.5, 0.5, 0.6, 16), new THREE.MeshBasicMaterial({ visible: false }));
    hit.scale.set(sx, 1, sz);
    hit.userData.idx = idx;
    g.add(hit);
    pitGroup.add(g);
    s.rim = rim;
    s.hit = hit;
    // count label
    const label = makeLabel();
    label.position.set(s.store ? 1.32 : s.x > 0 ? 0.66 : -0.66, 0.05, 0);
    g.add(label);
    s.label = label;
  });
}

function makeLabel() {
  const c = document.createElement('canvas');
  c.width = 64; c.height = 64;
  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  const sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: tex, depthTest: false, transparent: true }));
  sp.scale.set(0.42, 0.42, 1);
  sp.userData.canvas = c;
  sp.userData.value = -1;
  sp.renderOrder = 5;
  return sp;
}
function setLabel(sp, n) {
  if (sp.userData.value === n) return;
  sp.userData.value = n;
  const g = sp.userData.canvas.getContext('2d');
  g.clearRect(0, 0, 64, 64);
  g.fillStyle = 'rgba(40,22,8,0.75)';
  g.beginPath(); g.arc(32, 32, 28, 0, Math.PI * 2); g.fill();
  g.fillStyle = '#fff';
  g.font = 'bold 34px sans-serif';
  g.textAlign = 'center'; g.textBaseline = 'middle';
  g.fillText(String(n), 32, 34);
  sp.material.map.needsUpdate = true;
}

// ---------- stones ----------
const STONE_COLORS = [0x3f7fd9, 0xe4572e, 0x2e9e5b, 0xf2b705, 0x8e5bd0, 0x1fa6a6, 0xe85d9c, 0xf1f1f1];
const stoneGeo = new THREE.SphereGeometry(0.12, 20, 14);
const stoneMats = STONE_COLORS.map((c) => new THREE.MeshPhysicalMaterial({ color: c, roughness: 0.15, clearcoat: 1, clearcoatRoughness: 0.1 }));
const stones = [];
for (let i = 0; i < 48; i++) {
  const m = new THREE.Mesh(stoneGeo, stoneMats[(i * 5) % stoneMats.length]);
  m.scale.set(1, 0.62, 1);
  m.castShadow = true;
  m.rotation.y = i * 1.7;
  scene.add(m);
  stones.push(m);
}
const inPit = Array.from({ length: 14 }, () => []);

function slot(idx, k) {
  const s = spots[idx];
  const golden = 2.39996;
  if (s.store) {
    const layer = Math.floor(k / 14), j = k % 14;
    const t = Math.sqrt((j + 0.5) / 14);
    const a = j * golden + layer;
    return new THREE.Vector3(s.x + Math.cos(a) * t * 0.82, TOP + 0.08 + layer * 0.075, s.z + Math.sin(a) * t * 0.26);
  }
  const layer = Math.floor(k / 7), j = k % 7;
  const t = j === 0 ? 0 : Math.sqrt(j / 7);
  const a = j * golden + layer * 0.9;
  return new THREE.Vector3(s.x + Math.cos(a) * t * 0.27, TOP + 0.08 + layer * 0.075, s.z + Math.sin(a) * t * 0.27);
}

/** Make the stones match a board exactly, moving as few as possible. */
function snapTo(boardCounts) {
  const pool = [];
  for (let i = 0; i < 14; i++) while (inPit[i].length > boardCounts[i]) pool.push(inPit[i].pop());
  const unplaced = stones.filter((s) => !inPit.some((p) => p.includes(s)) && !pool.includes(s));
  pool.push(...unplaced);
  for (let i = 0; i < 14; i++) while (inPit[i].length < boardCounts[i] && pool.length) inPit[i].push(pool.pop());
  pool.forEach((m) => { m.visible = false; });
  for (let i = 0; i < 14; i++) inPit[i].forEach((m, k) => { m.visible = true; m.position.copy(slot(i, k)); });
  updateLabels();
}
function updateLabels() {
  spots.forEach((s, i) => s && s.label && setLabel(s.label, inPit[i].length));
}

// ---------- the face: googly eyes + mustache ----------
const face = new THREE.Group();
face.position.set(0, 0, -BOARD_L / 2 - 0.35);
scene.add(face);
// a wooden "head" behind the board for the face to live on
const head = new THREE.Mesh(new RoundedBoxGeometry(2.3, 1.7, 0.6, 6, 0.28), woodMat);
head.position.set(0, 0.6, -0.05);
head.castShadow = true;
head.receiveShadow = true;
face.add(head);
const eyes = [];
for (const side of [-1, 1]) {
  const eye = new THREE.Group();
  eye.position.set(side * 0.52, 1.0, 0.3);
  const white = new THREE.Mesh(new THREE.SphereGeometry(0.42, 32, 24), new THREE.MeshPhysicalMaterial({ color: 0xffffff, roughness: 0.2, clearcoat: 1 }));
  white.scale.set(1, 1, 0.55);
  white.castShadow = true;
  eye.add(white);
  const pupil = new THREE.Mesh(new THREE.SphereGeometry(0.19, 24, 16), new THREE.MeshStandardMaterial({ color: 0x111111, roughness: 0.3 }));
  pupil.scale.set(1, 1, 0.4);
  eye.add(pupil);
  const shine = new THREE.Mesh(new THREE.SphereGeometry(0.05, 10, 8), new THREE.MeshBasicMaterial({ color: 0xffffff }));
  pupil.add(shine);
  shine.position.set(0.06, 0.07, 0.17);
  face.add(eye);
  eyes.push({ eye, white, pupil, off: new THREE.Vector2(), vel: new THREE.Vector2() });
}
// handlebar mustache with curled tips
const stache = new THREE.Group();
const hairMat = new THREE.MeshStandardMaterial({ color: 0x2b1a10, roughness: 0.6 });
const half = [
  [0, 0.02], [0.18, 0.06], [0.38, 0.02], [0.58, -0.04], [0.76, 0.0], [0.88, 0.12], [0.86, 0.26], [0.74, 0.3], [0.68, 0.2],
];
for (const side of [-1, 1]) {
  const curve = new THREE.CatmullRomCurve3(half.map(([x, y]) => new THREE.Vector3(side * x, y, 0)));
  const tube = new THREE.Mesh(new THREE.TubeGeometry(curve, 48, 0.075, 10, false), hairMat);
  tube.castShadow = true;
  stache.add(tube);
  const bulk = new THREE.Mesh(new THREE.SphereGeometry(0.16, 16, 12), hairMat);
  bulk.scale.set(1.6, 0.75, 0.6);
  bulk.position.set(side * 0.2, 0.02, 0);
  stache.add(bulk);
}
stache.position.set(0, 0.42, 0.33);
stache.rotation.x = -0.1;
face.add(stache);

let lookTarget = new THREE.Vector3(0, 0, 3);
let blinkUntil = 0, nextBlink = performance.now() + 2500;
const tmp = new THREE.Vector3();
function updateFace(now, dt) {
  // googly pupils: spring toward where it's looking, with a wobble
  for (const e of eyes) {
    e.eye.getWorldPosition(tmp);
    const dir = lookTarget.clone().sub(tmp);
    const want = new THREE.Vector2(THREE.MathUtils.clamp(dir.x * 0.09, -0.2, 0.2), THREE.MathUtils.clamp(-dir.y * 0.05 + 0.02 - dir.z * 0.01, -0.2, 0.2));
    const k = 60, damp = 4;
    e.vel.x += ((want.x - e.off.x) * k - e.vel.x * damp) * dt;
    e.vel.y += ((want.y - e.off.y) * k - e.vel.y * damp - 9 * dt * 0) * dt;
    e.off.x += e.vel.x * dt;
    e.off.y += e.vel.y * dt;
    const len = e.off.length();
    if (len > 0.22) e.off.multiplyScalar(0.22 / len);
    e.pupil.position.set(e.off.x, -e.off.y, 0.2);
  }
  if (now > nextBlink) { blinkUntil = now + 130; nextBlink = now + 2500 + Math.random() * 4000; }
  const blink = now < blinkUntil ? 0.12 : 1;
  eyes.forEach((e) => { e.eye.scale.y += (blink - e.eye.scale.y) * Math.min(1, dt * 30); });
}
function jiggle(strength) {
  eyes.forEach((e) => { e.vel.x += (Math.random() - 0.5) * strength; e.vel.y += (Math.random() - 0.5) * strength; });
}

// ---------- speech bubble ----------
const bubble = document.getElementById('bubble');
let bubbleUntil = 0;
function say(text, ms = 2600) {
  bubble.textContent = text;
  bubble.classList.add('on');
  bubbleUntil = performance.now() + ms;
  jiggle(6);
}
function placeBubble(now) {
  if (now > bubbleUntil) bubble.classList.remove('on');
  face.getWorldPosition(tmp);
  tmp.y += 1.9;
  tmp.project(camera);
  bubble.style.left = ((tmp.x + 1) / 2) * canvas.clientWidth + 'px';
  bubble.style.top = ((1 - tmp.y) / 2) * canvas.clientHeight + 'px';
}
const pick = (a) => a[Math.floor(Math.random() * a.length)];
const LINES = {
  myCapture: (n) => [`Yoink! +${n}`, 'Om nom nom', 'Mine now!', `Stole ${n}. Smooth.`, 'Daylight robbery!'],
  theirCapture: (who, n) => [`${who} stole ${n}. Rude.`, 'Ouch!', 'My stones!!', `${who} has no mercy`, 'Call the police'],
  myExtra: ['Again! Again!', 'Bonus round!', 'Go again, show-off'],
  theirExtra: (who) => [`${who} goes again?!`, 'Unbelievable.', 'Not fair...'],
  newGame: ['Let\'s gooo', 'Fresh stones!', 'May the best mustache win'],
  win: ['CHAMPION!', 'Victory tastes like stones', 'Bow down'],
  lose: (who) => ['I demand a rematch', `${who} wins... this time`, 'I wasn\'t even trying'],
  tie: ['A tie?! Everyone loses', 'Boring. Rematch.'],
  idle: ['Any day now...', '*yawn*', 'Tick tock', 'Thinking hard, or hardly thinking?', 'Tap a pit, any pit'],
  wait: (who) => [`Waiting on ${who}...`, `${who} is thinking`, 'Hmmm...'],
};

// ---------- state + animation ----------
let state = null;
let seenMoves = -1;
let animating = false;
let awaiting = false; // tapped a pit, waiting for the app to confirm the move
let lastInteract = performance.now();
const hud = document.getElementById('hud');

function myTurn() { return state && !state.over && state.turn === me && !animating && !awaiting; }

function updateHighlights() {
  const myPits = pitsOf(me);
  spots.forEach((s, i) => {
    if (!s || s.store) return;
    const glow = myTurn() && myPits.includes(i) && inPit[i].length > 0;
    s.rim.material.emissive.setHex(glow ? 0x3a73ff : (state && i === state.lastPit ? 0x664400 : 0x000000));
    s.rim.material.emissiveIntensity = glow ? 0.9 : 0.6;
  });
  if (!state) hud.textContent = '';
  else if (animating) hud.textContent = '';
  else if (state.over) hud.textContent = 'Game over';
  else if (myTurn()) hud.textContent = 'Tap one of your glowing pits';
  else hud.textContent = '';
}

window.applyState = function (st) {
  const prev = state;
  const sideChanged = !prev || prev.me !== st.me;
  state = st;
  awaiting = false;
  if (st.me !== me || sideChanged) { me = st.me; buildPits(); }
  if (sideChanged) {
    snapTo(st.board);
    seenMoves = st.moves;
    updateHighlights();
    return;
  }
  if (animating) { seenMoves = st.moves; return; } // the running animation ends on the newest board
  if (st.moves === seenMoves + 1 && prev && st.fromPit != null && st.fromPit >= 0 && prev.board[st.fromPit] > 0) {
    seenMoves = st.moves;
    animateMove(prev.board, st);
  } else {
    if (st.moves !== seenMoves) react(st, prev, false);
    seenMoves = st.moves;
    snapTo(st.board);
  }
  updateHighlights();
};

function react(st, prev, quiet) {
  if (quiet) return;
  const them = st.names && st.names.them || 'They';
  if (st.moves === 0 && st.lastNote === 'new') { say(pick(LINES.newGame)); return; }
  if (st.over) {
    if (st.winner === 'tie') say(pick(LINES.tie), 4000);
    else if (st.winner === st.meId) say(pick(LINES.win), 4000);
    else say(pick(LINES.lose(them)), 4000);
    return;
  }
  const mine = st.lastBy === st.meId;
  if (st.lastNote && st.lastNote.startsWith('capture')) {
    const n = st.lastNote.split(':')[1];
    say(pick(mine ? LINES.myCapture(n) : LINES.theirCapture(them, n)));
  } else if (st.lastNote === 'extra') {
    say(pick(mine ? LINES.myExtra : LINES.theirExtra(them)));
  } else if (!mine && Math.random() < 0.25) {
    say('Your turn!');
  }
}

const hops = [];
function animateMove(before, st) {
  animating = true;
  updateHighlights();
  const player = st.players.indexOf(st.lastBy);
  const from = st.fromPit;
  // Make sure the starting picture matches the board before the move
  snapTo(before);
  const seq = [];
  let n = before[from], i = from;
  while (n > 0) { i = (i + 1) % 14; if (i === storeOf(1 - player)) continue; seq.push(i); n--; }
  const per = Math.max(110, 260 - seq.length * 8);
  const moving = inPit[from].splice(0, inPit[from].length);
  updateLabels();
  let t = performance.now() + 150;
  lookTarget = new THREE.Vector3(spots[from].x, TOP, spots[from].z);
  seq.forEach((dest, k) => {
    const m = moving[k];
    hops.push({ m, start: t + k * per, dur: per * 1.35, from: m.position.clone(), dest, onLand: () => {
      inPit[dest].push(m);
      lookTarget = new THREE.Vector3(spots[dest].x, TOP, spots[dest].z);
      jiggle(1.5);
      updateLabels();
    } });
  });
  let end = t + seq.length * per + per * 1.4;
  // capture: stones from the last pit and the one across fly into the store
  const last = seq[seq.length - 1];
  if (st.lastNote && st.lastNote.startsWith('capture')) {
    const store = storeOf(player);
    const delay = end + 250;
    hops.push({ start: delay, dur: 1, special: () => {
      const grab = [...inPit[opposite(last)].splice(0), ...inPit[last].splice(0)];
      updateLabels();
      grab.forEach((m, k) => hops.push({ m, start: performance.now() + k * 70, dur: 520, from: m.position.clone(), dest: store, onLand: () => { inPit[store].push(m); updateLabels(); jiggle(2); } }));
    } });
    end = delay + 600 + 70 * 15;
  }
  hops.push({ start: end + 150, dur: 1, special: () => {
    animating = false;
    snapTo(state.board); // the newest state, in case another move arrived meanwhile
    lookTarget = new THREE.Vector3(0, 0, 3);
    react(st, null, false);
    updateHighlights();
  } });
}

function runHops(now) {
  for (let k = hops.length - 1; k >= 0; k--) {
    const h = hops[k];
    if (now < h.start) continue;
    if (h.special) { hops.splice(k, 1); h.special(); continue; }
    if (!h.to) h.to = slot(h.dest, inPit[h.dest].length);
    const u = Math.min(1, (now - h.start) / h.dur);
    const e = u < 0.5 ? 2 * u * u : 1 - Math.pow(-2 * u + 2, 2) / 2;
    h.m.position.lerpVectors(h.from, h.to, e);
    h.m.position.y += Math.sin(u * Math.PI) * 0.9;
    if (u >= 1) {
      h.m.position.copy(slot(h.dest, inPit[h.dest].length));
      hops.splice(k, 1);
      h.onLand && h.onLand();
    }
  }
}

// ---------- tapping ----------
const ray = new THREE.Raycaster();
let down = null;
canvas.addEventListener('pointerdown', (e) => { down = { x: e.clientX, y: e.clientY, t: performance.now() }; lastInteract = performance.now(); });
canvas.addEventListener('pointerup', (e) => {
  if (!down) return;
  const moved = Math.hypot(e.clientX - down.x, e.clientY - down.y);
  const quick = performance.now() - down.t < 450;
  down = null;
  if (moved > 12 || !quick) return;
  const rect = canvas.getBoundingClientRect();
  const p = new THREE.Vector2(((e.clientX - rect.left) / rect.width) * 2 - 1, -((e.clientY - rect.top) / rect.height) * 2 + 1);
  ray.setFromCamera(p, camera);
  const hits = ray.intersectObjects(spots.filter(Boolean).map((s) => s.hit), false);
  if (!hits.length) {
    // poke the face
    if (ray.intersectObject(face, true).length) { say(pick(['Hey!', 'Ow, my eye', 'Do you mind?', 'Boop'])); jiggle(10); }
    return;
  }
  const idx = hits[0].object.userData.idx;
  if (!myTurn()) {
    if (state && !state.over) say(pick(LINES.wait(state.names && state.names.them || 'them')), 1500);
    return;
  }
  if (!pitsOf(me).includes(idx)) { say(pick(['Not your side!', 'Nice try', 'Those are theirs']), 1500); return; }
  if (inPit[idx].length === 0) { say('That one\'s empty', 1400); return; }
  awaiting = true; // block double taps until the app sends the new state
  updateHighlights();
  bridge.submitMove(JSON.stringify({ pit: idx }));
  setTimeout(() => { if (awaiting) { awaiting = false; updateHighlights(); } }, 5000);
});

// ---------- loop ----------
function resize() {
  if (!canvas.clientHeight && window.innerHeight) canvas.style.height = window.innerHeight + 'px';
  if (!canvas.clientWidth && window.innerWidth) canvas.style.width = window.innerWidth + 'px';
  const w = canvas.clientWidth || window.innerWidth, h = canvas.clientHeight || window.innerHeight;
  if (!w || !h) return;
  renderer.setSize(w, h, false);
  camera.aspect = w / h;
  // keep the whole board in view on narrow screens
  camera.fov = w / h < 0.75 ? 44 : 36;
  camera.updateProjectionMatrix();
}
window.addEventListener('resize', resize);
if (window.ResizeObserver) new ResizeObserver(resize).observe(canvas);
resize();

let lastSize = '', lastTick = 0, lastNow = performance.now();
function tick(now) {
  lastTick = performance.now();
  const size = canvas.clientWidth + 'x' + canvas.clientHeight;
  if (size !== lastSize) { lastSize = size; resize(); }
  const dt = Math.min(0.05, Math.max(0, (now - lastNow) / 1000));
  lastNow = now;
  runHops(now);
  updateFace(now, dt);
  placeBubble(now);
  if (myTurn() && now - lastInteract > 25000 && now > bubbleUntil) { say(pick(LINES.idle)); lastInteract = now; }
  controls.update();
  renderer.render(scene, camera);
}
function frame(now) { tick(now); requestAnimationFrame(frame); }
requestAnimationFrame(frame);
setInterval(() => { if (performance.now() - lastTick > 120) tick(performance.now()); }, 33);

window.__mancala = { tapPit: (idx) => { const s = spots[idx]; const v = new THREE.Vector3(s.x, TOP, s.z).project(camera);
    const r = canvas.getBoundingClientRect(); return [r.left + (v.x + 1) / 2 * r.width, r.top + (1 - v.y) / 2 * r.height]; }, snapTo, inPit: () => inPit.map((p) => p.length), animating: () => animating, say };
bridge.ready();
