# Port the Node API to Kotlin and wire it into the Android UI

## Context

The Android app (`apps/android`, branch `feat/android`) has every screen built (75 Figma frames), but all catalogue data
comes from in-memory fakes (`data/fake/FakeRepositories.kt`, `FakeCatalog`). The real scrapers live in the Node backend
(`web/backend-express`), which the web app uses and **must keep working unchanged**. The decision in PLAN.md (§10, "Changed")
is native Kotlin: every scraper rewritten in Kotlin and run **on the phone** (no server, no computer).

The Kotlin modules already exist as empty scaffolds: `:core` (only `SourceId.kt` + `Fixtures` test helper), `:services`,
and `:source-{asmrone,hasmr,jasmr,jnet,threehentai,javdatabase,javguru}` (build files only). Kotlin tests can already read
the Node test fixtures (`echoFixtures=../../web/backend-express/tests/fixtures`, `Fixtures.read(source, file)`).

Decisions (from the user):
- Copy **all** catalogue/stream APIs to Kotlin; **keep the Node API** (nothing removed from `web/`).
- Hentai = **hanime catalogue + hentaibros videos**. That backend exists on `main` (not yet on `feat/android`):
  `extension/hanime/*`, `extension/hentaibros/*`, `services/hanime/*`, fixtures `tests/fixtures/hanime/*`, design in `docs/HANIME.md`.
- Include **asmr.one title translation**. Exclude: asmr.one login/server playlists (local Room playlists already work) and
  AI subtitles/Whisper (PLAN.md Phases 5–6).

Outcome: every screen shows live data from the real sites, audio plays in the background with lock-screen controls,
3.7 / H.11 play real streams, all with the same rate limits, back-off and content rules as Node, verified by the same
fixtures.

---

## Architecture

```
 :app  ── ViewModels (unchanged) ── AppContainer picks FAKE or REAL repositories
   │
 :data ── repository interfaces (UI models) ── fake/ (kept)  +  remote/ (NEW adapters: core models → UI models)
   │                                                               │
 :services  AsmrService(SourceRouter) · MangaService · JavService · JavStreamService · HanimeService · Translator
   │
 :source-<id>  client (HTTP lane) + parsers + mappers, one module per site (+ NEW :source-hanime, :source-hentaibros)
   │
 :core  OkHttp client, HostLane (mutex + gap), LruCache, BlockBackoff, Cloudflare check, allow-lists, ContentRules,
        HLS helpers, SourceError, domain models (music, manga, jav, hanime), SourceId/Section
```

Rules carried over from Node, word for word: honest `EchoASMR/1.0` user agent (jasmr keeps its Chrome UA, as in Node),
one request at a time per site with the Node gaps, the Node cache TTLs, `BlockBackoff` 15 min doubling to 2 h on
403/429/503/Cloudflare, path allow-lists (hasmr honeypots, javdatabase, javguru), **never bypass Cloudflare**,
content rules → 451 (`ErrorKind.BLOCKED`).

Mapping of errors (Node → Kotlin `SourceError` → UI `ErrorKind`): network/timeout → OFFLINE · 404 → NOT_FOUND ·
451 → BLOCKED · 503 upstream / back-off → BUSY · "no video" → NO_VIDEO · 501 not supported → feature hidden.

`:data` gains `implementation(project(":services"))` and a `remote/` package. UI models stay owned by `:data`
(design.md §9.3a); adapters map core models into them, so ViewModels and screens don't change shape.

---

## Phase 0 · Sync branches and groundwork

1. Merge `main` into `feat/android` (13 commits: hanime/hentaibros backend + fixtures + `docs/HANIME.md`, and edits to
   jav/manga/limits/issued-urls). Run `cd web/backend-express && npm test` — must stay green (Node untouched otherwise).
2. `:core` `SourceId`: add `HANIME("hanime", HENTAI, hasFixtures = true)` and `HENTAIBROS("hentaibros", HENTAI, …)`;
   `Section` gains `HENTAI` (design.md §14 Q5). Update `FixturesTest`.
3. `settings.gradle.kts`: add `:source-hanime` (`sources/hanime`), `:source-hentaibros`; add both to `:services` deps.
4. Record missing fixtures with the Node live tests' URLs (one-time, kept in `web/backend-express/tests/fixtures`, so
   Node tests can use them too): `hentaibros/post-sitemap.xml`, `hentaibros/episode-*.html`, `hanime/title-*.html`
   with storyboard. asmr.one keeps its inline JSON builders → port `tests/helpers/asmr-fixtures.ts` to a Kotlin test helper.
5. **Parity goldens (new, Node-side, additive only):** a script `web/backend-express/scripts/dump-goldens.ts` runs each
   TS parser over each fixture and writes `tests/goldens/<source>/<fixture>.json`. Kotlin parser tests assert their
   output equals the golden JSON. When a site changes: re-record the fixture, regenerate goldens, fix both scrapers
   (DEVELOPMENT.md rule).
6. CI: one job runs `npm test` (web) and `./gradlew test` (android); both read the same fixtures/goldens.

Done when: `npm test` and `./gradlew test` pass; new modules compile empty.

## Phase 1 · `:core` foundation

Port `web/backend-express/src/lib/*` and shared models.

| Node | Kotlin (`core/src/main/kotlin/app/echo/core/…`) |
|---|---|
| `lib/http-client.ts` (undici Agent, redirects, timeouts) | `http/EchoHttp.kt`: one shared `OkHttpClient` (UA interceptor, gzip, timeouts from `limits.ts`, IPv6-first not needed), `HttpCall` returning body + headers; per-source builders (javguru: `followRedirects(false)`) |
| `lib/mutex.ts` + per-client gap | `http/HostLane.kt`: `Mutex` + min gap + `Clock` |
| `lib/lru-cache.ts` | `cache/LruCache.kt` (size + TTL) |
| `lib/block-backoff.ts` | `http/BlockBackoff.kt` (15 min ×2 → 2 h) |
| Cloudflare checks (clients) | `http/Cloudflare.kt`: `Just a moment`, `challenge-form`, `cf-chl-widget`, `cf-mitigated: challenge`; **not** `challenge-platform` (JAV.md §3.10) |
| `lib/content-rules.ts` | `rules/ContentRules.kt` |
| `lib/hls.ts` | `hls/Hls.kt`: master/variant detection, `#EXTINF` sum (jasmr duration) — no URI rewriting (phone plays directly, no proxy) |
| `models/errors.ts` | `SourceError` sealed class |
| `config/limits.ts` | `Limits.kt` (every gap/TTL/timeout constant, same numbers) |
| `models/echo/*`, `manga.ts`, `jav.ts`, `hanime.ts` | `model/{music,manga,jav,hanime}/*.kt` (`@Serializable`), incl. `StreamRequest(url, headers, type: PROGRESSIVE/HLS, startMs?, endMs?)` |

Tests (JUnit 5, MockWebServer): port `tests/unit/{hls,stores,…}` cases for cache/backoff/lane; new tests for lane gap
ordering, back-off doubling, Cloudflare detection, allow-list rejection without a request.

## Phase 2 · Wiring scaffold (no real data yet)

- **Catalogue switch:** `AppContainer` chooses `CatalogMode.FAKE | REAL` (DataStore key, debug toggle on S.11 About,
  default FAKE until Phase 7). Screenshot tests, `NavigationTest` and `androidTest` (`EchoUiTest`) force FAKE so they never
  hit the network.
- **Repository additions** (`data/repository/CatalogRepositories.kt`), implemented in fakes too:
  - `AsmrRepository.stream(trackId): Load<StreamRequest>`; `MangaRepository.pages(galleryId): Load<List<PageImage>>`;
    `JavRepository.stream(movieId): Load<VideoStream>`; `HentaiRepository.stream(id, episode)`, `details(id)`
    (storyboard, alt names, badges), `filtered(filter, page)`; JAV idol filters (3.8 sheet) and manga index pages.
  - Active-source routing inside `RemoteAsmrRepository` (reads `settings.lastSourceId`; detail calls route by id prefix
    `jasmr:` / `jnet:` / `hasmr:`, like `source-router.ts`), so screens keep calling `home(tab)`, `search(q)`.
- **Model gaps:** `Gallery.pages`, `Movie.dvdId/kind/slug`, `HentaiTitle.storyboard`, `Track.startMs/endMs`
  (chapters in one file), `Track.sourceId` already exists.
- **Images:** Coil 3 with the shared OkHttp (`coil-network-okhttp`, already in the catalog). Cover composables in
  `:designsystem` show `AsyncImage` when a URL is set, grey placeholder while loading / on error (unchanged look in fakes).
- **Disk cache:** OkHttp `Cache` (50 MB) in `cacheDir`; S.6 Storage "Clear cache" clears it.

## Phase 2.5 · Room v2: chapter offsets on saved tracks

jasmr and jnet tracks are chapters of one long file (`Track.startMs/endMs`, Phase 2). Every table that saves a track
keeps them, so a chapter saved to a playlist, liked, queued or resumed from Continue plays from the right place.

- `TrackFields` (embedded in `playlist_track`, `queue_item`, `liked_track` as `t_…`) and `history_listen` gain nullable
  `startMs`, `endMs`. `EchoDatabase` version 2, `MIGRATION_1_2` adds the eight columns; old rows read as whole files.
- Schema exported to `data/schemas/…/2.json` (committed, as `1.json`).
- `MigrationTest` (Robolectric): builds a real v1 database from `1.json`, fills every track table, opens it with the
  current Room (which validates the migrated schema), checks the rows; and a chapter round-trips through playlists and
  liked tracks. Every later schema change adds a migration and a case here.

## Phase 3 · ASMR (asmr.one, japaneseasmr.com, jasmr.net, hentaiasmr.moe) + real audio

Order = easiest first.

| Step | Node source | Kotlin module | Tests ported |
|---|---|---|---|
| 3a | `extension/jnet/*` (JSON API, zod schemas, JSON-in-JSON fields, offsets from `track.length`) | `:source-jnet` | `unit/jnet` (10) on `fixtures/jnet/*.json` |
| 3b | `extension/hasmr/*` (Jsoup, allow-list, honeypot, mp3 regex, Referer) | `:source-hasmr` | `unit/hasmr` (12) on 5 HTML fixtures |
| 3c | `extension/jasmr/*` (Jsoup, 10 s gap, m3u8 in page, chapters `data-index/value`, in-memory search map) | `:source-jasmr` | `unit/jasmr-parsers` (21), `jasmr-client` (5), `integration/jasmr` (9) |
| 3d | `extension/asmrone/*` (REST JSON, mirror setting, media tree, VTT/LRC lyrics, related, tags) | `:source-asmrone` | `unit/lyrics-and-tree` (13), `integration/extension` (16) |
| 3e | `translation/*` + jasmr `TitleTranslator` (batch Google gtx) | `:services` `Translator` | `unit/text-and-translation` (16); S.2 toggle |
| 3f | `extension/source-router.ts` | `:services` `AsmrService` | `unit/source-router` (6) |

UI wiring (`data/remote/RemoteAsmrRepository.kt`): 1.1 Home shelves, 1.2 suggestions (`quickSearch`), 1.3 results,
1.4 feed (Popular/New/Recommended where supported; others hide), 1.5 work + tracks + related, 1.6 artist/circle,
1.10 lyrics (asmr.one only; others show "No lyrics"), 1.12 local playlists unchanged. Unsupported features (Node 501)
→ section hides that tab/shelf.

**Real audio player** (`app/.../player/`): `PlaybackService : MediaSessionService` with one `ExoPlayer` (music audio
attributes, becoming-noisy), manifest `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, service with
`foregroundServiceType="mediaPlayback"`. `Media3PlayerController` implements the existing `PlayerController` over a
`MediaController`: resolves `stream(track)` lazily per item (next item resolved ahead, PLAN.md §10.3), chapters via
`MediaItem.ClippingConfiguration(start, end)`, headers via `DefaultHttpDataSource` per item (reuse the Theater pattern
in `feature/shared/theater/Theater.kt` `mediaSource()`), queue ops → `moveMediaItem/removeMediaItem`, sleep timer kept
in our code. Apply S.9: default speed, skip length, resume, "count as finished". `FakePlayerController` stays for tests/FAKE.

Done when: each ASMR source browses, searches, opens a work and plays with screen off + lock-screen controls.

## Phase 4 · Manga (3hentai)

- `:source-threehentai`: `api/threehentai.client.ts` (1 s gap, TTLs 5 min/1 h/24 h), `parsers/{gallery (reader JSON via
  brace-matching + fallback info page), listing, index-page}`, page/thumb/cover URL builders (`j/w/p/g` ext).
- `:services` `MangaService`: `services/manga.service.ts` content rules (blocked tags/ids/title regex → 451).
- Tests: `unit/threehentai` (10), `integration/manga` (10), goldens.
- UI: 2.1 browse (New/Popular), 2.2 search, 2.3 tags index (letters, sort), 2.4 tag/artist/parody lists, 2.5 gallery,
  2.11 artists. **Reader 2.6:** `PageImage` → Coil `AsyncImage` replaces `PageMock` (keeps scale types, spreads, crop =
  trim later by measuring blank edges), preload next 2 pages, 2.9 thumbnails use `{n}t` URLs, 2.10 "More by artist".

## Phase 5 · JAV (javdatabase + jav.guru)

- `:source-javdatabase`: client (allow-list, 1 s, TTLs), parsers `common/details/news/cards`, constants (blocked genres,
  sort maps, multi-cast regex). Tests: `unit/javdatabase` (22) on 18 fixtures.
- `:services` `JavService` (`jav.service.ts`): content rules, `upcoming` by Japan date, Latest/Upcoming boundary
  (doubling + bisect, cached 1 h), trailers never proxied. Tests: `integration/jav` (12).
- `:source-javguru`: REST search, post `data-localize` base64 `iframe_url`, `xd` reverse+hex token, embed
  `javclan.com/e/{id}` with `Referer: https://jav.guru/`, Dean-Edwards `packer` unpack (no JS eval), hls4 → hls2 → hls3,
  `/searcho/?xr=` 302 fallback (redirects off), host memory. `JavStreamService`: TTLs 7 d/24 h/24 h/1 h, shared
  in-flight lookup, content rules. Tests: `unit/javguru` (16), `integration/jav-stream` (7) with MockWebServer.
- UI: 3.1/3.2 news, 3.3 latest/upcoming, 3.4/3.5 movies + sorts + genre/studio/director lists, 3.6 movie (Watch only
  resolves on press), 3.8/3.9 idols with the filter sheet (cup, debut year, …), 3.10 genres, 3.11 search (movies/idols).
  **3.7 Theater:** `TheaterMedia(videoUrl = master, headers)`; on the phone the player loads the master directly (no
  `/api/proxy`), which also satisfies `hls2`'s same-network rule (JAV.md §11.2). Resolve failure → H.10-style message.

## Phase 6 · Hentai (hanime catalogue + hentaibros videos)

- `:source-hanime`: `hanime.client.ts` (catalog GET exactly as given, no query string, gzip), `schema.ts`, `parsers.ts`
  (title page: JSON-LD duration, badges, alt names, synopsis, storyboard props; Browse tag art), `constants.ts`
  (`BLOCKED_SERIES`, `BLOCKED_WORD`, tag groups).
- `:source-hentaibros`: sitemaps (4 post sitemaps, 1 s gap), `data-item` FV Player JSON (https `.mp4`/`.m3u8` only).
- `:services` `HanimeService` (`services/hanime/*`): `catalog.ts` (filters/sorts 6.4, rating, trending from 14-day
  views), `search-index.ts` (multi-language matching, suggestions), `sync.service.ts` (30 min, sha256 diff, content
  rules), `availability.service.ts` (only titles with a post), `stream-match.ts` (episode + word-set score ≥ 0.6),
  `stream.service.ts` (week / 6 h caches, shared lookups).
- Android storage: `filesDir/hanime/{catalog,changes,views,tags,state,hentaibros-posts}.json` (atomic writes) — same
  files as Node's `~/.echo-web/hanime/`. Sync runs at app start and every 30 min while the app is open
  (`appScope`), plus an optional daily `WorkManager` job; SSE "new titles" becomes a `Flow` → H.1 "3 new titles" chip.
- Tests: `unit/hanime`, `unit/hentaibros`, `integration/hanime`, `integration/hanime-stream`, on `fixtures/hanime/*`
  (`catalog.json`, `browse.html`, `title-ane-koi-1.html`) + goldens; matching accuracy test on the catalog fixture.
- UI: H.1 home shelves, H.2 browse (tag art), H.3 all titles + H.4 filters (tags and/or, exclude, studios, censored,
  year, sort), H.5 seasons, H.6 search + suggestions (120 ms), H.7 title (details, episodes = series grouping),
  H.8 storyboard frames (sprite tiles), H.9 library, H.10 states (451 blocked, 503 busy, 404 no video),
  **H.11 Theater:** hentaibros MP4 via `HentaiRepository.stream`.

## Phase 7 · Cross-cutting and switch-over

- S.9 Playback in both players (speed, skip, resume, finished threshold, default video quality, PiP on/off) and S.8
  blurred cover background (gaps found in the UI audit). S.5 JAV and S.2 asmr.one settings feed the services.
- Offline: OkHttp cache + last-good catalogue → show cached data with an "Offline" banner where Node would 503.
- Flip `CatalogMode` default to REAL (FAKE stays as the S.11 debug option and for tests).
- Docs: `docs/DEVELOPMENT.md` (modules now real, commands), `docs/android/design/design.md` (rule 4 done, theater
  notes), new `docs/android/API.md`: one table, Node file ↔ Kotlin file ↔ repository method ↔ screen, plus the parity
  rule.

---

## Testing (all phases)

| Layer | What | Where / tool |
|---|---|---|
| Parsers | Every Node unit test case ported 1:1, same fixture, same expected values; plus golden-JSON equality | `sources/<id>/src/test` (JUnit 5, `Fixtures.read`) |
| Clients | Gap ordering, TTL cache hits, back-off on 403/429/503/Cloudflare, allow-list refusals, javguru redirect fallback | MockWebServer (`okhttp-mockwebserver`) |
| Services | SourceRouter, content rules (451), JAV boundary bisect, hanime filters/sorts/search/match accuracy, sync diff | `services/src/test` |
| Adapters | Remote repositories: `Loading → Content/Empty/Error` mapping per `ErrorKind`, id prefixes | `data/src/test` (Turbine, fake services) |
| Player | `Media3PlayerController` queue/clip/speed/sleep (Robolectric + `TestExoPlayerBuilder`) | `app/src/test` |
| UI | Existing ViewModel, screenshot (Roborazzi) and `androidTest` suites unchanged, forced to FAKE | as today |
| Live | `@Tag("live")` per source (one browse, one detail, one stream), mirroring `tests/live/*` | `./gradlew test -PliveTests` (manual, not CI) |
| Device | Manual checklist per section on `Pixel_8` in REAL mode: browse → detail → play/read/watch, back-off message, offline | `apps/android/MANUAL-TESTS.md` |
| Node | Unchanged suite still green after the `main` merge and goldens script | `npm test` in `web/backend-express` |

Commands: `./gradlew :source-jnet:test` (one source), `./gradlew test` (all JVM + Android unit),
`./gradlew verifyRoborazziDebug`, `./gradlew connectedDebugAndroidTest`, `./gradlew test -PliveTests`,
`cd web/backend-express && npm test && npm run dump-goldens`.

## Order and size

| Phase | Depends on | Rough size |
|---|---|---|
| 0 Sync + groundwork | — | small |
| 1 `:core` | 0 | ~1.2k lines Kotlin |
| 2 Wiring scaffold | 1 | medium (interfaces, Coil, switch) |
| 2.5 Room v2 (chapter offsets) | 2 | small (migration + test) |
| 3 ASMR + audio service | 2.5 | largest (~4k lines TS to port + Media3 service) |
| 4 Manga | 2 | ~600 lines TS |
| 5 JAV + streams | 2 | ~1.4k lines TS |
| 6 Hentai | 2 | ~2.5k lines TS (sync, index, match) |
| 7 Switch-over + docs | 3–6 | small |

Phases 4–6 are independent after Phase 2. Commit per sub-step on `feat/android`; Node changes limited to the merge,
new fixtures and the goldens script.

## Verification (end to end)

1. `npm test` (web) and `./gradlew test verifyRoborazziDebug` (android) green after each phase.
2. Each phase: in REAL mode on the emulator, walk that section's screens (Figma codes above) and compare data with the
   web app running on Node (`web/backend-express`, same source, same query) — titles, counts, order should match.
3. Force failures: airplane mode (OFFLINE), MockWebServer-backed debug host for 451/503, confirm the H.10/0.4 states.
4. Audio: play an asmr.one work, lock the screen 5 min, use lock-screen next/pause; jasmr chapters start at the right
   offsets. Video: 3.7 resolves a jav.guru stream and plays; H.11 plays a hentaibros MP4.
