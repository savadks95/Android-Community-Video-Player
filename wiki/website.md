---
tags: [website, distribution]
sources: [website/index.html, website/css/site.css, website/js/site.js, website/tools/sprites.mjs, docs/privacy-policy.md]
updated: 2026-12-16
---

# Website

The public site for MACP lives in `website/`, inside this repo, so it shares the wiki and stays in step
with the app. Static HTML, CSS and one script: no build step, no framework, no database.

## Hosting

- **Vercel:** import the repo, set **Root Directory** to `website`, framework preset **Other**, no build
  command, no output directory. Note that `vercel.json` is git-ignored in this repo, so the site must not
  depend on one (it doesn't: pages are linked as `privacy.html`, not clean URLs).
- **Supabase:** not used. Nothing on the site needs storage; downloads point at GitHub Releases
  (`releases/latest`).
- **Local:** `python -m http.server 4321 --directory website` (or the `website` entry in
  `.claude/launch.json`).

## Pages

- `index.html`: the landing page. `privacy.html`: the privacy policy, converted from
  `docs/privacy-policy.md`. **Change both together**; the policy page is the URL Google Play's listing needs
  (see `docs/google-play-checklist.md`).

## Concept and parts

MACP's eight sources play on a pixel-art tablet (held landscape, a cat asleep on top). It is pinned beside the
TV-listings-style source guide on desktop (`position: sticky`); the number keys under it, digit keys 1–8 and
the guide row crossing mid-screen switch it (`js/site.js`, IntersectionObserver). The source name on the
Now playing bar comes from the guide rows, so the two can't drift apart. The tablet replaced an earlier TV
(owner's call, 2026-12-16). Kerala touches: coconut palms, a houseboat on the backwaters, a Malayalam greeting.
Primary buttons are dark blue with paper text; the accent (cornflower) marks the tuned key, selected tab and
EQ bars.

- **Pixel art** is generated, not hand-edited: `node website/tools/sprites.mjs` writes every `img/*.svg`
  (tablet, nine `screen-*` pictures, palms, houseboat, cat, cassette, wordmark, the backwaters "film"). The
  tablet's transparent screen is x 4..29, y 5..23 of a 34×28 canvas; `.tablet-screen` in `css/site.css`
  uses those numbers as percentages, so move both together. Every `screen-*` sprite is exactly 26×19.
- **Colours** follow the owner's chosen reference: navy ink and cornflower/sky blues on off-white, a
  two-colour print look (the logo image keeps its own gold and violet). They live in three places that must
  move together: the `C` map in `sprites.mjs`, the tokens at the top of `site.css`, and three `%23…` hex
  fills inside the CSS's inline SVG patterns (sheet and slip zigzags, water ripples).
- **Type:** Jersey 10 (display) + Rubik (text) from Google Fonts. Pixelify Sans was tried first and
  dropped: its bold "C" reads as "O" ("MAOP"), its "5" as "S".
- **Player fragment** (`.plate`, `data-ui`) is drawn in HTML, not a screenshot. Swap in real screenshots
  when there are some (Play's rule: no pirated films or posters in them).

## Ceilings

- Fonts load from Google, a third-party request for each visitor; self-host them in `website/fonts/` if
  that matters for the privacy story.
- Features on the site that are only on the `MediaTools` branch so far: DLNA casting, IPTV lists, Save as
  audio, Cut, Locker. The latest release (`v0.1-dev.3`) predates them.
- Internet radio is deliberately not advertised (it is a code-unlocked extra).

See [[overview]], [[security]].
