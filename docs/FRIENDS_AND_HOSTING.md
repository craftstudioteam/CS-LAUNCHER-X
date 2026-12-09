# CS Friends & World hosting (1.2.0)

CS Launcher Pro uses the **same** friends service as CS Launcher Plus (CSL2): the same backend, RPCs, chat photo
bucket, skin service, skin-signing key and e4mc tunnel. Accounts, friend codes, chats, invites and hosted worlds
work across both launchers.

## What it does

| Feature | Where |
|---|---|
| CS account: create, sign in, change password, sign out | Launcher → Friends |
| Friend code (tap to copy), add a friend by code, accept/decline requests, remove (long-press) | Friends |
| Presence: online / in game / hosting · world · Java version | Friends list (polled 3 s with a chat open, 8 s while visible, 20 s in the background) |
| Chat: text, replies (tap the quote to jump), photos (screenshots or gallery, JPEG ≤1280 px / ≤700 KB), world invites with Join | Friends → chat |
| Notifications: invites, requests, a friend you played with hosting again; messages from **pinned** friends | System notifications (channel `cs_friends`) + in-app banner + bell |
| **Join World** | Invites, a hosting friend, notifications. Starts the selected instance straight into the world (Quick Play on 1.20+/23w14a+, `--server/--port` on older versions). When the host plays a different Minecraft version, a protocol translator (ViaFabricPlus / ViaForge) is set up first where possible. |
| **World sharing** | Esc → *Open to LAN* in the game. The default CS Relay publishes `<name>.cscloud.cyou` and friends see you as hosting. e4mc remains selectable and is the default fallback when CS Relay fails. In the game menu → Friends: live address, guests, Kick (blocks the player for the session), refusals, Invite all / per friend, Stop, Retry. |
| Hosting settings | Access (anyone / CS friends only / invited only, enforced at the relay), player limit (2 … 12 including the host; the game's own limit of 8 is lifted by the CS host agent), default server icon, players who joined before, custom e4mc relay |

## Offline accounts

Offline players join each other's worlds because the game is started with authlib-injector and a loopback session
server (`LocalSkinServer`). It answers `hasJoined` for any valid player name with an offline profile and the
player's CS skin, signed with the CS key that both launchers trust. A Microsoft host runs Mojang's normal online
mode; to play together, both players need the same kind of account.

## Commands for the host

Cheats come from **Allow Commands** when the world is opened to LAN. Then `/op <name>`, `/deop`, `/kick`,
`/whitelist add <name>` work as usual.

## Components

* `core/friends/` — API client, model, inbox rules, cross-process store, hosting settings, log parsing, Join World
  arguments, remote skins, cross-version translators (unit tested: `FriendsCoreTest`, `OfflineSkinsTest`).
* `hostagent/` — Java agent (ASM, relocated) that replaces the integrated server's player limit (≤1.21.x
  `IntegratedPlayerList`; 26.x `IntegratedServer.getMaxPlayers()`) with `-Dcs.host.maxPlayers`. Tested against
  real 1.16.5, 1.20.1, 1.21.4 and 26.3 client jars (`HostAgentTest`).
* `libcs_e4mc.so` (arm64-v8a, MIT) — the e4mc client used by CS Launcher Plus, unmodified; JNI binding
  `com.craftstudio.cslauncher.e4mc.E4mcNative`.
* App: `FriendsClient` (sync loop), `FriendsNotifier`, `FriendsPanel` (launcher tab + game menu tab),
  `ChatMedia`, `FriendHeads`, `FriendsLaunch` (join / icon / skin publish), `WorldHost` (tunnel + policy).

## Limits

* This APK targets 64-bit ARM phones. CS Relay is plaintext and has no authenticated host registration: names can be claimed by others. Native name-based access rules are not proof of identity, especially with offline-mode Minecraft accounts. Do not treat them as a security boundary.
* Newly created world DNS records may take time to propagate; retry joining if the address initially does not resolve. DNS caches may outlive a stopped session.
* The Linux build of the same C tunnel passed Minecraft 1.20.4 protocol status, offline login and play-state keepalive tests against the deployed relay; Android-device gameplay and Microsoft account authentication still need testing.
* Worlds hosted on the CS Engine (CS Launcher Plus "horizon") can only be joined from CS Launcher Plus.
* "Decline" on an invite is local (the backend has no decline call), exactly as in CS Launcher Plus.

### CS Launcher X hosting edition limits

The active player cap is 12 including the host; both the game agent and relay guest policy use the same effective cap. Previously saved higher limits, custom MOTDs and icon preferences are retained rather than erased, but this edition uses the game's MOTD and the default icon. Player-owned `server-icon.png` files are never overwritten. The MOTD and icon controls show a disabled “Upgrade to Pro” label; this build does not implement a purchase or upgrade flow.
