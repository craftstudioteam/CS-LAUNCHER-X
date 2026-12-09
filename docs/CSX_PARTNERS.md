# Partners: Official Pojav Tierlist (OPTL)

## Delivery / verification

The owner has now authorized push and GitHub Actions build. Git metadata was restored from the unchanged remote baseline `d0a34d2` without overwriting workspace edits; snapshot-lost executable bits were restored to their indexed values. No local Gradle build or tests are used. CI must verify engine hashes/JNI, compile, test and render the UI before release. Ranking/profile screenshots use explicit synthetic UI fixtures, never claimed as live standings. Actual-device gameplay/skin lookup remains a separate validation requirement.

## Partnership presentation

The launcher owner states that CS Launcher X has partnered with Official Pojav Tierlist. The top/first Partners entry presents `CS Launcher X × OPTL`, links to the partner's native rankings experience, and explains the mobile Minecraft PvP community focus. It does not invent exclusivity, free ranks, testing priority, membership counts or gameplay advantages, and does not rename the community as our own. `Official` is part of their name, not a claim of Mojang/Microsoft endorsement.

Artwork: `tools/artwork/optl-user-supplied.jpg` is the unchanged user attachment. `drawable-nodpi/optl_partner_logo.png` is a crop of its square central artwork (x156..320, y145..310), not AI-generated or a new logo. Permission to use the supplied artwork is based on the owner's request; trademark ownership remains with the partner.

Discovery research:
- User-authorized API: https://officialpojavtierlist.freesrv.com/api/rankings
- Partner frontend inspected as text: https://officialpojavtierlist.freesrv.com/
- Public Discord community description: https://discord.com/servers/121-mc-mobile-pvp-community-1501790037316993144
- Public channel: https://www.youtube.com/channel/UCzh7Zdq8UypgSTODm8MzayQ

The frontend contains external advertising scripts. They are not embedded, executed or copied into the launcher. No WebView is used; only the requested public JSON is consumed. No Minecraft play-server hostname was supplied by the API, so none is invented and no speculative server-join button is added. The community can be discovered from Partners; partner onboarding/admin APIs remain out of scope.

## Rankings semantics

Observed API shape: array of records with `discordId`, `minecraftUsername`, `region`, `ranks` (gamemode → tier), `overallPoints`, `overallTier`. Research response contained 5,028 records and 72 duplicate-name entries. These are observations, not UI constants or promised current totals.

- First view shows Top 10, descending API-supplied overall points. Ties retain API order, matching the partner frontend's overall list (ordinal positions rather than invented shared-rank scoring).
- Case-insensitive substring username search covers the complete loaded list, not just the Top 10. Duplicate-name records remain independent. Search/filter results keep original global positions.
- All players, region and gamemode filters are included. Regions and mode names come from data, not a guessed fixed list.
- No scoring formula is invented. API points including zero, overall tier, and raw gamemode labels/tier values are preserved. Retired `RHT`/`RLT` and Unranked entries are not silently promoted or removed.
- Full player profile is a native in-launcher destination (Back/Close returns to the rankings; no platform-dialog window). It includes global position, points, overall tier, region, all mode ranks, and an interactive full-body skin when available.
- Bounded 2 MiB/20,000-record JSON parsing, 15-second network call limit, no redirects, native error/empty/retry UI. Successful snapshots are cached in the Android cache directory. On network failure the timestamped cached snapshot is visibly marked; saved data is not labelled live. Manual refresh; a successful fetch is reused for 5 minutes. No background polling, credentials, advertising or tracking IDs are sent.
- Public Discord IDs are only used as part of an internal record key and are not shown in player profiles or sent to skin services.

## Skin limitations and privacy

The API supplies no UUID, skin texture or authenticated account binding. The partner frontend uses third-party renderers; those endpoints returned errors in this environment and can return generic/default skins. Instead:

1. Only syntactically valid Minecraft usernames (1–16 ASCII letters/digits/underscores) are sent to Mojang's public username lookup.
2. The returned UUID is validated before the public session-profile lookup.
3. Only a Minecraft texture URL on `textures.minecraft.net` is accepted, upgraded to HTTPS.
4. The real decoded 64×64 or 64×32 skin supplies the list head (including hat layer) and the existing interactive native Compose 3D skin preview. Slim metadata is honored.

No login tokens/launcher account details are sent. Requests run on IO, concurrency is capped at three, and a bounded memory cache avoids repeated lookups for 10 minutes. The existing capped image cache handles skin textures. Not every OPTL entry represents a registered Java name; unavailable/unresolvable skins show a neutral icon/explicit message, never the launcher's default skin falsely attributed to a player. Lookup by name is not proof that a tierlist record controls that Java account; custom/offline skins can differ.

## CS Engine update prepared

Same repository/release: https://github.com/JoooaoooDVD/cs-engine/releases/tag/cs-engine-latest

- Old bundled pin: `99ad6842a5f78cb5536376fa45f89d0243e6479d`, build run 48.
- New inspected BUILD.json: `9568c681dc2fa6c3ce56f361bf2c76a1828564ea`, run 49, **still CS Engine 2.0.0**, upstream Horizon 0.7.7/Minecraft 26.3. Do not fabricate a 2.1 product version.
- Commit: `Restore native Minecraft menus and make auto setup discoverable`.
- Compared source restores Minecraft-style Video Settings menus/buttons/sliders, keeps the in-world view translucent/unblurred, exposes Options → Video Settings → Auto Setup, and adds OS-reported RAM-based Auto choice alongside manual phone profiles. Rendering setup resets are made deterministic; changing relevant options marks setup Custom. Automatic selection is not a promise of FPS or GPU capability.
- `tools/cs_engine.lock.json` is updated locally to the new source commit, BUILD/manifest hashes and native library digest `f10b635c47cfda74bafd04bc6744435abfe4643984bbdfc0fb0817cedb47973a`. Existing resource/registry archives retain their published hashes.
- BUILD metadata and SHA manifest were fetched and inspected. The native library is **not yet packaged/tested**: future authorized CI must download it, verify hashes, product/source identity and JNI exports, run tests, render screens and build the APK.

## Future verification checklist (not executed)

Core parser tests cover stable ordering, duplicate names, zero points, raw retired ranks, filters/global positions, malformed/oversized responses and URL-safe names. Partner overview screenshot cases exist for normal/compact screens and are added to the future CI preview step. Verify actual Top 10/search/profile UI, real and unavailable skins, cache/retry, accessibility font scale, offline/rotation/lifecycle, 3D dragging, engine menu touch behavior, installation upgrade and real-device gameplay before release.

## Top-right navigation and engine build57 update

Partners has moved from the left rail into a labelled star button at the far right of the launcher header, after the account control. It retains selected-state/accessibility semantics and opens the same partner/leaderboard/profile screens. Existing startup-screen selection still supports Partners. Normal and compact Home/Partners screenshots in CI cover the header placement.

The next engine source pin is `4bcc3d72fe9a2f4d9289a7e79cf7fdb93c35c3f0`, release BUILD run **57**, still product **2.0.0** / Horizon 0.7.7 / Minecraft 26.3. BUILD.json, SHA256SUMS and native library are re-pinned; shared resource archives and registry remain unchanged. Compared with build49, upstream adds experimental native compatibility/GUI hooks and a signed Sunrise in-game source-catalog draft, along with setup/render scheduling/input changes. The catalog includes quarantine/inspection paths; these are not claims that every Starling mod works or is safe to execute. No extra mods are automatically installed by this launcher update. Latest upstream documentation specifies manual advertised-RAM phone profiles, not the earlier OS-RAM auto-selection behavior; refresh-rate requests are hints, not an FPS guarantee. CI must verify source/product identity, hashes and required JNI exports before packaging; phone gameplay is not established by a successful build.
