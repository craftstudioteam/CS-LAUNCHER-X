# CS Controls Browser

The launcher has a native **Controls Browser** for the control-pack marketplace at
<https://control.craftstudios.site> (Craft Studio × CS Launcher). It browses the published packs, shows the
creator of every pack, and downloads a pack straight into the launcher's own `controlmap` folder, where it
becomes a normal control layout that can be selected for any instance.

The website needs no changes: this is a client of the public launcher API.

## Where it lives

| Entry point | Screen |
|---|---|
| Home → "Controls Hub" capsule | Controls Browser |
| Browse → "Controls" button | Controls Browser |
| Settings → Controls → "Browse Packs" | Controls Browser |
| Controls (controlmap page) → "Browse packs" / Marketplace card | Controls Browser |

The browser has three screens: the **grid** (search, category, device, featured, sort, infinite scroll), the
**detail** page (hero, ratings, download, description, creator, screenshots, copy control ID) and the
**creator profile** (bio, stats, their packs).

## API key

The API uses the literal `x-api-key` header (not `Authorization: Bearer`). The key is `csk_` followed by
48 lowercase hex characters and is issued at <https://control.craftstudios.site/api-access> after a human
review.

A launcher key ships with the app: `app/build.gradle.kts` sets `BuildConfig.CONTROLS_API_KEY` to a
default key, so **players never have to paste anything** — browsing and downloading work out of the box.
The key is never written to the log.

It can still be overridden, in this order:

1. **In the app** — Controls Browser → "Key" → paste another key. It is stored through
   `Services.secrets` (AES-256-GCM with a non-exportable Android Keystore key), so it survives updates.
   A "Clear saved key" button removes it and falls back to the built-in key.
2. **Build time** — one of:
   - environment: `CS_CONTROLS_KEY=csk_… ./gradlew :app:assembleDebug`
   - Gradle property: `-PcsControlsKey=csk_…`
   - `local.properties` (git-ignored): `cs.controls.apiKey=csk_…`

   These replace the default in `BuildConfig.CONTROLS_API_KEY`. A key saved in the app wins over the
   built-in one.

If the built-in key is ever rejected (revoked or rate-limited), the browser shows the usual error card
with a shortcut to the "Key" screen instead of failing silently.

## API

Base URL: `https://control.craftstudios.site/api/launcher/v1`

| Call | Used for |
|---|---|
| `GET /controls?limit=&offset=&category=&featured=1` | Grid pages (20 per page, server order = newest) |
| `GET /controls/{id or slug}` | Refreshing a detail page |
| `GET /profile/{username}` | Creator profile |
| `POST /controls/{id or slug}/download` | Download counter, **after** the file is saved |
| `GET https://control.craftstudios.site/api/v1/cdn/files/{id}.json` | The pack JSON (public, no key) |

`download_source_type` decides the pack URL: `file` uses the public CDN, `link` and `both` prefer
`external_download_url` when it is HTTPS.

## Download flow (the counter rules)

1. Fetch the pack JSON (external link or CDN).
2. Reject empty files, oversized files (over 8 MB) and files that are not a control layout.
3. Import through `ControlLayoutStore.importWithReport`, which validates the layout and writes
   `<id>.json` into the visible `controlmap` folder.
4. **Only after step 3 succeeded**, `POST /controls/{id}/download` once.

A failed download never increments the counter, and one user action increments it at most once. If the
counter call itself fails, the pack stays saved and the detail page says so; it is not retried silently.

## Caching and errors

- The unfiltered catalog is cached on disk (`cacheDir/controls-catalog.json`) for 60 s and rendered when
  the network is down ("Showing the last saved catalog.").
- Images use the launcher's existing HTTPS image cache.
- 401 → add-key card; 403 → "app not approved"; 404 → "Not found"; 429 → "Too many requests, try again
  shortly" (the `Retry-After` value is read); 5xx/timeout → three attempts with backoff, then the offline
  state.

## Attribution (required)

Every card and detail page shows the creator's avatar and display name, and opens their profile. The
footer line `Powered by CS Controls Browser · Craft Studio × CS Launcher` is shown on every screen, as the
API terms require.

## Tests

`app/src/test/kotlin/pro/cslauncher/app/controls/ControlsBrowserClientTest.kt` covers catalog parsing, the
`x-api-key` header, the pack URL rules for `file`/`link`/`both`, the 401-without-key path, the download
counter POST, the 429 hint and the "New" rating state. It runs with `./gradlew :app:testDebugUnitTest`
(needs a JDK and the Android SDK; neither is installed on the phone this was written on, so the tests have
not been executed here).
