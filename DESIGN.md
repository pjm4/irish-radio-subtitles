---
name: "Aran Linen & Sea Glass"
description: "A 2027-forward tactile editorial design system for live Irish radio subtitling and language immersion, pairing sunlit Aran linen surfaces with deep Atlantic teal, terracotta lichen accents, and bespoke acoustic Celtic artwork."
---

## Overview

**Clois Gaeilge, Feic Gaeilge** ("Hear Irish, See Irish") reimagines live Irish radio subtitling as a calm, tactile editorial listening room rather than a utilitarian dark terminal. Designed for Irish learners, Gaeltacht diaspora, and fluent listeners tuning into RTÉ Raidió na Gaeltachta, the system balances literary warmth with spatial clarity.

The aesthetic blends **Tactile Editorial** typography with **Spatial Layering**: soft pillowed cards rest on sunlit Aran linen surfaces, active spoken Irish words illuminate in deep Atlantic teal, and terracotta lichen accents mark cultural idioms and live broadcast moments. Bespoke acoustic Celtic knotwork artwork grounds the station header and music-break states in contemporary Irish craft.

## Colors

The palette pairs **Deep Atlantic Teal** (`#004349` / `#0D5C63`) for active speech focus and primary controls with **Terracotta Lichen** (`#9A442D` / `#E07A5F`) for idiom callouts, live indicators, and warm highlights over **Aran Linen** (`#F6FAFB` / `#F0F4F5`) surfaces.

- **Primary:** Deep Atlantic Teal anchors active word-sync highlights, playback controls, and focused interactive states.
- **Secondary:** Terracotta Lichen highlights cultural idiom chips, live broadcast badges, and behind-live recovery actions.
- **Surfaces:** Layered Aran Linen and Sea Glass tonal steps (`surface`, `surface-container-low`, `surface-container`, `surface-container-high`) create gentle depth without heavy drop shadows.

```yaml
colors:
  accent: "#E07A5F"
  light:
    primary: "#004349"
    on-primary: "#FFFFFF"
    primary-container: "#0D5C63"
    on-primary-container: "#90D2DA"
    secondary: "#9A442D"
    on-secondary: "#FFFFFF"
    secondary-container: "#FC9174"
    on-secondary-container: "#742814"
    tertiary: "#5C310D"
    on-tertiary: "#FFFFFF"
    tertiary-container: "#784722"
    on-tertiary-container: "#FCB88A"
    error: "#BA1A1A"
    on-error: "#FFFFFF"
    error-container: "#FFDAD6"
    on-error-container: "#93000A"
    background: "#F6FAFB"
    on-background: "#181C1D"
    surface: "#F6FAFB"
    surface-dim: "#D6DBDC"
    surface-bright: "#F6FAFB"
    surface-container-lowest: "#FFFFFF"
    surface-container-low: "#F0F4F5"
    surface-container: "#EAEFF0"
    surface-container-high: "#E5E9EA"
    surface-container-highest: "#DFE3E4"
    on-surface: "#181C1D"
    surface-variant: "#DBE4E5"
    on-surface-variant: "#3F484A"
    outline: "#6F797A"
    outline-variant: "#BFC8C9"
    inverse-surface: "#2C3132"
    inverse-on-surface: "#EDF1F2"
    inverse-primary: "#8FD1D9"
  dark:
    primary: "#8FD1D9"
    on-primary: "#00363B"
    primary-container: "#0D5C63"
    on-primary-container: "#90D2DA"
    secondary: "#FFB4A1"
    on-secondary: "#5D1805"
    secondary-container: "#7F301B"
    on-secondary-container: "#FFA087"
    tertiary: "#FCB889"
    on-tertiary: "#4E2503"
    tertiary-container: "#784722"
    on-tertiary-container: "#FCB88A"
    error: "#FFB4AB"
    on-error: "#690005"
    error-container: "#93000A"
    on-error-container: "#FFDAD6"
    background: "#0F1415"
    on-background: "#DFE3E4"
    surface: "#0F1415"
    surface-dim: "#0F1415"
    surface-bright: "#353A3B"
    surface-container-lowest: "#0A0F10"
    surface-container-low: "#181C1D"
    surface-container: "#1C2021"
    surface-container-high: "#262B2C"
    surface-container-highest: "#313637"
    on-surface: "#DFE3E4"
    surface-variant: "#3F484A"
    on-surface-variant: "#BFC8C9"
    outline: "#899294"
    outline-variant: "#3F484A"
    inverse-surface: "#DFE3E4"
    inverse-on-surface: "#2C3132"
    inverse-primary: "#20686F"
```

## Typography

**Newsreader** brings literary warmth and crisp Irish diacritic legibility (*síneadh fada* vowels `á, é, í, ó, ú`) to spoken transcript lines and display titles. **Red Hat Display** handles clean UI navigation, English translations, and interactive chips, while **Reddit Mono** renders live timecodes, playback speeds, and ABAIR API token telemetry with tabular precision.

```yaml
typography:
  display-lg:
    fontFamily: "Newsreader"
    fontSize: 40px
    fontWeight: 600
    lineHeight: 46px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Newsreader"
    fontSize: 28px
    fontWeight: 600
    lineHeight: 34px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Newsreader"
    fontSize: 26px
    fontWeight: 500
    lineHeight: 34px
    letterSpacing: -0.2px
  headline-md:
    fontFamily: "Red Hat Display"
    fontSize: 20px
    fontWeight: 700
    lineHeight: 26px
    letterSpacing: -0.1px
  title-md:
    fontFamily: "Red Hat Display"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  body-lg:
    fontFamily: "Newsreader"
    fontSize: 20px
    fontWeight: 500
    lineHeight: 30px
    letterSpacing: 0px
  body-md:
    fontFamily: "Red Hat Display"
    fontSize: 15px
    fontWeight: 400
    lineHeight: 22px
    letterSpacing: 0px
  label-lg:
    fontFamily: "Red Hat Display"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.1px
  label-sm:
    fontFamily: "Red Hat Display"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.2px
  mono-sm:
    fontFamily: "Reddit Mono"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0px
```

## Layout & Spacing

Mobile-first single-column **Fluid Grid** (`390px` base viewport) built on a strict `4px` / `8px` spatial rhythm. The live player uses a **Split Editorial Card Deck** hierarchy: an illustrated station header at the top, a dominant kinetic transcript stage in the center with a live timeline rail, and a floating glass-paper transport dock anchored at the bottom.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  section: 40px
  page-margin: 16px
```

## Elevation & Depth

Hierarchy relies on **Tonal Layering** and **Soft Ambient Elevation** rather than heavy drop shadows. Background surfaces (`surface-container-low`) step upward to crisp `surface-container-lowest` (`#FFFFFF`) active transcript cards with `1px` `outline-variant` hairlines. Floating transport docks and dictionary popovers use subtle sea-glass translucency (`backdrop-blur-md`) and soft tinted elevation.

## Shapes

**Soft Tactile Pillows**: generous `24px` outer card corners, `16px` inner idiom chips and nested panels, `12px` active word-sync pills, and `9999px` full-pill transport controls and status badges.

```yaml
rounded:
  sm: 8px
  DEFAULT: 12px
  md: 16px
  lg: 24px
  xl: 28px
  full: 9999px
```

## Motion & Micro-interaction

Motion is fluid, calm, and responsive to spoken cadence. Word-by-word subtitle highlights transition in `120ms` (`ease-out`) so they track live speech without jitter. Card depth transitions and bottom-sheet drawers decelerate smoothly over `260ms`. All motion honors `prefers-reduced-motion` and animates only `transform`, `opacity`, and color.

```yaml
motion:
  word-sync:
    duration: 120ms
    delay: 0ms
    timingFunction: ease-out
  state-change:
    duration: 150ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 260ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 180ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tone of voice:** Bilingual, warm, culturally grounded, and encouraging — never robotic or clinical. Irish headers lead naturally, paired with concise English support (`Clois Gaeilge, Feic Gaeilge` / `Hear Irish, See Irish`).
- **Capitalisation:** Sentence case for UI controls, settings labels, and idiom explanations; preserve authentic Irish broadcast casing and proper Gaeltacht place names (`RTÉ Raidió na Gaeltachta`, `Iris Aniar`, `An Saol Ó Dheas`).
- **Terminology:** Use "Subtitles" (not "Captions"), "Phrase" or "Idiom" for vocabulary chips, and "Live" / "Behind live" for stream position.
- **Button and action labels:** Clear verb or state-led labels (`Go Live`, `Show`, `Blur`, `Hide`, `Tap a word to inspect`).
- **Empty, loading, and error states:** Pair bilingual Irish/English status with an immediate recovery action (e.g., `Ceol / Music` during music breaks; clear reconnect action if the subtitle feed drops).
- **Numbers, dates, and units:** Tabular monospace (`tabular-nums`) for timecodes (`00:01:08`, `-2m`), playback rates (`1.0x`, `1.15x`), and ABAIR API token counts (`87,080 · ~22m`).

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
