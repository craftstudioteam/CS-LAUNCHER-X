# Android shortcuts outside the app

Every launcher action can be reached without opening the app first: long-press and pinned icon shortcuts, five Quick
Settings tiles, nine home-screen widgets, notification buttons, `cslauncher://` and `https://cslauncher.pro/` links,
a Tasker / MacroDroid broadcast API, keyboard and remote keys, and the Assist gesture. None of them is a decoration:
each one runs the same code the button in the launcher runs.

## One catalog, one dispatcher

`core/shortcuts/ShortcutCatalog.kt` holds every action (`ShortcutId`) with its api name, title, hint, icon, group,
whether it needs a running game, whether it is a toggle and whether it is on by default. Nothing else is allowed to
decide what is possible:

* `ShortcutPolicy.verdict(id, config, gameRunning, hasProfile, androidApi, fromAutomation, hasRequest)`
  is the **only** producer of a refusal. It answers in this order: switched off → automation not allowed → Android
  too old → the link had no argument → no game running → no instance. Each refusal carries the
  sentence the UI shows, so "why is this greyed out" has one answer everywhere.
* `ShortcutHost` (app) turns a verdict into an action; `ShortcutRouter` is the only queue into the launcher window.
  A tile, a widget button, a Tasker broadcast and a notification button all end up in the same two functions.
* `ShortcutPolicy.spec(...)` produces the row the settings page, a widget and a tile long-press draw, so they cannot
  describe the same action with different words.
* `GameCommandApi.ALL` and the catalog are asserted equal by a test: a new game command that nothing can enqueue, or
  an action that promises a command that the game does not understand, fails the build.

`ShortcutConfig` (`files/shortcuts.json`, next to `settings.json`) stores **explicit answers only**: an action that is
on by default and left alone has no entry. That is what lets a new action appear in a later version without
disturbing anyone's saved state.

| Stored | Meaning |
|---|---|
| `enabled` | per-action on/off, keyed by api name |
| `dynamic` | the long-press list, in the player's order |
| `widgets` | which widget is pinned to which instance |
| `tiles` | which tiles were added, in order |
| `lockedProfiles` | instances that need the device unlock before an outside tap may launch them |
| `automation` | allow the Tasker / MacroDroid API (off by default) |
| `persistentNotification` | small "ready" notice with Quick Play while no game is open (off by default) |
| `keyboardShortcuts`, `widgetLiveRefresh`, `assistQuickPlay`, `openOnHomeTap`, `armRecord` | launcher-wide behaviour |

## Entry points

**Long-press / pinned shortcuts.** The static list is in `res/xml/shortcuts.xml`; on Android 7.1+ the launcher also
publishes up to five **dynamic** ones - the four enabled actions the settings page puts first plus "Play <instance>"
entries for the instances that exist. They are republished whenever the selection or the instance list changes. A
widget, the settings page or `cslauncher://pin/<instance>` can also ask the system to pin a shortcut to the home
screen; if the launcher refuses (some OEM homes do), the row says so instead of pretending.

**Quick Settings tiles** (`android.service.quicksettings`, Android 7.0+): `PlayTile`, `BoostTile`, `RecordTile`,
`FriendsTile`, `StopTile`. A tile never judges for itself: it asks `ShortcutHost` for the verdict, shows the reason
as its content description, and on a tap runs `startActivityAndCollapse` into the same trampoline the widgets use.
`RecordTile` reads the running game's beacon, so it says "Recording" when the game is recording, not when a setting
says so. Tiles are refreshed by a broadcast the launcher sends when something changes - no polling while the shade
is closed.

**Home-screen widgets** (`AppWidgetProvider`, Android 8.0+): Quick launch, Single instance, Instance grid, Server
status, Downloads, Performance, Quick actions, Playtime, Skin head. All nine are one builder
(`WidgetViews.build(kind, …)`) inflating **one** flat layout (`res/layout/widget_cs.xml`, 37 ids), so a button can
never be painted where nothing can reach it. Nothing blocks a paint: a server that has not been pinged yet says
"checking…" and the widget is redrawn when the answer arrives; the skin face is a cached 8×8 raster of the skin
file. `WidgetRefresh` coalesces repaints (1.5 s) and is the only place that pushes state outward.

**Notifications.** While the game runs, its own notice keeps the buttons it already had (`Close` = save and quit).
The optional persistent notice (`LauncherNotice.syncPersistent`) offers Quick Play, Worlds and Shortcuts, and is off
until switched on. Every notification action is a `ShortcutRequest` too.

**Links.**

```
cslauncher://<action>[/<instance>]                      e.g. cslauncher://quick_play
cslauncher://play/<instance>                           cslauncher://open/worlds
cslauncher://install/modpack?file=…|slug=…|url=…        cslauncher://speedrun_start
cslauncher://join?code=<friends address>                 cslauncher://toggle/record
https://cslauncher.pro/<same path>                       (shareable form; parsed by the same code)
```

Only `ShortcutLinks.parse` reads a link. It accepts the action name directly (matched against the catalog) or after
`open/` through a small alias table (`worlds`, `mods`, `controls`, `about`, `gallery`, `fps`, …). Arguments are
validated, not sanitised: a host that is not ours, a URL with a scheme other than http/https/minecraft, a path
outside a file the launcher may read, a code with anything but the characters a real code has, are all dropped, and
the action still runs with nothing dangerous attached. `source` is stamped by the entry point that received the
intent and is never taken from the link, so an incoming link cannot describe itself as trusted.

Domain links (`https://cslauncher.pro/…`) open the launcher when it is installed. For the OS to open them
*automatically* (skipping the app chooser) the domain needs a digital-asset-links file; that is a hosting task, not
a code task, so the links work through the chooser until it is published.

**Tasker / MacroDroid / Termux** (off until "Allow automation" is switched on):

```
am broadcast -a pro.cslauncher.ACTION --es api quick_play            # or any action's api name
am broadcast -a pro.cslauncher.ACTION --es api play --es profile <id>
am broadcast -a pro.cslauncher.STATUS                          # read-only status JSON in the result extras
```

`AutomationContract.ACTIONS` is the accepted set; anything else answers `RESULT_DONE` with "not an action this
launcher has", because a refusal for an unknown action would be a lie about the switch state. The status JSON is
read-only and carries: running or not, instance name and version, fps, render scale, world shared, heap, playtime
today, renderer, and the Android API. No account, no token, no path.

**Keyboard and remote.** With a case keyboard or a TV-style remote, in the launcher window:

| Key | Action | | Key | Action |
|---|---|---|---|---|
| `Ctrl+P` | Quick Play | | `Ctrl+F` | Friends |
| `Ctrl+Shift+P` | Record on/off | | `F5` | Worlds |
| `Ctrl+M` | Virtual mouse | | `Ctrl+L` | Launch log |
| `Ctrl+I` | FPS overlay | | `Ctrl+,` | Settings |
| `Ctrl+B` | FPS Boost | | `Ctrl+K` | Advanced shortcuts |

Handled in `onKeyDown`, so a focused text field keeps its own key handling, and every chord is judged by the same
policy as a tile - a key cannot do what a tile cannot. `F5` is the one bare key, for a remote that has no modifiers;
the game itself is not affected, because it already receives every key from its own layout engine.

**Free edition.** Outside requests do not require launcher activation. Android device-lock handling and the player's shortcut/automation permissions remain separate.

## Why the outside taps go through a trampoline

Android 10+ will not let a background process start an activity, and a Quick Settings tile, a widget or a broadcast
is exactly that. So every outside tap enters `ShortcutActivity`: a translucent, no-history, no-recents activity with
no content view, which runs `ShortcutHost.run` and finishes. That keeps one code path, satisfies the "user gesture"
requirement, and avoids a foreground service - which on Android 14 would need a service type this job does not
legitimately have. Anything that needs the launcher window is turned into one notification the player taps once, and
says so.

## Testing

`core/src/test/…/ShortcutLinksTest.kt`, `ShortcutPolicyTest.kt`, `ShortcutConfigTest.kt`, `ShortcutBridgeTest.kt`
cover: every action round-trips through its link; the path form carries the instance and the query form carries a
profile id; a hostile host or a smuggled fragment is dropped; every refusal reason and its wording; `stateText` fits
a tile; the config file stores only explicit answers, ignores unknown keys, survives a corrupt file by keeping a
copy, clamps and orders the dynamic list, bounds the lock set; the game command file is read-once, expires and
de-duplicates; the beacon goes stale with the process; the playtime log attributes a session to the right day,
including across midnight; and the launch guard debounces a double tap.
