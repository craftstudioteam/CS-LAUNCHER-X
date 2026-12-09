# Discord Rich Presence

CS Launcher Pro shows what you are doing on your Discord profile, the same way CSL2 does. It needs **no Discord
login**: the launcher uses Discord's official Social SDK in "Rich Presence without authentication" mode, which hands the
presence to the **Discord app installed and signed in on the same phone**. The only option is the switch in
Settings → Discord (on by default).

## What friends see

The card says **Playing CS Launcher Pro** (the Developer Portal application `1563136590275153960`). Every card has
two buttons: **Join our Discord** → `https://discord.gg/GRR4BUx5kw` and **YouTube channel** →
`https://youtube.com/@craft-studio-official?si=oQ1Yr8QIreeiQ4IU`. Discord hides your own buttons from you; friends
see them.

| Scene | Headline | Details / State | Large image | Small image |
|---|---|---|---|---|
| Home screen (launcher open) | CS Launcher Pro | `Home screen` / `Profile: <name>` | CS Launcher logo (links to YouTube) | none |
| Launching (PLAY pressed) | `Launching <profile>` | `<version> · <loader> · N mods` | profile icon | CS logo |
| Loading (game started) | `<profile>` | `Loading…` | profile icon | CS logo |
| Main menu | `<profile>` | `Main menu` | profile icon | CS logo |
| Singleplayer | `<profile>` | `World: <world name>` | profile icon | loader logo |
| LAN host | `<profile>` | `LAN world: <world name>` | profile icon | loader logo |
| Multiplayer | `<saved server name>` or the address | `Multiplayer · <profile>` | the server's own icon from the server list (else profile icon) | profile icon (else loader logo) |

* Hovering the large image shows `<profile> · Minecraft <version> · <loader> · N mods`. The mod count is the number of
  enabled `mods/*.jar` files; vanilla and OptiFine profiles show no count.
* The timer counts from opening the launcher on the Home screen, and from launch/game start in the other scenes.
* Servers on `localhost`, LAN names (`.local`, `.lan`, `.home`, `.internal`, names without a dot) and bare IP addresses
  show as **Private server** unless you saved them in the server list with a name; the address is never shown.
* The server name and icon come from the profile's own `servers.dat` (Minecraft's multiplayer list), matched by host
  and port. Servers that were not saved show the address (public) or "Private server".

## Advanced status (1.1.9)

- **Live server info** – while you are on a multiplayer server the game process pings it with the normal Minecraft
  Server List Ping (SRV lookup, handshake + status, on its own background thread, once at connect and every 60 s).
  The presence shows the server's player count as a Discord *party* ("2 of 100") and, when the server isn't in your
  list with an icon, the server's own favicon becomes the large picture. The party id is a hash, never the address.
- **Player head** – the small picture can be your own skin's face (face + hat layer, rendered by the launcher from the
  account's skin: offline skin file, Ely.by skin system or the Mojang texture URL) instead of the launcher logo.
- **Away** – when the game goes to the background the status switches to "Away"; it comes back when you return.
  In-game overlays (keyboard, menu) do not count as away.
- **Privacy toggles** (Settings › Discord): show/hide the server address and show/hide your name + head.

## Pictures

Discord only shows images from public https URLs, so:

* The CS logo and the loader logos are the CSL2 assets at
  `https://raw.githubusercontent.com/JoooaoooDVD/cslauncher-assets/main/` (`cs_launcher_logo.png`, `fabric.png`,
  `forge.png`, `neoforge.png`, `quilt.png`, `optifine.png`, `grass_block.png` for vanilla).
* A Modrinth modpack's icon is used straight from Modrinth's CDN.
* Any other profile icon (your own picture, a built-in symbol or the loader art) is drawn as a 256 px PNG on the phone,
  named by its SHA-1, and uploaded once to the public CSL2 Supabase bucket `presence-icons`. A saved server's 64 px
  icon is upscaled (nearest neighbour) and uploaded the same way. Each image is uploaded at most once (a HEAD request
  checks first, "Duplicate" counts as success) and the URL is cached in `files/discord_presence_icons.json`.
  Until an upload finishes, the card shows the loader logo instead.

## How the place is detected

The game process reads its own log, using the same rules as CSL2:

* `Connecting to <host>, <port>` → Multiplayer.
* `Preparing level "<name>"` → Singleplayer with the world name; `Starting integrated minecraft server version` →
  Singleplayer. `Started serving on` / `Local game hosted on port` / `Published LAN server on port` → LAN host.
* The first `Sound engine started` / `OpenAL initialized` / atlas creation while loading → Main menu. Stopping the
  singleplayer server, disconnects, lost connections and timeouts → Main menu.
* "Stopping worker threads" counts as leaving the world only if the last world switch was more than 90 s ago (it is
  also printed while joining servers and on resource-pack reloads). Lines are cut to 600 characters.

## Processes

Only one process can talk to the Discord app at a time:

1. The launcher (main process) shows Home / Launching while it is in front.
2. When it goes to the background (`onStop`, for example because the game starts) it clears its presence and drops its
   SDK client.
3. The game (`:game` process) waits 1.5 s, then connects and shows Loading…, followed by what the log says.
4. When the game exits, it clears the presence. When you come back to the launcher, it shows Home again.

## How it is built

* `core/presence/RichPresence.kt`: pure Kotlin, unit-tested in `RichPresenceTest`. Contains `PresenceInfo` (from the
  profile), `GameLogTracker` (log → scene), `PresenceComposer` (scene → Discord fields, Discord limits) and
  `ServerList` (an NBT reader for `servers.dat`).
* `app/libs/discord_partner_sdk.aar`: the Discord Social SDK (same file CSL2 ships).
* `app/src/main/cpp/csdiscord.c`: a small C bridge. It resolves the SDK's C API (`cdiscord.h`) with `dlsym` from
  `libdiscord_partner_sdk.so`, creates a client, calls `Discord_Client_UpdateRichPresence` (activity type Playing,
  name, details, state, assets, timestamps, status display type, 2 buttons) and `Discord_RunCallbacks`, and reports the
  result text from the callback.
* `app/discord/DiscordRpc.kt`: loads both libraries, sets the SDK's engine activity
  (`DiscordSocialSdkInit.setEngineActivity`), runs callbacks every 100 ms on a daemon thread, and checks that the
  Discord app is installed.
* `app/discord/PresenceIcons.kt`: draws and uploads the icons.
* `app/discord/DiscordPresence.kt`: the per-process manager (scenes, timers, server lookup, de-duplicated updates on
  one background thread).
* Settings → Discord shows the real status (Live / Discord's error text / install Discord / SDK not loadable) and a
  preview of each scene, built by the same composer.

## If something doesn't show

* Install the Discord app on the same phone and sign in. Presence goes through it.
* In Discord: Settings → Activity privacy → *Share your activity* must be on.
* If Discord shows a different application name, rename the application in the Discord Developer Portal to
  "CS Launcher Pro". The name comes from the portal, not from the phone.
* Discord accepts about 5 updates per 20 s; the launcher only sends when something changed.
