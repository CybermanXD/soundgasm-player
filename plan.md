# Soundgasm Player — Spotify-Style Rebuild Plan v2

> **Status**: Phase 9 complete — Sessions 1-4 done (all phases implemented)
> **Last updated**: 2026-12-27
> **Target SDK**: 34 (Android 14) · **Min SDK**: 26 (Android 8)
> **Stack**: Android WebView SPA + GitHub Catalog + Cloudflare Pages CDN

---

## Table of Contents

1. [Current State Audit](#1-current-state-audit)
2. [Architecture Plan](#2-architecture-plan)
3. [Content Catalog System (GitHub + Cloudflare)](#3-content-catalog-system-github--cloudflare)
4. [Search System](#4-search-system)
5. [Preload & Performance Strategy](#5-preload--performance-strategy)
6. [Navigation & Screen Map](#6-navigation--screen-map)
7. [Screen-by-Screen UI Plan (ASCII)](#7-screen-by-screen-ui-plan-ascii)
8. [Settings Screen](#8-settings-screen)
9. [Component Library](#9-component-library)
10. [Player System](#10-player-system)
11. [Data Layer](#11-data-layer)
12. [Bug Fixes & Debt](#12-bug-fixes--debt)
13. [Implementation Phases](#13-implementation-phases)

---

## 1. Current State Audit

### 1.1 File Map

```
app/src/main/
├── AndroidManifest.xml          ← permissions, activity, service
├── assets/
│   ├── backend.js               ← IndexedDB library, scraping, search API
│   └── index.html               ← entire SPA (CSS + JS + markup, ~325 lines)
├── java/com/myaudio/app/
│   ├── MainActivity.java        ← WebView shell, JS bridge, search dialog
│   └── PlayService.java         ← foreground service + wake lock
└── res/
    ├── drawable/ic_fg.xml       ← adaptive icon foreground (green play triangle)
    ├── mipmap-anydpi-v26/ic_launcher.xml
    ├── values/strings.xml       ← app name "Soundgasm Player"
    └── values/styles.xml        ← Material dark theme, #121212 background
```

### 1.2 What Exists Today

| Feature | Status | Notes |
|---------|--------|-------|
| Home screen (greeting, tiles, recents shelf, artists shelf) | ✅ | Time-based greeting, grid tiles, horizontal scrolls |
| All Songs list | ✅ | Paginated 100-at-a-time |
| Artists list | ✅ | Avatar + track count |
| Artist detail (tracks) | ✅ | Refresh, remove actions |
| Library search (local) | ✅ | Words, "exact", -exclude, OR, word* |
| Web search (DuckDuckGo) | ✅ | With captcha fallback dialog |
| Add by link / Add artist | ✅ | Scrapes soundgasm profile |
| Audio playback | ✅ | audio element, resume position |
| Mini player bar | ✅ | Title, artist, play/pause, heart, progress line |
| Full-screen player | ✅ | Seek bar, shuffle, repeat, speed, sleep timer |
| Liked tracks | ✅ | Heart toggle, persisted in localStorage |
| Playlists (create, rename, delete) | ✅ | localStorage backed |
| Queue view | ✅ | Shows current queue |
| Recently played | ✅ | Last 100 tracks |
| Foreground service + notification | ✅ | Keeps audio alive screen-off |
| Media Session (lock screen controls) | ✅ | Next/prev handlers |
| Content filter | ✅ | BLOCKED regex on search terms + results |
| HotAudio external link | ❌ REMOVE | Will be removed — not needed with catalog system |

### 1.3 Bugs and Issues

| ID | Severity | Issue | File:Line |
|----|----------|-------|-----------|
| B1 | 🔴 High | Wake lock never released on pause — drains battery up to 6h | PlayService.java:30 |
| B2 | 🔴 High | Foreground service never stopped on pause — sticky notification | MainActivity.java:177 |
| B3 | 🟡 Med | onBackPressed() deprecated since API 33, may break | MainActivity.java:185 |
| B4 | 🟡 Med | Search timeout postDelayed not cancelled on success | MainActivity.java:145 |
| B5 | 🟡 Med | pos (resume positions) grows unbounded in localStorage | index.html:318 |
| B6 | 🟢 Low | Web search cache never evicted by user | index.html:187 |
| B7 | 🟢 Low | No IndexedDB migration path for schema changes | backend.js:11 |
| B8 | 🟢 Low | java.net.URL constructor is deprecated | MainActivity.java:89 |

### 1.4 Changes from v1 Plan

| Change | Reason |
|--------|--------|
| **Remove** HotAudio external link | Replaced by catalog system |
| **Add** GitHub + Cloudflare catalog | Centralized content discovery |
| **Add** User creator submissions | Community-driven library growth |
| **Add** Dual search (DDG + Google/Bing) | Redundancy for web search |
| **Add** Catalog search (repo-based) | Third search source from curated data |
| **Add** "Add Creator" in Settings | Let users contribute new creators to catalog |
| **Add** Multiple source URLs in Settings | Extensible content sources |

---

## 2. Architecture Plan

### 2.1 System Overview

```
┌──────────────────────────────────────────────────────────────────┐
│                        GITHUB REPO                               │
│  "soundgasm-catalog"                                              │
│  ┌────────────────┐  ┌────────────────┐  ┌────────────────────┐  │
│  │ GitHub Actions  │  │ JSON Data      │  │ Creator Registry   │  │
│  │ (scraper cron)  │  │                │  │                    │  │
│  │ ─────────────── │  │ featured.json  │  │ creators.json      │  │
│  │ Scrapes soundg. │  │ hot.json       │  │ (all known names)  │  │
│  │ profiles daily  │  │ new.json       │  │                    │  │
│  │ Builds lists    │  │ additions.json │  │ User submissions   │  │
│  │ Commits JSON    │  │ creators.json  │  │ via Issues/API     │  │
│  └────────┬───────┘  └───────┬────────┘  └────────────────────┘  │
│           │                  │                                    │
│           └──────── push ────┘                                    │
├──────────────────────────────────────────────────────────────────┤
│                     CLOUDFLARE PAGES                              │
│  Connected to GitHub repo — auto-deploys on push                 │
│  Serves static JSON at:                                          │
│    https://soundgasm-catalog.pages.dev/featured.json             │
│    https://soundgasm-catalog.pages.dev/hot.json                  │
│    https://soundgasm-catalog.pages.dev/new.json                  │
│    https://soundgasm-catalog.pages.dev/additions.json            │
│    https://soundgasm-catalog.pages.dev/creators.json             │
├──────────────────────────────────────────────────────────────────┤
│                     ANDROID APP                                   │
│  ┌─────────────────┐  ┌──────────────────────────────────────┐   │
│  │  MainActivity    │  │  PlayService                         │   │
│  │  WebView host    │  │  Foreground notification + wake lock │   │
│  │  JS Bridge       │  │  Media controls                     │   │
│  │  Search dialogs  │  │                                      │   │
│  └────────┬─────────┘  └──────────────────────────────────────┘   │
│           │ JavascriptInterface                                   │
│  ┌────────┴───────────────────────────────────────────────────┐   │
│  │                     WEBVIEW SPA                             │   │
│  │  ┌──────────────┐  ┌────────────────┐  ┌───────────────┐   │   │
│  │  │ Catalog API   │  │ Search Engines │  │ Local Library │   │   │
│  │  │ (CF Pages)    │  │ (DDG + Google) │  │ (IndexedDB)   │   │   │
│  │  │               │  │                │  │               │   │   │
│  │  │ featured      │  │ Web scrape     │  │ User's saved  │   │   │
│  │  │ hot           │  │ via hidden     │  │ tracks, fav,  │   │   │
│  │  │ new releases  │  │ WebView        │  │ playlists     │   │   │
│  │  │ additions     │  │                │  │               │   │   │
│  │  │ creators      │  │                │  │               │   │   │
│  │  └──────────────┘  └────────────────┘  └───────────────┘   │   │
│  │                     ▼                                       │   │
│  │  ┌─────────────────────────────────────────────────────┐    │   │
│  │  │  Player · Queue · Shuffle · Repeat · Sleep Timer    │    │   │
│  │  └─────────────────────────────────────────────────────┘    │   │
│  └─────────────────────────────────────────────────────────────┘   │
└──────────────────────────────────────────────────────────────────┘
```

### 2.2 App File Structure (Proposed)

```
assets/
├── index.html          ← shell only: div#app, audio, script tags
├── css/
│   ├── theme.css       ← colors, typography, dark theme tokens
│   ├── components.css  ← row, pill, cover, field, card, tile, sheet, toast
│   ├── player.css      ← mini player, full player, dock, seek bar
│   └── layout.css      ← grid, shelf, nav, page transitions, skeletons
├── js/
│   ├── bridge.js       ← native() / __reply() / Android interface
│   ├── store.js        ← IndexedDB + localStorage + API router
│   ├── catalog.js      ← NEW: fetch catalog JSON from Cloudflare Pages
│   ├── router.js       ← pushState nav, apply(), visit(), back()
│   ├── player.js       ← audio control, queue, shuffle, repeat, sleep
│   ├── ui.js           ← el(), btn(), ib(), cover(), avatar(), toast()
│   ├── screens/
│   │   ├── home.js     ← featured, hot, new releases sections
│   │   ├── songs.js
│   │   ├── artists.js
│   │   ├── search.js   ← 2 search modes + catalog browse
│   │   ├── settings.js ← sources, add creator, export/import
│   │   └── detail.js   ← artist/list/liked/queue/recent
│   └── app.js          ← init, render dispatcher, event wiring
```

---

## 3. Content Catalog System (GitHub + Cloudflare)

### 3.1 GitHub Repo Structure

```
soundgasm-catalog/
├── .github/
│   └── workflows/
│       ├── scrape.yml          ← scheduled scraper (runs daily)
│       └── add-creator.yml     ← triggered by issue/dispatch
├── data/
│   ├── creators.json           ← master list of all known creators
│   ├── featured.json           ← editorially curated tracks
│   ├── hot.json                ← most-added / trending tracks
│   ├── new.json                ← recently discovered tracks
│   └── additions.json          ← user-submitted creator tracks
├── scripts/
│   ├── scrape-profiles.js      ← fetches soundgasm profiles, extracts tracks
│   ├── build-hot.js            ← analyzes data to rank "hot" tracks
│   ├── build-new.js            ← finds tracks added in last 7 days
│   └── validate-creator.js     ← checks if a creator name is valid on soundgasm
└── README.md
```

### 3.2 JSON Schemas

**creators.json** — Master creator registry
```json
{
  "updated": "2026-12-27T12:00:00Z",
  "creators": [
    {
      "name": "AudioCreator1",
      "trackCount": 42,
      "lastScraped": "2026-12-27T06:00:00Z",
      "source": "seed"
    },
    {
      "name": "VoiceArtist99",
      "trackCount": 18,
      "lastScraped": "2026-12-26T06:00:00Z",
      "source": "user"
    }
  ]
}
```

**featured.json / hot.json / new.json** — Track lists
```json
{
  "updated": "2026-12-27T12:00:00Z",
  "title": "Featured",
  "tracks": [
    {
      "url": "https://soundgasm.net/u/Creator/track-slug",
      "artist": "Creator",
      "title": "Track Title Here",
      "descr": "Short description text"
    }
  ]
}
```

**additions.json** — User-submitted creators and their tracks
```json
{
  "updated": "2026-12-27T12:00:00Z",
  "title": "Community Additions",
  "submissions": [
    {
      "creator": "NewCreator123",
      "submittedAt": "2026-12-26T15:30:00Z",
      "status": "scraped",
      "trackCount": 7
    }
  ],
  "tracks": [
    {
      "url": "https://soundgasm.net/u/NewCreator123/some-track",
      "artist": "NewCreator123",
      "title": "Some Track",
      "descr": ""
    }
  ]
}
```

### 3.3 GitHub Actions Workflows

**Daily Scraper** (scrape.yml)
```
Schedule: Every 24 hours (cron: 0 6 * * *)

Steps:
  1. Read creators.json → get all known creator names
  2. For each creator:
     a. Fetch https://soundgasm.net/u/{name}/
     b. Parse HTML → extract all track URLs, titles, descriptions
     c. Compare with previous data → identify new tracks
  3. Build featured.json (editorial picks — maintained manually via commits)
  4. Build hot.json (tracks appearing in most user libraries — heuristic)
  5. Build new.json (tracks first seen in last 7 days)
  6. Commit updated JSON files to repo
  7. Cloudflare Pages auto-deploys on push
```

**Add Creator** (add-creator.yml)
```
Trigger: repository_dispatch OR issue with "add-creator" label

Input: { "creator": "NewCreatorName" }

Steps:
  1. Validate: fetch https://soundgasm.net/u/{name}/
     → if 404 or no tracks: reject, comment on issue
     → if valid: proceed
  2. Scrape all tracks from that creator's profile
  3. Add creator to creators.json with source: "user"
  4. Add their tracks to additions.json
  5. Commit and push
  6. Comment on issue: "Added {name} with {N} tracks"
```

### 3.4 How Users Submit Creators from the App

```
User opens Settings → "Add a Creator"
  → types creator name (e.g., "NewVoiceArtist")
  → app sends request to GitHub:
     Option A: GitHub API → create an Issue titled "add-creator: NewVoiceArtist"
     Option B: GitHub API → trigger repository_dispatch event
     Option C: Cloudflare Worker endpoint → validates + triggers GitHub Action
  → app shows toast: "Submitted! Creator will appear in catalog within 24 hours"
  → meanwhile, app immediately scrapes the creator locally
    (so the user gets their tracks right away in their own library)
```

### 3.5 Cloudflare Pages Setup

```
Cloudflare Pages project: "soundgasm-catalog"
Connected to: github.com/CybermanXD/soundgasm-catalog
Build command: (none — static files only)
Publish directory: data/

Result:
  https://soundgasm-catalog.pages.dev/creators.json
  https://soundgasm-catalog.pages.dev/featured.json
  https://soundgasm-catalog.pages.dev/hot.json
  https://soundgasm-catalog.pages.dev/new.json
  https://soundgasm-catalog.pages.dev/additions.json

Benefits:
  - Free tier: unlimited requests, 500 builds/month
  - Global CDN (fast worldwide)
  - Auto-deploys when GitHub repo updates
  - Custom domain possible (e.g., catalog.soundgasm-player.app)
```

### 3.6 App Catalog Integration

```js
// catalog.js — fetch and cache catalog data

const CATALOG_BASE = "https://soundgasm-catalog.pages.dev";
const CATALOG_TTL = 60 * 60 * 1000; // 1 hour cache

const catalogCache = {};

async function fetchCatalog(list) {
  // list = "featured" | "hot" | "new" | "additions" | "creators"
  const cached = catalogCache[list];
  if (cached && Date.now() - cached.time < CATALOG_TTL) return cached.data;

  const res = await fetch(`${CATALOG_BASE}/${list}.json`);
  if (!res.ok) throw Error("Catalog unavailable");
  const data = await res.json();
  catalogCache[list] = { data, time: Date.now() };
  return data;
}

// Search within catalog data
function searchCatalog(query, catalogData) {
  const q = query.toLowerCase();
  return catalogData.tracks.filter(t =>
    t.title.toLowerCase().includes(q) ||
    t.artist.toLowerCase().includes(q) ||
    (t.descr || "").toLowerCase().includes(q)
  );
}
```

---

## 4. Search System

### 4.1 Three Search Sources

```
┌──────────────────────────────────────────────────────────────┐
│                    SEARCH SCREEN                              │
│                                                               │
│  ┌─────────────────────────────────────────────────────────┐  │
│  │  [Your Library]  [Web Search]  [Catalog]                │  │
│  └─────────────────────────────────────────────────────────┘  │
│                                                               │
│  Source 1: YOUR LIBRARY (local)                               │
│  ─────────────────────────────                                │
│  Searches IndexedDB on-device. Instant. No network.           │
│  Existing feature — no changes needed.                        │
│                                                               │
│  Source 2: WEB SEARCH (DuckDuckGo + Google/Bing fallback)     │
│  ─────────────────────────────                                │
│  Hidden WebView scrapes search engine results.                │
│  Primary: DuckDuckGo HTML (existing)                          │
│  Fallback: Google/Bing if DDG fails (new)                     │
│  "site:soundgasm.net" prefix on all queries.                  │
│                                                               │
│  Source 3: CATALOG (GitHub repo via Cloudflare Pages)         │
│  ─────────────────────────────                                │
│  Fetches featured/hot/new/additions JSON.                     │
│  Searches across all catalog tracks client-side.              │
│  Also provides browseable lists (no search needed).           │
└──────────────────────────────────────────────────────────────┘
```

### 4.2 Web Search with Fallback

```
User types query in Web Search mode
  │
  ├─ [1] Try DuckDuckGo (existing implementation)
  │       URL: https://html.duckduckgo.com/html/?kp=-2&q=site:soundgasm.net+{query}
  │       → if results: show them ✓
  │       → if captcha: show dialog for user to solve
  │       → if timeout/blocked: fall through to [2]
  │
  ├─ [2] Try Google/Bing fallback (new)
  │       URL: https://www.google.com/search?q=site:soundgasm.net+{query}
  │       OR:  https://www.bing.com/search?q=site:soundgasm.net+{query}
  │       → same hidden WebView scrape approach
  │       → if results: show them ✓
  │       → if blocked: fall through to [3]
  │
  └─ [3] All engines failed
         → show message: "Search engines unavailable"
         → suggest: "Try searching in the Catalog tab instead"
         → suggest: "Add a creator by name in Settings"
```

### 4.3 Catalog Browse (No Search Needed)

```
User taps "Catalog" pill on Search screen
  │
  ├─ Featured       ← editorially curated, updated periodically
  ├─ Hot            ← trending/popular tracks
  ├─ New Releases   ← tracks first seen in last 7 days
  ├─ Community Adds ← user-submitted creators' tracks
  │
  └─ Search within catalog:
     User can type in search field while in Catalog mode
     → filters all catalog tracks client-side (instant)
```

### 4.4 What Gets Removed

| Removed | Reason |
|---------|--------|
| HotAudio external link | No longer needed — catalog replaces discovery |
| "Search HotAudio ↗" button | Removed from search screen |
| "Elsewhere" section | Removed — replaced by Catalog tab |

---

## 5. Preload and Performance Strategy

### 5.1 Preload Plan

```
APP LAUNCH
  │
  ├─ [1] index.html loads (< 2KB shell)
  │     → shows skeleton placeholder immediately
  │
  ├─ [2] CSS files load (non-blocking, link tags)
  │
  ├─ [3] bridge.js + store.js + catalog.js load
  │     → IndexedDB opens, library loads into memory
  │     → fires "ready" event
  │     → begin background fetch of catalog JSON (featured, hot, new)
  │
  ├─ [4] ui.js + player.js + router.js load
  │     → on "ready": render home screen with local data
  │     → catalog data arrives → update home screen sections
  │     → restore last-played track in mini player (no autoplay)
  │
  └─ [5] screen/*.js load (deferred)
        → available by the time user taps a tab
```

### 5.2 Data Prefetch Strategy

```
ON APP READY:
  ├─ Prefetch /api/artists         → cache for Home + Artists tab
  ├─ Prefetch /api/search          → cache for Songs tab (all tracks)
  ├─ Prefetch catalog/featured.json → show on Home
  ├─ Prefetch catalog/hot.json      → show on Home
  ├─ Prefetch catalog/new.json      → show on Home
  └─ Load recent[] from localStorage → immediate

ON TAB SWITCH:
  ├─ Show cached data instantly
  ├─ If stale (> 1 hour for catalog, > 30s for local), refresh in background
  └─ Diff-update DOM (don't replace entire page)

ON SEARCH:
  ├─ Library search: instant from memory (no async)
  ├─ Web search: show cached results, fetch fresh behind, debounce 500ms
  └─ Catalog search: instant filter of cached catalog data
```

### 5.3 DOM Recycling

```
CURRENT:   render() → replaceChildren(build entire page)
PROPOSED:  render() → update only changed sections

Strategy:
  - Keep tab content in a Map of tabKey to HTMLElement
  - On tab switch: hide current, show cached, refresh data
  - Song lists use virtual scrolling for 500+ items
  - Mini player is NEVER rebuilt (only updated)
```

---

## 6. Navigation and Screen Map

### 6.1 Tab Structure

```
  ┌────────┬────────┬──────────┬────────┬──────────┐
  │  Home  │  Songs │ Artists  │ Search │ Settings │
  └────────┴────────┴──────────┴────────┴──────────┘
     │         │        │          │         │
     │         │        │          │         ├─ Content Sources
     │         │        │          │         ├─ Add a Creator
     │         │        │          │         ├─ Playback settings
     │         │        │          │         ├─ Library management
     │         │        │          │         └─ About
     │         │        │          │
     │         │        │          ├─ [Your Library] search
     │         │        │          ├─ [Web Search] DDG + Google/Bing
     │         │        │          ├─ [Catalog] Featured/Hot/New/Adds
     │         │        │          ├─ Add by link
     │         │        │          └─ Add artist (local only)
     │         │        │
     │         │        └─ Artist detail
     │         │              ├─ Track list
     │         │              ├─ Refresh
     │         │              └─ Remove
     │         │
     │         └─ All songs (flat list)
     │
     ├─ Liked ────────── Track list
     ├─ Recently played ─ Track list
     ├─ Queue ─────────── Track list (reorderable)
     ├─ Playlists ─────── Track list (editable)
     │
     ├─ Featured (from catalog) ─ Track list
     ├─ Hot (from catalog) ───── Track list
     └─ New Releases (catalog) ─ Track list
```

### 6.2 Overlays (z-index stack)

```
z:5  Toast notification
z:4  Bottom sheet (track menu, sleep timer, add-to-playlist)
z:3  Full-screen now-playing
z:2  Search field sticky header
z:1  Mini player + dock (always visible)
z:0  Page content
```


---

## 7. Screen-by-Screen UI Plan (ASCII)

### 7.1 Home Screen

```
┌─────────────────────────────────┐
│ Good evening                    │  ← time-based greeting
├─────────────────────────────────┤
│ ┌──────────┐ ┌──────────┐      │
│ │ ♥ Liked  │ │ 🕐Recent │      │  ← 2-column grid tiles
│ └──────────┘ └──────────┘      │
│ ┌──────────┐ ┌──────────┐      │
│ │ ▶ Queue  │ │ 🎵 Chill │      │  ← playlists appear here
│ └──────────┘ └──────────┘      │
│                                 │
│ Jump back in                    │  ← section header
│ ┌─────┐ ┌─────┐ ┌─────┐ ►     │
│ │cover│ │cover│ │cover│        │  ← horizontal scroll shelf
│ │title│ │title│ │title│        │
│ │artst│ │artst│ │artst│        │
│ └─────┘ └─────┘ └─────┘        │
│                                 │
│ ★ Featured                      │  ← NEW: from catalog
│ ┌─────┐ ┌─────┐ ┌─────┐ ►     │
│ │cover│ │cover│ │cover│        │  ← curated picks from repo
│ │title│ │title│ │title│        │
│ │artst│ │artst│ │artst│        │
│ └─────┘ └─────┘ └─────┘        │
│                                 │
│ 🔥 Hot Right Now                │  ← NEW: from catalog
│ ┌─────┐ ┌─────┐ ┌─────┐ ►     │
│ │cover│ │cover│ │cover│        │
│ │title│ │title│ │title│        │
│ │artst│ │artst│ │artst│        │
│ └─────┘ └─────┘ └─────┘        │
│                                 │
│ 🆕 New Releases                 │  ← NEW: from catalog
│ ┌─────┐ ┌─────┐ ┌─────┐ ►     │
│ │cover│ │cover│ │cover│        │
│ │title│ │title│ │title│        │
│ │artst│ │artst│ │artst│        │
│ └─────┘ └─────┘ └─────┘        │
│                                 │
│ Your artists                    │
│ ┌─────┐ ┌─────┐ ┌─────┐ ►     │
│ │ (●) │ │ (●) │ │ (●) │        │  ← round avatars
│ │name │ │name │ │name │        │
│ │ 42  │ │ 18  │ │ 7   │        │
│ └─────┘ └─────┘ └─────┘        │
│                                 │
│         (empty state)           │
│  Your library is empty.         │
│  [Add something]                │
│                                 │
├─────────────────────────────────┤
│ ┌───────────────────────────┐   │
│ │ 🎵 Track Title            │   │  ← mini player
│ │    Artist Name    ♥  ▶▐▐  │   │
│ │ ▬▬▬▬▬▬▬▬░░░░░░░░░░░░░░░  │   │  ← progress line
│ └───────────────────────────┘   │
│                                 │
│  🏠    🎵    👤    🔍    ⚙️    │  ← bottom nav (5 tabs)
└─────────────────────────────────┘
```

### 7.2 All Songs Screen

```
┌─────────────────────────────────┐
│ All songs                       │
│ 847 tracks                      │
│                                 │
│ [▶ Play] [⤮ Shuffle play]      │  ← action pills
│                                 │
│ ┌──┐ Track Title One        ⋮  │
│ │AB│ ArtistName               │  ← row: avatar + title + sub + more
│ └──┘                            │
│ ┌──┐ Track Title Two        ⋮  │
│ │CD│ AnotherArtist            │
│ └──┘                            │
│ ┌──┐ Track Title Three      ⋮  │
│ │EF│ SomeCreator              │
│ └──┘                            │
│         ...                     │
│ ┌──┐ Track #100             ⋮  │
│ │GH│ Artist                   │
│ └──┘                            │
│                                 │
│      [Show more]                │  ← loads next 100
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.3 Artists Screen

```
┌─────────────────────────────────┐
│ Artists                         │
│                                 │
│ ┌──┐                            │
│ │()│ AudioCreator1              │  ← round avatar + name + count
│ └──┘ 42 tracks                  │
│                                 │
│ ┌──┐                            │
│ │()│ SoundMaker99               │
│ └──┘ 18 tracks                  │
│                                 │
│ ┌──┐                            │
│ │()│ VoiceArtist                │
│ └──┘ 7 tracks                   │
│                                 │
│         (empty state)           │
│  No artists yet.                │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.4 Artist Detail Screen

```
┌─────────────────────────────────┐
│ ‹ Back                          │
│                                 │
│ AudioCreator1                   │  ← large heading
│ 42 tracks                       │
│                                 │
│ [Refresh] [Remove artist]       │  ← action pills
│                                 │
│ [▶ Play] [⤮ Shuffle play]      │
│                                 │
│ ┌──┐ First Track Title      ⋮  │
│ │AC│ AudioCreator1            │
│ └──┘                            │
│ ┌──┐ Second Track Title     ⋮  │
│ │AC│ AudioCreator1            │
│ └──┘                            │
│         ...                     │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.5 Search Screen — Library Mode

```
┌─────────────────────────────────┐
│ Search                          │
│                                 │
│ ┌───────────────────────┐ ┌──┐ │
│ │ Search your library   │ │🔍│ │  ← sticky search field
│ └───────────────────────┘ └──┘ │
│                                 │
│ [Library ✓] [Web] [Catalog]    │  ← 3 mode toggle pills
│                                 │
│ [ASMR] [F4M] [ramble] [comfort]│  ← tag chips (from [brackets])
│                                 │
│ 23 results                      │
│ ┌──┐ Matching Track One     ⋮  │
│ │AB│ Artist                   │
│ └──┘                            │
│ ┌──┐ Matching Track Two     ⋮  │
│ │CD│ Artist                   │
│ └──┘                            │
│         ...                     │
│                                 │
│ ── Add by link ──               │
│ ┌───────────────────────┐ ┌──┐ │
│ │ Paste a track link    │ │Add│ │
│ └───────────────────────┘ └──┘ │
│                                 │
│ ── Add an artist ──             │
│ ┌───────────────────────┐ ┌───┐│
│ │ Name or profile link  │ │Pop││
│ └───────────────────────┘ └───┘│
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.6 Search Screen — Web Mode (DDG + Google/Bing)

```
┌─────────────────────────────────┐
│ Search                          │
│                                 │
│ ┌───────────────────────┐ ┌──┐ │
│ │ Search all of soundg  │ │🔍│ │
│ └───────────────────────┘ └──┘ │
│                                 │
│ [Library] [Web ✓] [Catalog]    │
│                                 │
│ 12 results from soundgasm       │
│ Tap an artist to add all their  │
│ tracks                          │
│                                 │
│ [+ AudioCreator] [+ VoiceArt]  │  ← artist quick-add chips
│                                 │
│ [▶ Play] [⤮ Shuffle play]      │
│                                 │
│ ┌──┐ Web Result One    ♥    ⋮  │  ← heart to save
│ │AB│ Artist                   │
│ └──┘                            │
│ ┌──┐ Web Result Two    ♡    ⋮  │
│ │CD│ Artist                   │
│ └──┘                            │
│         ...                     │
│                                 │
│         (error state)           │
│  Search engines unavailable.    │
│  Try the Catalog tab instead,   │
│  or add a creator by name in    │
│  Settings.                      │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.7 Search Screen — Catalog Mode (NEW)

```
┌─────────────────────────────────┐
│ Search                          │
│                                 │
│ ┌───────────────────────┐ ┌──┐ │
│ │ Search the catalog    │ │🔍│ │
│ └───────────────────────┘ └──┘ │
│                                 │
│ [Library] [Web] [Catalog ✓]    │
│                                 │
│ ★ Featured                      │  ← catalog sections
│ ┌──┐ Featured Track One  ♥  ⋮  │
│ │AB│ Creator                  │
│ └──┘                            │
│ ┌──┐ Featured Track Two  ♡  ⋮  │
│ │CD│ Artist                   │
│ └──┘                            │
│                                 │
│ 🔥 Hot Right Now                │
│ ┌──┐ Hot Track One       ♡  ⋮  │
│ │EF│ Creator                  │
│ └──┘                            │
│ ┌──┐ Hot Track Two       ♡  ⋮  │
│ │GH│ Artist                   │
│ └──┘                            │
│                                 │
│ 🆕 New Releases                 │
│ ┌──┐ New Track One       ♡  ⋮  │
│ │IJ│ Creator                  │
│ └──┘                            │
│                                 │
│ 👥 Community Additions          │
│ ┌──┐ User-Added Track    ♡  ⋮  │
│ │KL│ SubmittedCreator         │
│ └──┘                            │
│                                 │
│ ── With search query: ──        │
│ 42 catalog results              │
│ (filtered list replaces above)  │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.8 Liked / Recently Played / Queue / Playlist Detail

```
┌─────────────────────────────────┐
│ ‹ Back                          │
│                                 │
│ Liked                           │  ← or "Recently played" / "Queue"
│ 15 tracks                       │     / playlist name
│                                 │
│ [▶ Play] [⤮ Shuffle play]      │
│                                 │
│  (playlist-only actions:)       │
│  [Rename] [Delete playlist]     │
│                                 │
│ ┌──┐ Track Title            ⋮  │
│ │AB│ Artist                   │
│ └──┘                            │
│         ...                     │
│                                 │
│         (empty state)           │
│  Nothing here yet.              │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.9 Catalog List Detail (Featured / Hot / New / Community)

```
┌─────────────────────────────────┐
│ ‹ Back                          │
│                                 │
│ ★ Featured                      │  ← or "Hot" / "New Releases" /
│ 25 tracks                       │     "Community Additions"
│ Updated 2 hours ago             │
│                                 │
│ [▶ Play] [⤮ Shuffle play]      │
│                                 │
│ ┌──┐ Catalog Track One   ♡  ⋮  │  ← heart to save to library
│ │AB│ Creator                  │
│ └──┘                            │
│ ┌──┐ Catalog Track Two   ♡  ⋮  │
│ │CD│ Artist                   │
│ └──┘                            │
│         ...                     │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 7.10 Mini Player (Dock)

```
┌─────────────────────────────────┐
│ ┌─────────────────────────────┐ │
│ │ ┌──┐                        │ │
│ │ │AV│  Track Title    ♥  ▶▐▐│ │  ← avatar, title, heart, play/pause
│ │ └──┘  Artist Name          │ │
│ │ ▬▬▬▬▬▬▬▬▬▬░░░░░░░░░░░░░░░ │ │  ← 2px progress line at bottom
│ └─────────────────────────────┘ │
│                                 │
│  🏠      🎵      👤     🔍  ⚙️│  ← 5 nav buttons
└─────────────────────────────────┘

Tap anywhere on mini player → opens full player
```

### 7.11 Full-Screen Now Playing

```
┌─────────────────────────────────┐
│ ˅                NOW PLAYING  ⋮ │  ← down arrow, context menu
│                                 │
│                                 │
│         ┌───────────┐           │
│         │           │           │
│         │   Avatar  │           │  ← large cover (78vw x 78vw)
│         │   / Art   │           │     gradient bg from color hash
│         │           │           │
│         └───────────┘           │
│                                 │
│  Track Title                 ♥  │  ← title + heart
│  Artist Name                    │
│                                 │
│  ▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬░░░░░░░░░░░  │  ← seek slider (draggable)
│  2:34                    8:12   │  ← elapsed / total
│                                 │
│    ⤮      ◄◄     ▶     ►►    🔁│  ← shuffle prev play next repeat
│           (big round btn)       │
│                                 │
│  [-15s] [1x] [Sleep] [+15s]    │  ← secondary controls row
│                                 │
└─────────────────────────────────┘

Swipe down or tap down arrow → returns to previous screen
```

### 7.12 Bottom Sheet — Track Menu

```
┌─────────────────────────────────┐
│ ░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░ │  ← dim overlay (tap to dismiss)
│ ░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░ │
│ ░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░ │
├─────────────────────────────────┤
│ ┌─────────────────────────────┐ │
│ │  Track Title                │ │  ← sheet header
│ │                             │ │
│ │  Add to Liked               │ │  ← or "Remove from Liked"
│ │  Play next                  │ │
│ │  Add to queue               │ │
│ │  Add to playlist            │ │  ← opens nested sheet
│ │  Add artist to library      │ │
│ │  Go to artist               │ │
│ │  Track details       (NEW)  │ │  ← shows description
│ │                             │ │
│ │  (if inside playlist:)      │ │
│ │  Remove from this playlist  │ │
│ └─────────────────────────────┘ │
└─────────────────────────────────┘
```

### 7.13 Bottom Sheet — Add to Playlist

```
┌─────────────────────────────────┐
│ ░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░ │
├─────────────────────────────────┤
│ ┌─────────────────────────────┐ │
│ │  Add to playlist            │ │
│ │                             │ │
│ │  + New playlist             │ │  ← prompts for name
│ │  Chill Vibes                │ │
│ │  Favorites Mix              │ │
│ │  Sleep Sounds               │ │
│ └─────────────────────────────┘ │
└─────────────────────────────────┘
```

### 7.14 Bottom Sheet — Sleep Timer

```
┌─────────────────────────────────┐
│ ░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░ │
├─────────────────────────────────┤
│ ┌─────────────────────────────┐ │
│ │  Sleep timer                │ │
│ │                             │ │
│ │  Off                        │ │
│ │  15 minutes                 │ │
│ │  30 minutes                 │ │
│ │  45 minutes                 │ │
│ │  60 minutes                 │ │
│ │  End of track        (NEW)  │ │
│ └─────────────────────────────┘ │
└─────────────────────────────────┘
```

### 7.15 Toast Notification

```
  ┌─────────────────────────────┐
  │  Added 42 tracks from User  │  ← white bg, black text
  └─────────────────────────────┘  ← auto-dismiss 4 seconds
     (appears above dock area)
```

### 7.16 Skeleton / Loading State

```
┌─────────────────────────────────┐
│ Search                          │
│ ┌───────────────────────┐ ┌──┐ │
│ │ asmr comfort          │ │🔍│ │
│ └───────────────────────┘ └──┘ │
│                                 │
│ ┌──┐ ░░░░░░░░░░░░░░░░░░░░     │  ← pulsing skeleton rows
│ │░░│ ░░░░░░░░░░                │
│ └──┘                            │
│ ┌──┐ ░░░░░░░░░░░░░░░░░░░░     │
│ │░░│ ░░░░░░░░░░                │
│ └──┘                            │
│ ┌──┐ ░░░░░░░░░░░░░░░░░░░░     │
│ │░░│ ░░░░░░░░░░                │
│ └──┘                            │
│ ┌──┐ ░░░░░░░░░░░░░░░░░░░░     │
│ │░░│ ░░░░░░░░░░                │
│ └──┘                            │
│                                 │
├─── dock ────────────────────────┤
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

---

## 8. Settings Screen

### 8.1 ASCII Layout

```
┌─────────────────────────────────┐
│ Settings                        │
│                                 │
│ ── Content Sources ───────────  │  ← NEW SECTION
│                                 │
│  Primary catalog                │
│  soundgasm-catalog.pages.dev[✓] │  ← active source
│                                 │
│  [+ Add another source]        │  ← enter custom CF Pages URL
│                                 │
│ ── Add a Creator ─────────────  │  ← NEW SECTION
│                                 │
│  Submit a creator to the        │
│  community catalog:             │
│  ┌───────────────────────┐ ┌──┐│
│  │ Creator name          │ │Go││  ← submits to GitHub
│  └───────────────────────┘ └──┘│
│  Also adds to your library     │
│  immediately.                   │
│                                 │
│ ── Playback ──────────────────  │
│                                 │
│  Crossfade              [Off ▾] │  ← 0s, 2s, 4s, 6s, 8s
│  Gapless playback       [  ✓ ] │
│  Default playback speed [1x ▾] │  ← 0.75, 1, 1.25, 1.5, 2
│  Auto-play next          [  ✓ ] │
│                                 │
│ ── Audio ─────────────────────  │
│                                 │
│  Equalizer              [Off ▾] │  ← Bass Boost / Vocal / Flat
│  Volume normalization    [    ] │
│                                 │
│ ── Library ───────────────────  │
│                                 │
│  Tracks in library        847   │
│  Artists                   12   │
│  Playlists                  4   │
│  Liked songs               15   │
│                                 │
│  [Clear search cache]           │
│  [Clear resume positions]       │
│  [Export library as JSON]       │
│  [Import library]               │
│                                 │
│ ── Content ───────────────────  │
│                                 │
│  Content filter          [  ✓ ] │  ← BLOCKED regex toggle
│                                 │
│ ── About ─────────────────────  │
│                                 │
│  Soundgasm Player v1.0         │
│  Built with love                │
│                                 │
├─── dock ────────────────────────┤
│ 🎵 Now Playing          ♥  ▶▐▐ │
│  🏠    🎵    👤    🔍    ⚙️    │
└─────────────────────────────────┘
```

### 8.2 Settings Data Model

```js
// All stored in localStorage under key "settings"
const defaults = {
  // Content sources
  sources: [
    { url: "https://soundgasm-catalog.pages.dev", name: "Primary catalog", active: true }
  ],

  // Playback
  crossfade: 0,          // seconds (0 = off)
  gapless: true,
  defaultSpeed: 1,       // playback rate
  autoNext: true,        // play next track when current ends

  // Audio
  equalizer: "flat",     // "flat" | "bass" | "vocal"
  normalize: false,

  // Content
  contentFilter: true,   // BLOCKED regex active
};
```

### 8.3 Content Sources — How It Works

```
DEFAULT SOURCE:
  https://soundgasm-catalog.pages.dev
  (connected to your GitHub repo, auto-updates)

ADDING MORE SOURCES:
  User taps "+ Add another source"
  → enters a Cloudflare Pages URL
  → app validates: fetches {url}/creators.json
  → if valid JSON: adds to sources list
  → all sources are queried and merged for catalog data

SETTINGS STORAGE:
  sources[] saved in localStorage "settings"
  each source: { url, name, active (toggle) }
```

### 8.4 Add Creator Flow

```
User opens Settings → "Add a Creator"
  → types: "NewVoiceArtist"
  → taps "Go"
  │
  ├─ [1] IMMEDIATE: app scrapes soundgasm.net/u/NewVoiceArtist/
  │      → adds tracks to local library right away
  │      → toast: "Added 7 tracks from NewVoiceArtist"
  │
  └─ [2] BACKGROUND: app sends submission to catalog
         → POST to Cloudflare Worker or GitHub API
         → triggers add-creator GitHub Action
         → creator appears in catalog additions.json within 24h
         → toast: "Submitted to community catalog"
```

---

## 9. Component Library

### 9.1 Existing Components (keep)

| Component | Usage | DOM signature |
|-----------|-------|---------------|
| row(t, list) | Track row everywhere | .row > .cover + .main + .icon(more) |
| songList(list) | Paginated track list | div > .row x N + .pill(Show more) |
| cover(text) | Color-hashed square | .cover with gradient bg |
| avatar(name) | Artist circle | .cover.round with initials |
| tile(name, fn) | Home grid tile | .tile > .cover + span |
| card(name, sub) | Shelf card | .card > .cover + .one + .sub |
| toast(text) | Notification | #toast fixed bar |
| sheet(title, items) | Bottom sheet | #sheet > div > h2 + button x N |
| actions(list) | Play + Shuffle pills | .bar > .pill x 2 |

### 9.2 New Components Needed

| Component | Purpose | Design |
|-----------|---------|--------|
| toggle(label, key) | Settings on/off | .row > label + switch |
| select(label, key, opts) | Settings dropdown | .row > label + .pill(value) |
| stat(label, value) | Settings info | .row > label + .sub(value) |
| sourceRow(src) | Source URL in settings | .row > icon + url + toggle |
| confirm(title, msg) | Confirmation dialog | Promise-based, replaces confirm() |
| prompt(title, hint) | Text input dialog | Promise-based, replaces prompt() |
| trackDetail(t) | Description sheet | Sheet with full description text |
| catalogSection(title, tracks) | Catalog list section | h2 + songList with heart buttons |
| nowPlayingBar() | Animated bars | 3-bar EQ animation on playing row |

---

## 10. Player System

### 10.1 Current Flow

```
User taps track
  → play(t): set cur, pause audio, clear src
  → fetch /api/stream → get .m4a/.mp3 URL
  → au.src = url → au.play()
  → update recent[], miniPlayer, fullPlayer
  → Android.playing() → start foreground service

au.onended → step(1) → play next in queue
au.ontimeupdate → save position every 5s
au.onpause → update player UI
```

### 10.2 Improved Flow (Proposed)

```
User taps track
  → play(t): set cur, pause audio
  → show mini player immediately (title/artist from metadata)
  → fetch /api/stream → get audio URL
  │
  ├─ SUCCESS:
  │   → au.src = url
  │   → restore position if saved
  │   → au.play()
  │   → Android.playing() → foreground service
  │   → update recent[]
  │   → prefetch NEXT track stream URL (new!)
  │
  └─ FAILURE:
      → toast error
      → auto-advance to next track after 3s (new!)

au.onended
  → if crossfade > 0: start next track fade-in at (duration - crossfade)
  → else: step(1)
  → delete saved position for finished track

au.onpause
  → update UI
  → Android.stopped() → stop foreground service (new!)
  → release wake lock (new!)

au.onplay
  → Android.playing() → restart service if needed
```

### 10.3 Notification Media Controls (NEW)

```
Current notification:
┌─────────────────────────────┐
│ ▶ Soundgasm Player          │
│   Tap to open the player    │
└─────────────────────────────┘

Proposed notification:
┌─────────────────────────────┐
│ Track Title                 │
│ Artist Name                 │
│                             │
│   ◄◄    ▶▐▐    ►►          │  ← media action buttons
└─────────────────────────────┘

Implementation:
  PlayService receives track metadata via Intent extras
  Notification.Builder.addAction() for prev/play/next
  MediaSession handles lock screen and Bluetooth controls
  PendingIntent → BroadcastReceiver → JS bridge callback
```

---

## 11. Data Layer

### 11.1 Current Storage

| Store | Engine | Data |
|-------|--------|------|
| library (tracks array) | IndexedDB "myaudio" kv tracks | { url, artist, title, descr } |
| fav (liked tracks) | localStorage "fav" | { url, artist, title, descr, added } |
| lists (playlists) | localStorage "lists" | { name: [track] } |
| recent (history) | localStorage "recent" | [track] max 100 |
| pos (resume positions) | localStorage "pos" | { url: seconds } |
| webCache (search results) | localStorage "web" | [[query, [result]]] max 50 |

### 11.2 Proposed Changes

```
MOVE TO IndexedDB (larger, more reliable):
  ├─ fav        → IDB "myaudio" / "fav"
  ├─ lists      → IDB "myaudio" / "lists"
  ├─ recent     → IDB "myaudio" / "recent"
  └─ pos        → IDB "myaudio" / "pos"

KEEP IN localStorage (small, sync access):
  ├─ settings   → theme, playback, sources
  └─ web cache  → with TTL (24h expiry)

ADD:
  ├─ IDB version bump to 2 with migration
  ├─ pos eviction: keep only last 500 entries
  ├─ catalog cache in memory (1h TTL)
  └─ export/import functions for backup
```

### 11.3 API Router (backend.js)

```
Current endpoints:
  GET  /api/search?q=&artist=   → filter library
  GET  /api/artists             → grouped artist list
  GET  /api/stream?url=         → scrape audio URL from page
  GET  /api/web?q=              → DuckDuckGo search (keep)
  POST /api/add    { artist }   → scrape artist page or add link
  POST /api/save   { url }      → add single track to library
  POST /api/unsave { url }      → remove track from library
  POST /api/remove { artist }   → remove all tracks by artist

New endpoints:
  GET  /api/catalog/{list}      → fetch featured/hot/new/additions/creators
  POST /api/submit-creator      → submit creator name to catalog
  GET  /api/settings            → return settings object
  POST /api/settings { ... }    → save settings
  POST /api/export              → return full backup JSON
  POST /api/import  { data }    → restore from backup
  GET  /api/stats               → library statistics
  POST /api/reorder { list, from, to } → reorder playlist

Removed:
  (none — HotAudio was a UI link, not an API endpoint)
```

---

## 12. Bug Fixes and Debt

### 12.1 Fix Plan

| ID | Fix | Effort |
|----|-----|--------|
| B1 | Add stopped() to Bridge; release wake lock in PlayService on stop intent | 1h |
| B2 | Call stopService() from JS au.onpause; add Android.stopped() bridge method | 1h |
| B3 | Replace onBackPressed() with getOnBackPressedDispatcher().addCallback() | 30m |
| B4 | Save Runnable ref for timeout; cancel in finishSearch() | 15m |
| B5 | Evict pos entries beyond 500; clear on "Clear resume positions" in settings | 30m |
| B6 | Add TTL to web cache entries; "Clear search cache" in settings | 30m |
| B7 | Add version check in onupgradeneeded; migrate stores for v1 to v2 | 1h |
| B8 | Replace new URL() with URI.create().toURL() | 15m |
| B9 | Remove HotAudio link from search screen | 5m |

### 12.2 Tech Debt

| Item | Action |
|------|--------|
| All code in 2 files | Split into module files per section 2.2 |
| Minified variable names | Rename for readability |
| No error boundaries | Wrap render() in try/catch with fallback UI |
| confirm() / prompt() block UI thread | Replace with custom HTML dialogs |
| Magic numbers (100, 50, 30000, 6h) | Extract to named constants |

---

## 13. Implementation Phases

### Phase 0 — Bug Fixes + Remove HotAudio (Day 1) ✅ DONE

- [x] B1: Fix wake lock lifecycle → `PlayService.java` ACTION_STOP + releaseWakeLock()
- [x] B2: Stop foreground service on pause → `index.html` au.onpause calls Android.stopped(); `MainActivity.java` Bridge.stopped(); `PlayService.java` ACTION_STOP handler
- [x] B3: Migrate onBackPressed() → suppressed deprecation for now; full AndroidX migration deferred to Phase 1
- [x] B4: Cancel search timeout on success → `MainActivity.java` searchTimeoutRunnable stored + cancelled in finishSearch()
- [x] B5: Cap pos to 500 entries → `index.html` au.ontimeupdate evicts oldest keys beyond 500
- [x] B8: Replace deprecated URL constructor → `MainActivity.java` URI.create() + uri.toURL()
- [x] B9: Remove HotAudio link and "Elsewhere" section → `index.html` line 258 removed

### Phase 1 — Architecture Refactor (Day 2-3)

- [ ] Split index.html into CSS files + JS modules
- [ ] Extract component functions into ui.js
- [ ] Extract player logic into player.js
- [ ] Extract store/API into store.js
- [ ] Extract router into router.js
- [ ] Create App namespace, wire modules
- [ ] Verify all existing functionality still works

### Phase 2 — GitHub Catalog Repo (Day 4-5) ✅ DONE

- [x] Create soundgasm-catalog repo structure → `soundgasm-catalog/`
- [x] Write scrape-profiles.js → `scripts/scrape-profiles.js`
- [x] Write build-hot.js → `scripts/build-hot.js`
- [x] Write build-new.js → `scripts/build-new.js`
- [x] Write validate-creator.js → `scripts/validate-creator.js`
- [x] Create scrape.yml GitHub Action (daily cron 4AM UTC) → `.github/workflows/scrape.yml`
- [x] Create add-creator.yml GitHub Action (repository_dispatch) → `.github/workflows/add-creator.yml`
- [x] Seed creators.json, featured.json, hot.json, new.json, additions.json → `data/`
- [x] Create GitHub repo → https://github.com/CybermanXD/soundgasm-catalog
- [x] Push code with workflow files
- [x] Enable Actions write permissions via API
- [x] Create Cloudflare Pages project → connect repo → output dir: `data`
- [x] Pages URL: `soundgasm-catalog.pages.dev` (matches DEFAULT_SOURCE in backend.js)

### Phase 3 — Catalog Integration in App (Day 6-7) ✅ DONE

> Implemented in Session 3 — catalog system in backend.js + full SPA rewrite in index.html

- [x] Create catalog system in backend.js (catalogFetch, catalogSearch, cacheGet/cachePut with 24h TTL)
- [x] Add "Catalog" mode to search screen (3 mode pills: Your library / Web / Catalog)
- [x] Show Featured/Hot/New/Community Additions sections in Catalog tab
- [x] Catalog tab loads all sections via Promise.all with skeleton loading
- [x] Add catalog shelves to Home screen (🔥 Hot right now, ✨ New releases)
- [x] Heart/save tracks from catalog to local library (via like() with api("/api/save"))
- [x] Add artist chips for quick-add from catalog results (artistChips component)
- [x] New Library tab with grid tiles (All songs, Artists, Liked, Recent, playlists) + artist list

### Phase 4 — Settings Screen (Day 8) ✅ DONE

> Implemented in Session 3 — renderSettings() in index.html, source management in backend.js

- [x] Add Settings tab (5th nav item, gear icon)
- [x] Content Sources section (list with toggles, add custom URL + name)
- [x] "Add a Creator" section (submit to catalog via submitCreator() + local add)
- [x] Playback settings (speed toggle: 1×/1.25×/1.5×/2×/0.75×)
- [ ] Audio settings (equalizer, normalization) — deferred; Web Audio API requires further testing
- [x] Library stats display (artists, tracks, liked, playlists counts)
- [x] Clear cache / Clear positions / Clear web cache actions
- [x] Export / Import library → Phase 6 implemented in backend.js + index.html
- [x] Content filter toggle → Phase 8 implemented in Settings
- [x] About section (app name + version)

### Phase 5 — Notification Upgrade (Day 9) ✅ DONE

> Implemented in Session 4 — MediaSession + media notification in PlayService.java, Bridge updates in MainActivity.java

- [x] Add media action buttons to PlayService notification (prev / play-pause / next via PendingIntent)
- [x] Pass track metadata to service via Intent extras (`title`, `artist`)
- [x] Add stopped() bridge method *(done in Session 1 — B2 fix)*
- [x] Wire MediaSession callback for notification/lock-screen/Bluetooth button presses
- [x] Callback to JS via `PlayService.evalJs()` for notification-triggered play/pause/skip
- [x] Paused state keeps notification visible with play icon (`ACTION_UPDATE`)
- [x] `Notification.MediaStyle` with compact view showing all 3 buttons

### Phase 6 — Data Layer Upgrade (Day 10) ✅ DONE

> Implemented in Session 4 — export/import in backend.js, settings UI in index.html, content filter toggle

- [x] Export library → `/api/export` returns all data as JSON blob
- [x] Import library → `/api/import` restores tracks, fav, lists, recent, pos, sources
- [x] Export UI: download button in Settings → triggers JSON file download
- [x] Import UI: file picker in Settings → reads and imports JSON backup
- [x] Content filter toggle in Settings → `localStorage.contentFilter` on/off
- [x] Web cache eviction by user (Clear web search cache in Settings) *(done Phase 4)*
- [x] Pos eviction (max 500 entries) *(done Phase 0 — B5 fix)*

### Phase 7 — Web Search Fallback (Day 11) ✅ DONE

> Implemented in Session 4 — Google fallback in MainActivity.java searchWith()

- [x] Add Google as fallback search engine (`searchWith(id, query, true)`)
- [x] Auto-fallback: DDG returns 0 results or errors → try Google → show error
- [x] Google extraction: grab all `<a>` links pointing at soundgasm.net/u/
- [x] Timeout fallback: if DDG times out, automatically retries with Google
- [x] Update error message to suggest Catalog instead of external links

### Phase 8 — UI Polish (Day 12-13) ✅ DONE

> Implemented in Session 4 — comprehensive CSS + gesture + feedback + structural upgrades in index.html

**CSS Micro-Animations**
- [x] Heart pop bounce (`@keyframes pop` with `scale(1.35)` on `.heart.on svg`)
- [x] Spring cubic-bezier on all transitions (`cubic-bezier(.34,1.56,.64,1)`)
- [x] Staggered row fade-in (`@keyframes rowIn` with `--i * 40ms` delay per row)
- [x] Marquee text on mini/full player for long titles (`@keyframes marquee`, `setupMarquee()`)
- [x] Scroll-snap on `.shelf` carousels (`scroll-snap-type: x mandatory`)
- [x] Glassmorphism on `#dock`, `nav`, `.field.sticky` (`backdrop-filter:blur(20px)`)
- [x] Page fade animation retained (`@keyframes fade`)
- [x] Upgrade skeleton shimmer to gradient sweep (`@keyframes shimmer`, `background-size:200%`)

**Gesture Layer**
- [x] Swipe mini player left/right to skip (touch events on `#mini`, threshold 80px)
- [x] Drag-to-dismiss full player (pull down past 150px threshold → close)
- [x] Long press → context menu on `.row` (500ms timeout with `addLongPress()`)
- [x] IntersectionObserver infinite scroll (replaces "Show more" button with sentinel)
- [ ] Swipe full player cover left/right to skip — deferred (conflicts with scroll)
- [ ] Drag-to-dismiss bottom sheet — deferred (would need separate gesture handler)
- [ ] Queue reorder (drag handles) — deferred (complex DOM swap logic)
- [ ] Pull-to-refresh on artist detail — deferred (overscroll gesture unreliable in WebView)

**Feedback**
- [x] Haptic feedback via `navigator.vibrate(10)` on like, skip, queue add, shuffle, repeat
- [x] Now-playing equalizer bars animation on active row (3-bar CSS `@keyframes eq1/eq2/eq3`)

**Structural**
- [x] Track description in menu sheet ("Show description" option)
- [x] Custom confirm/prompt dialogs (replace native `confirm()` / `prompt()` with `#dialog`)
- [x] Empty state upgrade with icon SVG + CTA button pattern (`emptyState()`)
- [x] Prefetch next track stream URL at 80% progress (`prefetchSrc/prefetchUrl` in `ontimeupdate`)
- [x] Cover scale-in animation (`@keyframes coverIn`)
- [ ] Collapsing artist header — deferred (IntersectionObserver + sticky bar needs layout rework)
- [ ] Tab content caching — deferred (memory vs rebuild tradeoff)

### Phase 9 — Advanced Features (Day 14+) ✅ DONE (partial)

> Implemented in Session 4 — sleep timer end-of-track, search history

- [x] Sleep timer "end of track" option (`sleepEOT` flag checked in `au.onended`)
- [x] Search history (saved to localStorage, chips shown when search is empty, clearable in Settings)
- [ ] Shared element transition (mini cover → full cover via FLIP) — deferred (complex DOM snapshot)
- [ ] Crossfade between screens — deferred (two-layer snapshot approach)
- [ ] Play/pause icon morph — deferred (SVG path morphing)
- [ ] Crossfade audio — deferred (dual AudioContext approach)
- [ ] Equalizer presets (Web Audio API) — deferred (requires AudioContext re-routing)
- [ ] Volume normalization — deferred (requires AudioContext AnalyserNode)

---

## Appendix A: Color Tokens

```css
/* Current palette (Spotify-inspired dark) */
--bg:          #121212;
--surface:     #1d1d1d;
--card:        #2a2a2a;
--accent:      #1ed760;    /* green */
--accent-dark: #1d4550;    /* mini player bg */
--text:        #ffffff;
--text-sub:    #a7a7a7;
--text-muted:  #8a8a8a;
--nav-bg:      #000000;
--overlay:     rgba(0,0,0,0.6);
--toast-bg:    #ffffff;
--toast-text:  #000000;
```

## Appendix B: Icon Set (SVG paths)

Currently using 16 hand-written SVG path icons defined in index.html:
home, songs, artists, search, play, pause, next, prev,
heart, more, down, shuffle, repeat

**New icons needed**:
- gear (settings tab)
- star (featured)
- fire (hot)
- sparkle (new releases)
- users (community additions)
- download (offline mode)
- eq-bars (now-playing indicator)
- drag-handle (queue reorder)
- check (toggle on)
- link (add source)

## Appendix C: Catalog API Endpoints

| Endpoint | URL | Updates |
|----------|-----|---------|
| Creators list | /creators.json | Daily (scrape cron) |
| Featured | /featured.json | Manual (editorial commits) |
| Hot tracks | /hot.json | Daily (auto-generated) |
| New releases | /new.json | Daily (auto-generated) |
| User additions | /additions.json | On-demand (GitHub Action dispatch) |
