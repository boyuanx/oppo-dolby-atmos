// From companion/ run node art/room.js | rsvg-convert -w 1680 -o res/drawable-nodpi/monitor_room.png
// node art/room.js --stereo | rsvg-convert -w 1680 -o res/drawable-nodpi/stereo_room.png
// node art/room.js --speaker | rsvg-convert -w 960 -o res/drawable-nodpi/stereo_speaker.png
const stereo = process.argv.includes('--stereo');
// Keep native label and hit regions in SpeakerMap in sync with these anchors.
const loc = [
  [0, 0],
  [135, 185],
  [210, 161],
  [285, 185],
  [210, 199],
  [29, 232],
  [391, 232],
  [89, 276],
  [331, 276],
  [131, 78],
  [289, 78],
  [70, 32],
  [350, 32],
];
let art = `<defs>
<linearGradient id="woodwall" x2="0" y2="1"><stop stop-color="#392517"/><stop offset=".35" stop-color="#231911"/><stop offset="1" stop-color="#100d0b"/></linearGradient>
<linearGradient id="plank" x2="0" y2="1"><stop stop-color="#342316"/><stop offset=".4" stop-color="#1c140e"/><stop offset="1" stop-color="#0f0d0a"/></linearGradient>
<radialGradient id="glow"><stop stop-color="#f4ae69" stop-opacity=".6"/><stop offset="1" stop-color="#e89546" stop-opacity="0"/></radialGradient>
<radialGradient id="driver"><stop stop-color="#090807"/><stop offset=".23" stop-color="#030302"/><stop offset=".32" stop-color="#573b25"/><stop offset=".73" stop-color="#100f0d"/><stop offset=".9" stop-color="#3f3227"/><stop offset="1" stop-color="#080707"/></radialGradient>
<linearGradient id="cab"><stop stop-color="#423325"/><stop offset=".16" stop-color="#251e18"/><stop offset=".9" stop-color="#080707"/><stop offset="1" stop-color="#3b2a1c"/></linearGradient>
<radialGradient id="shade"><stop offset=".5" stop-color="#000" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity=".55"/></radialGradient></defs>`;
const defs = art;
const project = (x, y, s) => [210 + s * x, 142 + s * y];
const path = (d, stroke, width = 1, alpha = 1, fill = 'none') =>
  (art +=
    '<path d="' +
    d +
    '" stroke="' +
    stroke +
    '" stroke-width="' +
    width +
    '" stroke-opacity="' +
    alpha +
    '" fill="' +
    fill +
    '" stroke-linejoin="round"/>');
const line = (a, b, color, w = 0.7, o = 1) => path('M' + a + ' L' + b, color, w, o);
const poly = (points, fill, edge = '#855833', width = 0.7, opacity = 1) =>
  path('M' + points.join(' L') + 'Z', edge, width, opacity, fill);
const rect = (x, y, w, h, fill, edge = 'none', r = 0, sw = 0.7) =>
  (art +=
    '<rect x="' +
    x +
    '" y="' +
    y +
    '" width="' +
    w +
    '" height="' +
    h +
    '" rx="' +
    r +
    '" fill="' +
    fill +
    '" stroke="' +
    edge +
    '" stroke-width="' +
    sw +
    '"/>');
const oval = (x, y, w, h, fill, stroke = 'none', sw = 0.7) =>
  (art +=
    '<ellipse cx="' +
    x +
    '" cy="' +
    y +
    '" rx="' +
    w +
    '" ry="' +
    h +
    '" fill="' +
    fill +
    '" stroke="' +
    stroke +
    '" stroke-width="' +
    sw +
    '"/>');
const plane = (x1, x2, y, s, t, fill, edge, w) =>
  poly([project(x1, y, s), project(x2, y, s), project(x2, y, t), project(x1, y, t)], fill, edge, w);
const side = (x, y1, y2, s, t, fill, edge, w) =>
  poly([project(x, y1, s), project(x, y2, s), project(x, y2, t), project(x, y1, t)], fill, edge, w);
const back = 0.45;
rect(0, 0, 420, 360, '#100e0c');
art += '<g opacity=".8">';
rect(97.5, 74.5, 225, 127.35, 'url(#woodwall)', '#b88151');
plane(-250, 250, -150, back, 1.05, '#14110f', '#805632');
plane(-250, 250, 133, back, 1.68, 'url(#plank)', '#b38150');
// Equal intervals in world depth give progressively closer cross seams.
for (let j = -15; j <= 15; j++) {
  const x = j * 16.6;
  line(project(x, 133, back), project(x, 133, 1.7), '#a96a36', 0.65, 0.53);
  for (let n = 0; n < 5; n++) {
    let s = 1 / (0.47 + n * 0.46 + ((j + 18) % 3) * 0.153);
    if (s > back && s < 1.7) line(project(x, 133, s), project(x + 16.6, 133, s), '#91603a', 0.7, 0.52);
  }
}
for (const d of [-1, 1]) {
  const wall = d * 250;
  side(wall, -150, 133, back, 0.89, '#201710', '#b57844');
  for (let y of [-139, -131, 63, 72, 122, 129])
    line(project(wall, y, back), project(wall, y, 0.89), '#b98759', y === -131 ? 1.4 : 0.7, 0.87);
  for (let j = 0; j < 5; j++) {
    const s = 1 / (2.19 - j * 0.226),
      t = 1 / (2.0 - j * 0.226);
    side(wall, -110, 47, s, t, '#0f0e0d', '#986337', 0.8);
    side(wall, 78, 114, s, t, '#15110f', '#805433', 0.6);
    for (let f = 1; f < 8; f++) {
      const depth = s + ((t - s) * f) / 8;
      line(project(wall, -106, depth), project(wall, 44, depth), '#50321c', 0.65, 0.9);
    }
  }
  for (let j = 0; j < 2; j++) {
    const a = d * (20 + j * 99),
      b = a + d * 88;
    for (let n = 0; n < 3; n++) {
      const s = 1 / (2.13 - n * 0.42),
        t = 1 / (1.76 - n * 0.42);
      plane(a, b, -150, s, t, '#090909', '#61432c', 0.75);
    }
  }
  for (const x of [14, 111, 216]) line(project(x * d, -150, back), project(x * d, -150, 1), '#b17c47', 0.8, 0.7);
  for (const s of [0.54, 0.688, 0.866]) {
    const [x, y] = project(216 * d, -150, s);
    oval(x, y, 38 * s, 20 * s, 'url(#glow)');
    oval(x, y, 7 * s, 2 * s, '#f9d5a3');
  }
  const x = d < 0 ? 104 : 277;
  rect(x, 103, 39, 66, '#100e0c', '#ad7543', 1);
  for (let j = 0; j < 11; j++) rect(x + 3 + j * 3.1, 106, 1.3, 60, '#654224');
  rect(x, 174, 39, 21, '#17110e', '#8e653d');
}
// Recessed studio window, secondary live room and two microphone stands.
rect(149, 102, 122, 52, '#0c0b0a', '#cb8a50', 1, 1.2);
rect(153, 106, 114, 44, '#1c1611', '#5d4129');
for (let i = 0; i < 29; i++) rect(155 + 3.85 * i, 107, 1.7, 33, '#352418');
for (let x of [174, 210, 246]) {
  oval(x, 112, 22, 13, 'url(#glow)');
  rect(x - 6, 107, 12, 1.5, '#dfaf73');
}
rect(154, 140, 112, 9, '#110f0d');
for (let x of [168, 249]) {
  line([x, 147], [x, 126], '#d29a61', 0.9);
  line([x - 6, 147], [x, 143], '#ba8651');
  line([x, 143], [x + 6, 147], '#ba8651');
  line([x - 5, 129], [x + 7, 124], '#e2a66a', 1);
  rect(x + 5, 123, 4, 2, '#efbf78');
}
for (let x of [197, 220]) line([x, 146], [x, 126], '#bb804b');
oval(209, 139, 9, 9, '#120e0b', '#c39157');
oval(209, 139, 7, 7, 'none', '#815435');
for (let x of [196, 220]) oval(x, 126, 8, 1.2, '#51361d', '#dc9b59');
for (let x of [202, 211]) rect(x, 128, 8, 5, '#17110c', '#ce965a', 1);
for (let x of [185, 235]) rect(x, 106, 1.5, 44, '#553a23');
for (let y of [80, 84, 199]) line([98, y], [322, y], '#bd8a58', 0.65, 0.67);
rect(0, 0, 420, 360, 'url(#shade)');
art += '</g>';
oval(210, 290, 74, stereo ? 24 : 26, '#100d0ad9', '#704927', 0.7);
oval(210, 290, 66, 22, 'none', '#b7834b', 0.8);
oval(210, 293, 42, 10, '#080706');
path('M200 280 L200 293 Q210 297 220 293 L220 280Z', '#9a704a', 1, 1, '#201913');
oval(210, 294, 21, 3, '#171410', '#aa8156');
path(
  'M180 268 Q180 251 194 249 Q204 247 203 240 H217 Q216 247 226 249 Q240 251 240 268Z',
  '#efc18b',
  1.25,
  1,
  '#463424',
);
path(
  'M198 231 C196 211 224 211 222 231 Q226 229 222 237 L220 237 Q218 246 210 246 Q202 246 200 237 L198 237 Q194 229 198 231Z',
  '#ffdbab',
  1.3,
  1,
  '#241b14',
);
path('M200 227 Q203 215 216 221 M198 249 Q210 256 222 249', '#b48556', 1);
for (const x of [175, 245]) rect(x - 5, 259, 10, 20, '#352419', '#c0976c', 4);
path(
  'M177 266 Q174 256 186 256 Q210 260 234 256 Q246 256 243 266 L239 281 Q238 286 229 286 H191 Q182 286 181 281Z',
  '#d6a46e',
  1.2,
  1,
  '#241c17',
);
path('M182 263 Q210 267 238 263 M185 280 Q210 283 235 280', '#825d3b', 0.8);
// Mirror one inward-facing monitor around the room centerline.
function monitor() {
  const brass = '#d39b62';
  oval(-7, 88, 50, 7, '#080605');
  poly(
    [
      [-42, 86],
      [-31, 78],
      [21, 78],
      [29, 84],
      [-26, 89],
    ],
    '#322319',
    '#99683e',
  );
  poly(
    [
      [-26, 89],
      [29, 84],
      [29, 87],
      [-26, 92],
    ],
    '#120f0c',
    '#ac7748',
  );
  poly(
    [
      [-42, 86],
      [-26, 89],
      [-26, 92],
      [-42, 89],
    ],
    '#1d1611',
  );
  rect(-15, 30, 17, 54, 'url(#cab)', '#8d6038', 1);
  line([-11, 39], [-11, 82], '#926339');
  line([-1, 38], [-1, 81], '#50341f');
  poly(
    [
      [-26, 33],
      [19, 29],
      [19, 35],
      [-26, 41],
    ],
    '#15100d',
    '#9a663b',
  );

  // Walnut cheek, chamfered baffle and recessed reflex port.
  poly(
    [
      [-45, -58],
      [-29, -69],
      [-29, 37],
      [-45, 26],
    ],
    'url(#cab)',
    brass,
    1,
  );
  for (let i = 1; i < 7; i++) line([-45 + 2 * i, -57 - 1.6 * i], [-45 + 2 * i, 25 + 1.6 * i], '#754622', 0.6, 0.55);
  path(
    'M-30 -66 Q-30 -70 -26 -70 L26 -66 Q30 -66 30 -62 V25 Q30 29 26 30 L-26 38 Q-30 38 -30 34Z',
    brass,
    1.2,
    1,
    '#241c16',
  );
  path(
    'M-27 -63 Q-27 -67 -23 -67 L23 -64 Q27 -64 27 -60 V23 Q27 27 23 28 L-23 34 Q-27 34 -27 30Z',
    '#805639',
    0.8,
    1,
    '#100e0c',
  );
  line([-18, 29], [17, 25], '#614127', 2.8);
  line([-18, 28], [17, 24], '#030302', 2);
  oval(-21, -60, 1.3, 1.3, '#ffcf92');
  oval(-21, -60, 6, 6, 'url(#glow)');

  // The woofer remains centered at the Canvas pulse origin.
  oval(0, -44, 16, 16, 'url(#cab)', '#8b633e');
  oval(0, -44, 12, 12, 'url(#driver)', brass, 1);
  oval(0, -44, 5, 5, '#67472b', brass);
  oval(0, -45, 3.7, 3.7, 'url(#glow)');
  oval(0, 0, 22, 24, '#241b14', brass, 1.2);
  oval(0, 0, 19, 21, 'url(#driver)', '#966640', 1);
  oval(0, 0, 14, 15.5, 'none', '#5b3d27', 0.7);
  oval(0, 0, 6, 6.5, '#0d0a08', '#a17047', 0.9);
  for (let i = 0; i < 8; i++) {
    const angle = ((i + 0.5) * Math.PI) / 4;
    oval(20.5 * Math.cos(angle), 22.5 * Math.sin(angle), 0.85, 0.85, '#bf8957');
  }
}

// Four 120 × 180 cells. StereoRoom mirrors the cabinet and fades in the
// center, cone and cabinet lighting independently around the woofer origin.
if (process.argv.includes('--speaker')) {
  art = defs + `<defs>
<radialGradient id="core"><stop stop-color="#fff3cc"/><stop offset=".6" stop-color="#ffbf65"/><stop offset="1" stop-color="#de731e"/></radialGradient>
<radialGradient id="cone"><stop stop-color="#ffcb78"/><stop offset=".39" stop-color="#bc5512"/><stop offset=".74" stop-color="#fe9d32"/><stop offset="1" stop-color="#72350d"/></radialGradient>
<radialGradient id="spill"><stop stop-color="#ffbc48" stop-opacity=".65"/><stop offset=".6" stop-color="#ff9024" stop-opacity=".45"/><stop offset="1" stop-color="#ff8123" stop-opacity="0"/></radialGradient>
</defs><g transform="translate(60 80)">`;
  monitor();
  art += '</g>';
  const light = (cell, r, fill, edge, width) =>
    oval(60 + cell * 120, 80, r, r * 1.09, fill, edge, width);
  light(1, 11, 'url(#spill)');
  light(1, 6, 'url(#core)', '#ffcb84', .6);
  art += '<g opacity=".92">';
  light(2, 16.6, 'url(#cone)', '#f59435', .9);
  art += '</g>';
  light(2, 14, 'none', '#592e16', .85);
  light(2, 8, '#48230c', '#f3ae56', 1);
  light(3, 35, 'url(#spill)');
  light(3, 21.2, 'none', '#ffa438', 3.2);
  light(3, 19, 'none', '#ffda84', 1.3);
  process.stdout.write('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 480 180">' + art + '</svg>');
  return;
}
if (!stereo)
  for (let k = 1; k < 13; k++) {
    const [x, y] = loc[k],
      high = k >= 9,
      center = k === 2,
      sub = k === 4;
    const w = high ? (k > 10 ? 37 : 30) : center ? 49 : sub ? 32 : k >= 7 ? 31 : k >= 5 ? 26 : 21;
    const h = high ? (k > 10 ? 21 : 17) : center ? 17 : sub ? 29 : k >= 7 ? 55 : k >= 5 ? 46 : 37;
    const s = k === 2 || sub ? 0 : x > 210 ? 1 : -1;
    const edge = '#be8852';
    art += '<g transform="translate(' + x + ' ' + y + ')">';
    if (sub) {
      oval(0, 10, 46, 3, '#080604');
      rect(-42, -10, 84, 20, '#17120e', edge, 2, 1);
      for (let u = -39; u <= 39; u += 2) line([u, -8], [u, 8], '#805635', 0.7);
      art += '</g>';
      continue;
    }
    if (high) {
      const rear = k > 10,
        scale = rear ? 1.12 : 0.92;
      art += '<g transform="scale(' + -s * scale + ' ' + scale + ')">';
      line([-6, -25], [-6, -6], '#b48554', 2.6);
      rect(-13, -25, 14, 2, '#c29666');
      art += '<g transform="rotate(' + (rear ? -33 : -27) + ')">';
      const d = rear ? 1 : -1;
      rect(-17, -13, 34, 26, '#1e1711', edge, 2, 1);
      rect(-17, rear ? -13 : -2, 34, 15, 'url(#cab)', edge, 1.8, 1);
      line([-16, d * 4], [16, d * 4], '#835932', 0.75);
      if (rear) {
        rect(-13, -11, 26, 11, '#120e0c', '#926439', 1);
        for (let j = -8; j <= -3; j += 2) line([-10, j], [1, j], edge, 0.7);
        for (const u of [5, 9]) oval(u, -5.5, 1.25, 1.25, u === 5 ? '#ab4232' : '#0b0806', edge);
        line([-15, 10], [15, 10], '#815b39', 0.65);
      } else {
        for (const u of [-9, 0, 9]) {
          const r = u ? 6.2 : 2.1;
          oval(u, 5.5, r, r * 0.76, 'url(#driver)', edge, 0.85);
          oval(u, 5.5, r * 0.33, r * 0.25, '#0a0806');
        }
      }
      art += '</g></g></g>';
      continue;
    }
    if (!center) {
      oval(0, h * 0.8, w * 0.95, 5, '#080706');
      rect(-w * 0.16, h * 0.48, w * 0.32, h * 0.32, '#0e0d0b', '#724924');
      rect(-w * 0.62, h * 0.8 - 2, w * 1.24, 3, '#1f1a15', '#a27245');
    }
    if (k === 7 || k === 8) {
      art += '<g transform="scale(' + -s + ' 1)">';
      const outline = [
        [-19, -26],
        [-3, -32],
        [20, -27],
        [20, 17],
        [6, 29],
        [-19, 22],
      ];
      poly(outline, '#19130e', edge, 1.2);
      poly(
        [
          [-19, -26],
          [-3, -32],
          [20, -27],
          [6, -21],
        ],
        '#43301f',
        edge,
      );
      poly(
        [
          [6, -21],
          [20, -27],
          [20, 17],
          [6, 29],
        ],
        '#302115',
        edge,
      );
      art += '<g transform="matrix(1 .23 0 1 -6 1)">';
      rect(-9, -19, 18, 39, '#100e0c', '#815837', 1);
      for (let y = -15; y < -7; y += 2) line([-6, y], [6, y], '#c49460', 0.8);
      rect(-6, 3, 12, 10, '#261e17', '#946a40', 1);
      for (const x of [-3, 3]) oval(x, 8, 1.6, 1.6, x < 0 ? '#b64431' : '#090807', edge);
      for (const x of [-7, 7]) for (const y of [-17, 18]) oval(x, y, 0.65, 0.65, edge);
      art += '</g></g></g>';
      continue;
    }
    // Local coordinates mirrored for the right speaker. Step 10% toward the vanishing point.
    const far = (u, v) => [0.9 * u + 0.1 * Math.abs(210 - x), 0.9 * v + 0.1 * (142 - y)];
    if (k === 5 || k === 6) {
      art += '<g transform="scale(' + -s + ' 1)">';
      // The inner baffle recedes towards the same vanishing point as the floor.
      const nearTop = [4, -18],
        nearBase = [4, 23],
        farTop = far(...nearTop),
        farBase = far(...nearBase);
      poly([[-17, -18], nearTop, nearBase, [-17, 23]], 'url(#cab)', edge, 1);
      poly([[-17, -18], far(-17, -18), farTop, nearTop], '#43301f', edge);
      poly([nearTop, farTop, farBase, nearBase], '#18120e', edge, 1);
      // Shear the driver rims with the baffle, increasing the slope towards its base.
      for (const [v, r] of [
        [-11, 3.6],
        [0, 7],
        [15, 7],
      ]) {
        const [u2, v2] = far(4, v);
        art +=
          '<g transform="matrix(.78 ' +
          (0.78 * (v2 - v)) / (u2 - 4) +
          ' 0 .95 ' +
          (4 + u2) / 2 +
          ' ' +
          (v + v2) / 2 +
          ')">';
        oval(0, 0, r, r, 'url(#driver)', edge, 0.85);
        oval(0, 0, r * 0.34, r * 0.34, '#080707', '#744f30', 0.5);
        art += '</g>';
      }
      art += '</g></g>';
      continue;
    }
    if (!center) {
      art += '<g transform="scale(' + -s + ' 1)">';
      const top = [w / 2, -h / 2],
        base = [w / 2, h / 2];
      poly([[-w / 2, -h / 2], far(-w / 2, -h / 2), far(...top), top], '#43301f', edge);
      poly([top, far(...top), far(...base), base], '#2a1d13', '#865b34');
      art += '</g>';
    }
    rect(-w / 2, -h / 2, w, h, 'url(#cab)', edge, 2.5, 1);
    const cone = (x, y, r) => {
      oval(x, y, r, r, 'url(#driver)', edge, 0.8);
      oval(x, y, r * 0.34, r * 0.34, '#080707', '#744f30', 0.5);
    };
    if (center) {
      cone(-w * 0.26, 0, h * 0.34);
      cone(w * 0.26, 0, h * 0.34);
      cone(0, 0, h * 0.15);
    } else {
      cone(0, -h * 0.32, w * 0.13);
      cone(0, -h * 0.04, w * 0.28);
      cone(0, h * 0.275, w * 0.29);
    }
    art += '</g>';
  }
process.stdout.write('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 420 360">' + art + '</svg>');
