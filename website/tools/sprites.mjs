// Draws the site's pixel art as SVG files in ../img. Edit a sprite below, then run: node tools/sprites.mjs
// Each sprite is a small pixel canvas; the SVG keeps one path per colour, so files stay a few KB.
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const OUT = join(dirname(fileURLToPath(import.meta.url)), '..', 'img');

// Brand colours (MACP logo: amber gold over deep violet). Same values as the tokens in css/site.css.
const C = {
  k: '#221A3D', // ink
  n: '#1A1430', // night (screen glass)
  s: '#2E2550', // screen shade
  v: '#4B3D7E', // violet
  m: '#6E5FA8', // violet light
  l: '#BDB2E3', // lavender
  p: '#E9E4F7', // lavender pale
  g: '#F2B630', // gold
  y: '#FFD966', // gold light
  o: '#C98A12', // gold dark
  w: '#FFFCF4', // paper
};

function canvas(w, h, bg) {
  const px = Array.from({ length: h }, () => Array(w).fill(bg ?? null));
  const set = (x, y, c) => {
    x = Math.round(x); y = Math.round(y);
    if (x >= 0 && y >= 0 && x < w && y < h) px[y][x] = c;
  };
  const cv = {
    w, h, px, set,
    rect(x, y, rw, rh, c) { for (let j = 0; j < rh; j++) for (let i = 0; i < rw; i++) set(x + i, y + j, c); },
    // A rectangle with its four corner pixels left out.
    rrect(x, y, rw, rh, c) {
      cv.rect(x, y, rw, rh, c);
      for (const [cx, cy] of [[x, y], [x + rw - 1, y], [x, y + rh - 1], [x + rw - 1, y + rh - 1]]) set(cx, cy, bg ?? null);
    },
    line(x0, y0, x1, y1, c) {
      const dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
      let e = dx + dy;
      for (;;) {
        set(x0, y0, c);
        if (x0 === x1 && y0 === y1) break;
        const e2 = 2 * e;
        if (e2 >= dy) { e += dy; x0 += sx; }
        if (e2 <= dx) { e += dx; y0 += sy; }
      }
    },
    disc(cx, cy, r, c) {
      for (let y = -r; y <= r; y++) for (let x = -r; x <= r; x++) if (x * x + y * y <= r * r + r) set(cx + x, cy + y, c);
    },
    // Quadratic curve; `drop` paints a second colour one pixel below each point (a frond's underside).
    curve(x0, y0, qx, qy, x1, y1, c, drop) {
      for (let i = 0; i <= 48; i++) {
        const t = i / 48, a = (1 - t) * (1 - t), b = 2 * (1 - t) * t, d = t * t;
        const x = a * x0 + b * qx + d * x1, y = a * y0 + b * qy + d * y1;
        if (drop && i % 3 === 0 && i > 6) set(x, y + 1, drop);
        set(x, y, c);
      }
    },
    // Stamp rows of colour letters; '.' is transparent.
    art(x, y, rows) { rows.forEach((row, j) => [...row].forEach((ch, i) => { if (ch !== '.') set(x + i, y + j, ch); })); },
  };
  return cv;
}

function toSvg(cv, label) {
  const paths = {};
  cv.px.forEach((row, y) => {
    for (let x = 0; x < cv.w;) {
      const c = row[x];
      if (!c) { x++; continue; }
      let e = x;
      while (e < cv.w && row[e] === c) e++;
      paths[c] = (paths[c] ?? '') + `M${x} ${y}h${e - x}v1h-${e - x}z`;
      x = e;
    }
  });
  const body = Object.entries(paths).map(([c, d]) => `<path fill="${C[c]}" d="${d}"/>`).join('');
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${cv.w} ${cv.h}" width="${cv.w * 8}" height="${cv.h * 8}" shape-rendering="crispEdges" role="img" aria-label="${label}">${body}</svg>\n`;
}

const sprites = {};
const add = (name, label, cv) => { sprites[name] = { label, cv }; };

// ---- The TV. Its screen (x 7..32, y 17..35, 26×19 px) is left transparent; the page puts the channel behind it.
// css/site.css .tv-screen uses these numbers as percentages of the 48×45 canvas.
{
  const c = canvas(48, 45);
  c.line(13, 2, 22, 10, 'k'); c.line(35, 2, 26, 10, 'k');
  c.disc(13, 2, 1, 'g'); c.disc(35, 2, 1, 'g');
  c.rect(19, 9, 10, 4, 'k'); c.rect(20, 10, 8, 2, 'm');
  c.rect(3, 12, 42, 30, 'k'); c.rect(2, 13, 44, 28, 'k');
  c.rect(4, 13, 40, 28, 'v'); c.rect(3, 14, 42, 26, 'v');
  c.rect(5, 14, 37, 1, 'm'); c.rect(3, 15, 1, 22, 'm');
  c.rect(5, 15, 30, 23, 'k');
  c.rect(7, 17, 26, 19, null);
  for (const [x, y] of [[7, 17], [32, 17], [7, 35], [32, 35]]) c.set(x, y, 'k');
  c.disc(40, 20, 2, 'g'); c.set(40, 20, 'o'); c.set(39, 19, 'y');
  c.disc(40, 27, 2, 'g'); c.set(40, 27, 'o'); c.set(39, 26, 'y');
  for (const y of [32, 34, 36]) c.rect(37, y, 6, 1, 'k');
  c.rect(8, 41, 5, 3, 'k'); c.rect(35, 41, 5, 3, 'k');
  add('tv', 'A pixel-art television', c);
}

// ---- Channels: each fills the TV screen exactly (26×19).
const screen = () => canvas(26, 19, 'n');
const play = (c, x, y, col) => c.art(x, y, [col, col + col, col + col + col, col + col, col]);

{
  const c = screen();
  c.rect(7, 5, 3, 4, 'g'); c.rect(16, 5, 3, 4, 'g'); c.set(7, 5, 'y'); c.set(16, 5, 'y');
  c.set(7, 11, 'g'); c.set(18, 11, 'g'); c.rect(8, 12, 10, 1, 'g');
  c.rect(4, 10, 2, 1, 'm'); c.rect(20, 10, 2, 1, 'm');
  add('tv-idle', 'A smiling face on the screen', c);
}
{
  const c = screen();
  c.rrect(8, 1, 10, 17, 'l'); c.rect(9, 3, 8, 12, 'v'); c.rect(11, 2, 4, 1, 'n'); c.rect(12, 16, 2, 1, 'n');
  play(c, 12, 7, 'g');
  c.set(3, 4, 'y'); c.set(22, 13, 'y'); c.set(4, 14, 'm'); c.set(21, 3, 'm');
  add('tv-phone', 'A phone playing a video', c);
}
{
  const c = screen();
  c.rrect(2, 2, 17, 9, 'l'); c.art(4, 11, ['ll', 'l']);
  play(c, 9, 4, 'v');
  c.rrect(12, 12, 12, 5, 'g'); c.set(15, 14, 'n'); c.set(18, 14, 'n'); c.set(21, 14, 'n'); c.art(21, 17, ['gg']);
  add('tv-telegram', 'Chat bubbles with a video in them', c);
}
{
  const c = screen();
  c.rrect(2, 3, 12, 9, 'l'); c.rect(3, 4, 10, 7, 'v'); play(c, 7, 5, 'g');
  c.rect(7, 12, 2, 2, 'l'); c.rect(5, 14, 6, 1, 'l');
  c.rrect(17, 3, 7, 13, 'l');
  for (const y of [5, 8, 11]) c.rect(18, y, 5, 1, 'v');
  c.set(22, 13, 'g'); c.set(20, 13, 'y');
  for (let x = 8; x <= 20; x += 2) c.set(x, 17, 'g');
  add('tv-network', 'A computer and a network drive', c);
}
{
  const c = screen();
  c.rrect(7, 1, 12, 17, 'l');
  for (const y of [3, 8, 13]) { c.rect(8, y, 10, 4, 'v'); c.rect(9, y + 2, 5, 1, 'm'); }
  c.set(16, 4, 'g'); c.set(16, 9, 'g'); c.set(16, 14, 'y');
  c.art(2, 7, ['.g', 'gg', '.g']); c.art(22, 9, ['g.', 'gg', 'g.']);
  add('tv-jellyfin', 'A media server', c);
}
{
  const c = screen();
  c.disc(11, 9, 7, 'l');
  c.rect(11, 2, 1, 15, 'v'); c.rect(4, 9, 15, 1, 'v'); c.rect(6, 5, 11, 1, 'v'); c.rect(6, 13, 11, 1, 'v');
  c.line(8, 3, 7, 15, 'v'); c.line(14, 3, 15, 15, 'v');
  c.disc(20, 14, 3, 'g'); play(c, 19, 12, 'n');
  add('tv-web', 'A globe with a play button', c);
}
{
  const c = screen();
  for (const y of [2, 9]) for (const x of [2, 10, 18]) { c.rect(x, y, 6, 5, 'v'); c.rect(x + 1, y + 1, 2, 1, 'l'); }
  c.rect(10, 9, 6, 5, 'g'); c.rect(11, 10, 2, 1, 'n');
  c.rect(2, 16, 22, 1, 'm'); c.rect(2, 16, 9, 1, 'g');
  add('tv-iptv', 'A grid of TV channels', c);
}
{
  const c = screen();
  c.disc(9, 7, 4, 'l'); c.disc(15, 5, 5, 'l'); c.disc(20, 8, 3, 'l'); c.rect(6, 8, 16, 4, 'l');
  c.rect(14, 5, 2, 5, 'v');
  c.rect(14, 13, 2, 3, 'g'); c.rect(12, 16, 6, 1, 'g'); c.rect(13, 17, 4, 1, 'g'); c.rect(14, 18, 2, 1, 'g');
  add('tv-cloud', 'A cloud with an arrow down', c);
}
{
  const c = screen();
  c.rect(1, 16, 24, 2, 'o');
  c.rect(3, 5, 6, 11, 'v'); c.rect(4, 6, 4, 4, 'm'); c.set(5, 12, 'g'); c.set(6, 12, 'g');
  c.rect(10, 2, 6, 14, 'g'); play(c, 12, 6, 'n');
  c.rect(17, 6, 6, 10, 'l'); c.rect(18, 7, 4, 3, 'p'); c.rect(18, 12, 3, 1, 'v');
  c.set(20, 2, 'y'); c.set(3, 2, 'y');
  add('tv-library', 'Movie posters on a shelf', c);
}

// Static, flashed for a moment between channels. Seeded, so the file only changes when this code does.
{
  const c = screen();
  let seed = 7;
  const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  for (let y = 0; y < 19; y++) for (let x = 0; x < 26; x++) { const r = rnd(); if (r > 0.45) c.set(x, y, r > 0.85 ? 'p' : r > 0.65 ? 'l' : 'm'); }
  add('tv-static', 'Static between channels', c);
}

// ---- Decoration.
{
  const c = canvas(26, 42);
  for (let y = 13; y <= 41; y++) {
    const x = 11 + Math.round(4 * ((y - 13) / 28) ** 2);
    c.rect(x, y, 2, 1, y % 3 === 0 ? 'k' : 'v');
  }
  for (const [qx, qy, x, y] of [[5, 5, 0, 14], [8, 2, 2, 5], [12, 1, 17, 1], [20, 3, 25, 8], [21, 7, 25, 17], [9, 10, 5, 21]]) {
    c.curve(13, 12, qx, qy, x, y, 'm', 'v');
    c.curve(13, 13, qx, qy + 1, x, y + 1, 'm', 'v');
  }
  c.disc(11, 14, 1, 'g'); c.disc(14, 14, 1, 'g'); c.set(12, 16, 'o');
  add('palm', 'A coconut palm', c);
}
{
  const c = canvas(18, 9);
  c.art(0, 0, [
    '..k....k..........',
    '.kwk..kwk.........',
    '.kwwkkwwwkkkkkkk..',
    'kwwwwwwwwwwwwwwwk.',
    'kwkkwwkkwwwwwwwwwk',
    'kwwwwwwwwwwwwwwwwk',
    'kwllwwwwwwwwwwwkwk',
    '.kwwwwwwwwwwwwkwk.',
    '..kkkkkkkkkkkkkk..',
  ]);
  add('cat', 'A sleeping cat', c);
}
{
  const c = canvas(34, 12);
  c.art(0, 0, [
    '............gggggggggg............',
    '........ggggyyyyyyyyyygggg........',
    '......ggyyyyyyyyyyyyyyyyyygg......',
    '....goooooooooooooooooooooooog....',
    '......kpgpkpgpkpgpkpgpkpgpkpgpk...',
    '......kpgpkpgpkpgpkpgpkpgpkpgpk...',
    '.k....kkkkkkkkkkkkkkkkkkkkkkkkk.k.',
    '.kk.kvvvvvvvvvvvvvvvvvvvvvvvvkkk..',
    '..kkvvvvvvvvvvvvvvvvvvvvvvvvvvkk..',
    '...kkvvvvmvvvvmvvvvmvvvvmvvvvkk...',
    '.....kkkkkkkkkkkkkkkkkkkkkkk......',
    '..ll.....llll......llll.....ll....',
  ]);
  add('houseboat', 'A Kerala houseboat', c);
}
{
  const c = canvas(16, 10);
  c.art(0, 0, [
    'kkkkkkkkkkkkkkkk',
    'kggggggggggggggk',
    'kgwwwwwwwwwwwwgk',
    'kgwkkwwwwwwkkwgk',
    'kgwkkwwwwwwkkwgk',
    'kgwwwwwwwwwwwwgk',
    'kggggggggggggggk',
    'kgggkkkkkkkkgggk',
    'kggkvvvvvvvvkggk',
    'kkkkkkkkkkkkkkkk',
  ]);
  add('cassette', 'A cassette tape', c);
}
{
  const c = canvas(5, 5);
  c.art(0, 0, ['..g..', '..g..', 'gg.gg', '..g..', '..g..']);
  add('sparkle', 'A sparkle', c);
}
{
  const c = canvas(7, 6);
  c.art(0, 0, ['.gg.gg.', 'gyggggg', 'ggggggg', '.ggggg.', '..ggg..', '...g...']);
  add('heart', 'A heart', c);
}
{
  const c = canvas(7, 8);
  c.art(0, 0, ['ggg....', '..g....', '.g.....', 'ggg....', '....ggg', '.....g.', '....g..', '....ggg']);
  add('zz', 'Sleeping', c);
}

// The film the player shows in the showcase: the backwaters at dusk (64×40).
{
  const c = canvas(64, 40);
  [['v', 0, 8], ['m', 8, 8], ['l', 16, 6], ['p', 22, 4]].forEach(([col, y, h]) => c.rect(0, y, 64, h, col));
  c.disc(44, 25, 7, 'g'); c.disc(44, 25, 4, 'y');
  c.rect(0, 26, 64, 14, 'v');
  for (const [x, y, w] of [[4, 29, 6], [30, 31, 8], [50, 28, 7], [14, 35, 9], [42, 36, 6], [56, 33, 5]]) c.rect(x, y, w, 1, 'm');
  for (const [x, y, w] of [[40, 27, 9], [42, 29, 5], [43, 31, 3]]) c.rect(x, y, w, 1, 'o');
  // Two palm silhouettes in ink, cut off at the waterline.
  for (const [ox, oy] of [[-6, -8], [6, -4]]) sprites.palm.cv.px.forEach((row, y) => row.forEach((v, x) => { if (v && oy + y < 27) c.set(ox + x, oy + y, 'k'); }));
  c.rect(0, 25, 20, 2, 'k');
  c.art(20, 16, sprites.houseboat.cv.px.slice(0, 11).map(r => r.map(v => v ?? '.').join('')));
  add('backwaters', 'A houseboat on the Kerala backwaters at dusk', c);
}

// The wordmark, set in a 5×7 pixel face (built large in the footer).
{
  const F = {
    M: ['k...k', 'kk.kk', 'k.k.k', 'k.k.k', 'k...k', 'k...k', 'k...k'],
    A: ['.kkk.', 'k...k', 'k...k', 'kkkkk', 'k...k', 'k...k', 'k...k'],
    C: ['.kkkk', 'k....', 'k....', 'k....', 'k....', 'k....', '.kkkk'],
    P: ['kkkk.', 'k...k', 'k...k', 'kkkk.', 'k....', 'k....', 'k....'],
  };
  const c = canvas(23, 7);
  [...'MACP'].forEach((ch, i) => c.art(i * 6, 0, F[ch].map(r => r.replaceAll('k', i % 2 ? 'l' : 'g'))));
  add('wordmark', 'MACP', c);
}

mkdirSync(OUT, { recursive: true });
for (const [name, { label, cv }] of Object.entries(sprites)) writeFileSync(join(OUT, `${name}.svg`), toSvg(cv, label));
console.log(`wrote ${Object.keys(sprites).length} sprites to ${OUT}`);
