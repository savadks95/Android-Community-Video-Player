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

MACP's sources are channels on a pixel-art TV. The hero's TV is pinned beside the channel guide on desktop
(`position: sticky`); the remote keys, digit keys 1–8 and the guide row crossing mid-screen tune it
(`js/site.js`, IntersectionObserver). The channel name and line on the TV come from the guide rows, so the
two can't drift apart. Kerala touches: coconut palms, a houseboat on the backwaters, a Malayalam greeting.

- **Pixel art** is generated, not hand-edited: `node website/tools/sprites.mjs` writes every `img/*.svg`
  (TV, nine screens, static, palms, houseboat, cat, cassette, wordmark, the backwaters "film"). The TV's
  transparent screen is x 7..32, y 17..35 of a 48×45 canvas; `.tv-screen` in `css/site.css` uses those
  numbers as percentages, so move both together.
- **Brand colours** are the logo's gold over deep violet, repeated as the `C` map in `sprites.mjs` and the
  tokens at the top of `site.css`.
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
