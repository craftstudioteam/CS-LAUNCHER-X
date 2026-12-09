# Curated server cards and CS Engine v2

## Listings

Two equal-width cards per row, including compact landscape layouts: Hypixel (`mc.hypixel.net`), DonutSMP (`donutsmp.net`), and EliteSMP (`play.elitesmp.fun`). No speculative partner onboarding/admin API. Server Play remains bound to the current installed Java profile, with Microsoft/Minecraft account requirements; no silent instance selection.

Research: DonutSMP's Modrinth listing https://modrinth.com/server/donutsmp and official store https://store.donutsmp.net/ confirm the address. Crossplay support does not mean this launcher's CS Engine can use a Bedrock connection; this screen uses Java JoinArgs only.

Each card fetches independent live MOTD/count/status from mcsrvstat.us, with an 8-second timeout, 256 KiB response cap and a one-minute interval while resumed. Unavailable is not offline, counts are never fabricated, and failed status checks do not prevent trying to join. Screenshot mode does not make network requests and therefore shows Checking, not sample player counts.

## Existing artwork, not generated

All artwork is bundled so it works without a runtime image download. Retain source attribution; images/trademarks remain their owners' property and imply no partnership or endorsement. Availability on a public listing is not a claim of a blanket redistribution license; partner/public distribution should obtain server-owner artwork permission or replacement approved assets.

- Hypixel animated banner: https://minecraftservers.org/banners/2218431430479118.gif — linked by the Hypixel-owned listing https://minecraftservers.org/server/221843 . Original 468×60 GIF, 131 frames, kept intact. Representative frame 65 JPEG for reduced motion/CI. Background is a subtle pan/zoom of that same existing server artwork, not the previous generated castle.
- DonutSMP banner: https://minecraftservers.org/banners/6255911702865843.jpg — linked by the DrDonut-owned listing https://minecraftservers.org/server/625591 . Original 468×60 JPEG; **not** an official animated GIF.
- DonutSMP background: https://cdn.minecraft-server-list.com/screenshots/482359_1f132d903b.jpg — screenshot linked by https://minecraft-server-list.com/server/482359/ . Existing 1280×720 server scene with subtle launcher pan/zoom.
- Hypixel and DonutSMP icons are decoded real favicons from their respective mcsrvstat.us responses.
- EliteSMP's icon and collaboration artwork were supplied by the user. The launcher-created looping GIF adds highlights and sparkles to that artwork; it is not claimed to be an official server animation. Its background pans the same supplied image. A still is used whenever Reduce Motion is enabled, in preview, or when the app is not resumed. Recreate the assets with `tools/create_elitesmp_art.py` and the two original supplied files. Their presence does not establish a partnership or redistribution rights beyond the user's instructions.

The original aspect ratio of the branded banner strips is preserved. Full-card background motion is lifecycle-gated and disabled by Reduce Motion; Hypixel's GIF uses the shared Coil decoder (Android 8+). The generated `server_sky_banner.jpg` has been removed. Home's approved silver plate, skin/cape, intro film and MP4 wallpapers remain unchanged.

## CS Engine 2.0.0

Same upstream repository: https://github.com/JoooaoooDVD/cs-engine/releases/tag/cs-engine-latest . `BUILD.json` identifies product `2.0.0`, source commit `99ad6842a5f78cb5536376fa45f89d0243e6479d`, upstream Horizon core `0.7.7`, Minecraft `26.3`, build run 48. Inspecting the upstream compare from the old pinned `7e12123` shows v2 translucent Android video settings, manual 4/6/8 GB/High-end setup profiles, and the native-mod bootstrap fix; not a switch to another engine.

`tools/cs_engine.lock.json` pins the new build metadata, checksum manifest and native library. CI verifies both source commit and product version, file hashes and every JNI method before packaging. The unchanged engine resource archive/native registry remain hash-pinned. Existing installation readiness already compares the bundled commit, so a v1 marker cannot falsely satisfy v2 readiness; per-profile worlds and resource packs are not deleted. The launcher label prefers the CS Engine product version, not the underlying Horizon version.

All builds/tests/rendered previews run only in GitHub Actions. Real-device graphics, thermal, video playback and successful server admission are not established by CI.
