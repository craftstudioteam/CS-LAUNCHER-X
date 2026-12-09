# World management

Home → **Worlds** (or Browse → **Worlds & datapacks**) opens one page for everything about worlds of a Java instance.
The instance is chosen in the header; CS Engine instances keep their worlds inside the engine and are not listed.

## My worlds

Left: every world in `saves/` (newest first) with search, icon, game mode, version, last played and size.
Unreadable worlds are shown with the error, never hidden or deleted.

Right, for the selected world:

| Feature | What it does |
|---|---|
| Play | Selects the instance and starts it straight into the world (`--quickPlaySingleplayer <folder>`, Minecraft 1.20+; older versions get a hint to pick it in Singleplayer). |
| Rename | Changes the name shown in Singleplayer (`level.dat` → `LevelName`). |
| Folder name | Renames the folder in `saves/` (never over an existing world). |
| Icon | Any picked image → centre-cropped 64×64 `icon.png`. |
| Duplicate | Copies the world to `<folder> (copy)` and names it `<name> Copy`. |
| Back up / Backups | Zip in `backups/worlds/worlds/<folder>-<time>.zip`; list per world with **Restore as copy** (never replaces the current world), share and delete. |
| Export / share | Zips the world and opens the Android share sheet. |
| Delete | Permanent, after a confirmation; backups are kept. |
| World settings | Game mode, difficulty, cheats (`allowCommands`) and hardcore. Older `Difficulty`/`hardcore` keys and the newer `difficulty_settings` compound are both handled; only values `level.dat` stores are written. |
| Game rules | Every boolean rule stored in `level.dat` (`GameRules` / `game_rules`), popular ones first. Versions that keep rules elsewhere get a hint to use `/gamerule`. |
| Datapacks | List with on/off (`DataPacks.Enabled/Disabled` in `level.dat`, applied at the next load), add from a file, remove, and **Download**. |

Every change to `level.dat` first copies it to `level.dat_cs_backup` and writes through a temporary file.
A world that is open in the game (`session.lock` held) cannot be changed.

## Browser

* **Download worlds**: CurseForge maps (class 17). Modrinth has no worlds. Downloads go through the shared download engine
  (retries, SHA-1 check) and are imported into the instance's `saves/`, never overwriting a world. Maps that wrap the world in
  extra folders (`Map v2/World/level.dat`) and zips with `__MACOSX/` junk are handled.
* **Download datapacks**: Modrinth (`project_type:datapack`, datapack files only) and CurseForge (class 6945), installed into the
  world chosen on the left. "Only <version>" is on by default for datapacks (they are version-specific) and off for maps.

## CurseForge key

The launcher ships with a built-in CurseForge API key (`BuildConfig.CURSEFORGE_KEY`, overridable at build time with
`CS_CURSEFORGE_KEY`). A key the player saves in Settings › Network is used instead when present. Any key inside an APK can be
extracted from it; it only grants read access to the public CurseForge catalogue.

## Memory

The RAM slider goes up to the phone's whole memory, rounded up to the advertised size (Android reports about 7.4 GB on an
8 GB phone, so the limit is 8192 MB). Above the recommended limit the launcher shows a warning (Android may close the game when
memory runs out) but does not block the choice. 32-bit Java stays limited to 1 GB because it cannot address more.
