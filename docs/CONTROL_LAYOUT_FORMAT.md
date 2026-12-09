# Control layout format

CS Launcher Pro stores touch-control layouts as JSON in the visible `controlmap/<id>.json` folder, next to `instances/`
in the launcher's Files root (layouts from the old private `launcher-config/controls/` folder are moved there once).

Any `.json` layout copied into `controlmap/` (ours, PojavLauncher, Mojo, older Pojav versions) is imported automatically the
next time the Controls page or the editor lists layouts. The original file is kept in `controlmap/.originals/`; a file that
cannot be imported moves to `controlmap/not-imported/` with a `.txt` note explaining why. Nothing is deleted.
The editor provides a light voxel-scene preview and a quick joystick lock toggle. With lock enabled, pushing fully forward and releasing latches forward + sprint; touch the stick again or pull back before release to stop. Mode changes, focus loss and hiding the overlay release the lock.

The built-in **CS Touch** layout has a left movement joystick, a clear central camera area, dedicated right-side actions and a compact top row. Saved `default-touch` overrides and other custom/imported layouts are preserved across upgrades. Resetting the built-in layout explicitly removes its saved override and restores CS Touch. Screen sizes and user control scaling vary; use Control Studio to adjust positions and sizes if needed.

The default layout for new instances is chosen on the Controls page (Settings → Controls, or Home → Controls).
Every import is decoded and validated before use. A broken file is rejected with a list of problems.
It is never applied half-way.

## Native format (formatVersion 2)

```json
{
  "formatVersion": 2,
  "id": "my-layout",
  "name": "My layout",
  "modes": { "game": [ /* elements */ ], "menu": [ /* elements */ ] },
  "defaultMode": "game"
}
```

| Element field | Meaning |
|---|---|
| `id`, `kind` | Unique id. `kind` is `BUTTON`, `JOYSTICK`, `TOUCHPAD` or `FPS`. |
| `x`, `y` | Centre position, normalised 0..1 to the safe area. |
| `widthDp`, `heightDp` | Size in dp, from 8 to 640. The Settings "controls scale" multiplies it. |
| `label`, `icon` | Text shown on the button. The label has at most 24 characters in the editor. |
| `opacity`, `colorArgb`, `cornerRadius` | Look of the control. |
| `actions` | Keys and mouse buttons, plus launcher actions (keyboard, toggle controls, virtual mouse, menu, recording) and `command`. |
| `behavior` | `HOLD`, `TOGGLE`, `REPEAT` or `DOUBLE_TAP`. Repeat and double-tap timings live in their own fields. |
| `visibility` | `ALWAYS`, `IN_GAME`, `IN_MENU` or `HIDDEN`. |
| `swipeable`, `passThrough` | Slide onto the button from another one. Pass-through means the same finger also turns the camera. |
| **Format 2** (all optional) | |
| `dynamicX`, `dynamicY` | Position formula in pixels for the top-left corner. It overrides `x`/`y` (see below). |
| `strokeArgb`, `strokeWidthDp` | Outline colour and width. Leave them out to use the theme outline. |
| `drawer` | `{ "orientation": "DOWN" \| "UP" \| "LEFT" \| "RIGHT" \| "FREE" }`. Tapping the button opens or closes its children. |
| `parentId` | The control belongs to this drawer and stays hidden until the drawer is opened. |
| `fpsStyle` | Only for `kind: FPS`. One of `CLASSIC`, `MINIMAL`, `STACKED`, `DETAILED` or `METER`. |

Command action: `{"type":"command","text":"spawn\nhome base","autoSlash":true}` types one chat command per line.
Lines starting with `wait 500` pause for that many milliseconds. When `autoSlash` is on, a `/` is added
in front of a line that doesn't have one.

### Formulas

A formula is an arithmetic expression using `+ - * / ( )` and these variables:
- Control size: `width`, `height`.
- Screen: `screen_width`, `screen_height`.
- Safe-area edges: `top`, `left`, `right`, `bottom`.
- Other: `margin` and `preferred_scale`.

A formula that is invalid or uses an unknown name is rejected. Imported controls with a bad formula are centred,
and the import report warns about it. Dragging a control in the editor replaces its formula with a normal position.

Format 1 files still load without changes. Files newer than the supported format are refused.

## Importing Pojav / Mojo / Amethyst-style layouts

**Import** in the control editor accepts our format and the format used by PojavLauncher-family launchers
(PojavLauncher, MojoLauncher, Amethyst and others), detected by its `mControlDataList` key. Our importer reads
the format itself; it was written from the documented JSON structure, not from their code.

| Their field | Becomes |
|---|---|
| `version` | Versions 1 to 9 are supported. Up to version 8, keys are GLFW codes; from version 9 they are Android key codes. Version 1 positions are pixels. Versions 2 to 5 give the outline as a percentage of the size. |
| `scaledAt` | Sizes are scaled to dp as `width × 100 / scaledAt`. |
| `mControlDataList` | Buttons. `keycodes[4]` become key actions. `isToggle` becomes TOGGLE. `isSwipeable` and `passThruEnabled` map to `swipeable` and `passThrough`. |
| `dynamicX`, `dynamicY` | Formulas. `${…}` variables are translated. |
| `bgColor`, `opacity`, `strokeColor`, `strokeWidth`, `cornerRadius` | Same look, including transparent backgrounds with coloured outlines. |
| `displayInGame`, `displayInMenu` | Both set: `ALWAYS`. Only game: `IN_GAME`. Only menu: `IN_MENU`. Neither: `HIDDEN`. |
| `mDrawerDataList` | A drawer button. Its `buttonProperties` become their own controls, with the orientation kept. |
| `mJoystickDataList` | A joystick (WASD, plus sprint if the joystick has it). |
| Special keys | `-1`/`-10` keyboard. `-2` show or hide controls. `-3`/`-4`/`-6` left/right/middle mouse. `-5` virtual mouse. `-7`/`-8` scroll. `-9` menu. `-11` FPS counter (`fpsStyle` 0–4). `-12` chat command (`command`, `commandAutoSlash`). |

After an import the editor shows a short report: what was converted, and anything it could not convert or
had to change. Unknown key codes are dropped with a note. Layouts with more than 200 controls are cut to 200.
