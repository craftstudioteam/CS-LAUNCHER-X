# Reference appearance and native cape motion

The reference-mapped default skin is a **64×64 slim** Minecraft UV texture. Its source is the user-provided
front/side/back character sheet in `tools/artwork/midnight-reference.png`. The authoring tool maps the orthographic
views into the atlas. Lighting, bloom, a sculpted hair silhouette and extra 3D pockets in the reference render cannot
be represented literally by a standard skin. The skin cache is now v3; custom textures are never overwritten.

The approved Lunar cape texture remains byte-identical:
`41d652811d65a274cbb8f2b0fb4997a41325ffe32cf03d4097e9ce19d619dacf`.

## In-game motion, not animated-PNG claims

The launcher supplies the cape PNG to the local skin server for offline Java accounts and to HorizonNative for
Rust engine accounts. The Minecraft renderer animates cape movement during walking/falling; the PNG is not a GIF.
In the locked Rust source `7e12123b645a5eb0f8dc637bc9fa3278eafb44e6`,
`crates/horizon-client-render/src/camera.rs::AvatarBob::cape` computes interpolated trailing motion, lean,
falling flap and walking bob. `crates/horizon-client/src/game/perspective.rs::player_cape_geometry` renders it.
The upstream `the_cloak_trails_the_player` test covers the motion calculation. We inspected that source; we did not
recompile the engine locally. These native paths already existed; this update does not claim a new cross-version
animated-texture renderer. The Character Studio adds a walking preview and documents how to see it in third-person.
Elytra, invisibility, server restrictions or cosmetic mods may hide a cape. Official cape ownership is unchanged.
Animated stars/logo frame-swapping is not implemented or advertised, since the plain PNG skin protocol and the
stock renderers do not support it consistently across Java/Rust versions.

## Theme and Play

Keep glassmorphism: smoky translucent surfaces, a cool ice-blue accent, white typography. The opaque silver Play
plate is replaced by a rounded glass launch capsule using the shared palette and accessibility transparency setting.
Yellow selection, primary gradients, launcher highlights and effects use the new palette instead. Semantic warning
colours and colours of game artwork are not converted into theme accents.

## Startup film, wallpapers and Servers

- Opening loading animation now plays the supplied `res/raw/csx_intro.mp4` (original bytes, 3.2 s, H.264/AAC). Existing saved startup visibility semantics remain; reduced motion skips playback. Completion/error/8-second watchdog reveal the launcher; Skip is available. No network needed.
- Profile wallpaper pickers accept images and MP4, capped at 30 MiB. MP4 is rejected for icons. TextureView/MediaPlayer playback is local, silent and looping for full wallpapers, paused below RESUMED and released on disposal. Small profile cards show a still frame instead of multiple looping decoders. Image/GIF paths remain supported.
- Home uses the exact build28 brushed-silver cut-corner launch plate again. Skin, cape and engine integration are not reverted.
- Servers has a default Hypixel Java listing with the real server favicon and original illustrative sky-island banner (not official Hypixel artwork). Live player counts/MOTD are fetched from mcsrvstat.us, bounded to 256 KiB/8 seconds, refreshed every minute only while the screen is resumed. Unknown/offline are distinct; failed requests never invent counts. Requests share the server hostname with that status provider, not profile/account data.
- Banner model accepts future HTTPS GIF/WebP URLs via the existing 3 MiB media cache; Coil GIF decoding supports Android 8+, follows visibility/lifecycle and obeys reduced motion. No partner onboarding/admin/backend workflow is introduced, and no partnership is claimed.
- Server Play requires an installed selected Java instance and Microsoft account, preserves selection, and uses version-aware JoinArgs. Ownership/session and actual network admission remain validated by Minecraft/server. CS Engine and offline accounts receive explanatory messages; no silent instance switch.
- All builds/tests must run in GitHub Actions; no local build is used.

### Superseded by two-column server cards / Engine v2

The generated sky banner described above has been removed. Current defaults are Hypixel and DonutSMP, two cards per row, using researched existing server banners with animated scene treatment. CS Engine is now pinned to 2.0.0; see `CSX_SERVERS.md` for full provenance and validation details.
