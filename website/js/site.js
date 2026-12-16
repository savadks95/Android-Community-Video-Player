// MACP website: the channel TV, the player tabs, the install choice and section entrances.
// Everything here is enhancement: without the script the guide, the panes and the steps still read in full.
document.documentElement.classList.add('js');

const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;

// ---- The TV. Channel n shows img/tv-<pic>.svg; its name and line come from the guide row, so they can't drift apart.
const PICS = ['idle', 'phone', 'cloud', 'library', 'telegram', 'web', 'iptv', 'network', 'jellyfin'];
const screen = document.querySelector('.tv-screen');
const pic = document.getElementById('tv-pic');
const osd = document.getElementById('tv-osd');
const run = document.getElementById('now-run');
const rows = [...document.querySelectorAll('.listing li[data-ch]')];
const keys = [...document.querySelectorAll('.remote [data-tune]')];
PICS.forEach(p => { new Image().src = `img/tv-${p}.svg`; });
new Image().src = 'img/tv-static.svg';

let current = 0;
let flip;
function tune(n) {
  if (n === current || !PICS[n]) return;
  current = n;
  const row = rows.find(r => r.dataset.ch === String(n));
  const name = row ? row.querySelector('.name').textContent : 'Hello';
  const line = row ? row.querySelector('p').textContent : 'Pick a channel.';
  clearTimeout(flip);
  pic.src = 'img/tv-static.svg';
  flip = setTimeout(() => {
    pic.src = `img/tv-${PICS[n]}.svg`;
    pic.alt = `Channel ${n}: ${name}`;
  }, reduced ? 0 : 160);
  screen.classList.remove('tuning'); void screen.offsetWidth; screen.classList.add('tuning');
  osd.textContent = `CH ${n} · ${name}`;
  run.textContent = `Now playing: ${name}. ${line}`;
  keys.forEach(k => k.setAttribute('aria-pressed', String(k.dataset.tune === String(n))));
  rows.forEach(r => r.classList.toggle('on', r === row));
}
keys.forEach(k => k.setAttribute('aria-pressed', 'false'));

// Until someone touches the remote, the TV flips through the channels by itself while the hero is in view.
let auto = !reduced;
let autoTimer;
const stopAuto = () => { auto = false; clearInterval(autoTimer); };
document.addEventListener('click', e => {
  const b = e.target.closest('[data-tune]');
  if (!b) return;
  stopAuto();
  tune(Number(b.dataset.tune));
});
document.addEventListener('keydown', e => {
  if (e.target.closest?.('input, textarea, select, [contenteditable]') || e.ctrlKey || e.metaKey || e.altKey) return;
  if (/^[1-8]$/.test(e.key)) { stopAuto(); tune(Number(e.key)); }
});
const hero = document.querySelector('.hero');
new IntersectionObserver(([en]) => {
  clearInterval(autoTimer);
  if (en.isIntersecting && auto) autoTimer = setInterval(() => tune(current % 8 + 1), 2600);
}, { threshold: 0.4 }).observe(hero);

// While the TV is pinned beside the guide, the row crossing the middle of the screen tunes it.
const pinned = matchMedia('(min-width: 961px)');
const rowWatch = new IntersectionObserver(entries => {
  if (!pinned.matches) return;
  for (const en of entries) if (en.isIntersecting) { stopAuto(); tune(Number(en.target.dataset.ch)); }
}, { rootMargin: '-48% 0px -48% 0px' });
rows.forEach(r => rowWatch.observe(r));

// ---- Player tabs (roving tabindex, arrow keys move between tabs).
const tabs = [...document.querySelectorAll('[role="tab"]')];
const panel = document.getElementById('panel');
const plate = document.querySelector('.plate .screen');
function select(tab, focus) {
  tabs.forEach(t => {
    const on = t === tab;
    t.setAttribute('aria-selected', String(on));
    t.tabIndex = on ? 0 : -1;
  });
  const mode = tab.dataset.mode;
  panel.setAttribute('aria-labelledby', tab.id);
  panel.querySelectorAll('.pane').forEach(p => {
    p.hidden = p.dataset.mode !== mode;
    p.classList.toggle('show', !p.hidden);
  });
  plate.dataset.mode = mode;
  if (focus) tab.focus();
}
tabs.forEach((t, i) => {
  t.addEventListener('click', () => select(t));
  t.addEventListener('keydown', e => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (e.key === 'Home') select(tabs[0], true);
    else if (e.key === 'End') select(tabs[tabs.length - 1], true);
    else if (step) select(tabs[(i + step + tabs.length) % tabs.length], true);
    else return;
    e.preventDefault();
  });
});

// ---- Phone or Android TV: show the matching install steps.
document.querySelectorAll('.seg input').forEach(r => r.addEventListener('change', () => {
  document.querySelectorAll('.how').forEach(o => { o.hidden = o.dataset.on !== r.value; });
}));

// ---- Entrances: each section's parts rise in turn, once, as the section arrives.
const parts = 'h2, h3, p, ul, ol, img, .sheet, .slip, .card, .plate, .tabs, .cells, .zero, .answers > p, .actions, .facts';
const sections = document.querySelectorAll('main section, .foot');
const rise = new IntersectionObserver(entries => {
  for (const en of entries) {
    if (!en.isIntersecting) continue;
    en.target.querySelectorAll('[data-rise]').forEach(el => el.classList.add('in'));
    rise.unobserve(en.target);
  }
}, { rootMargin: '0px 0px -12% 0px' });
sections.forEach(s => {
  // Top-level parts only (not the guide's rows inside the sheet), staggered 70ms apart.
  const own = [];
  for (const el of s.querySelectorAll(parts)) {
    if (!el.closest('.ov, .stage-tv, .screen') && !own.some(o => o.contains(el))) own.push(el);
  }
  own.forEach((el, i) => { el.dataset.rise = ''; el.style.setProperty('--d', `${Math.min(i, 8) * 70}ms`); });
  rise.observe(s);
});
