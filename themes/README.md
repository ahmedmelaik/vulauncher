# Vulauncher themes (.vtheme)

A theme is a zip named `<id>.vtheme`. Apply it with **Settings → Backup & restore → Apply a theme file**. It replaces the home layout (widgets included), merges its settings, colours the icons and sets the wallpaper. The layout it replaces is kept as an automatic backup.

`python3 -I themes/tools/pack.py themes dist` packs every folder here. `themes/tools/preview.html` draws the themes in a browser (serve `themes/` over http, open `tools/preview.html?t=../<id>`).

## theme.json

```json
{
  "format": "vulauncher-theme-1",
  "id": "woods",                      // letters, digits, - and _; the folder it unpacks to
  "name": "Quiet Woods",
  "wallpaper": "wallpaper.jpg",       // optional, a file in the zip
  "fonts": { "head": "fonts/Teko.ttf" },   // names that decorations use, to files in the zip
  "grid": { "cols": 4, "rows": 9 },   // home grid; positions count half cells, so 8 x 18 here
  "icons": { "mono": true, "bg": ["#1C1C1C"], "fg": "#FFFFFF" },  // optional: one-colour icons (Android 13+)
  "settings": { "dock": "off", "labels": "off", ... },  // any launcher settings, as in a backup file
  "items": [ ... ]
}
```

Every item has `x`, `y`, `w`, `h` in half cells (and `page`, default 0). Items later in the list draw on top.

An app slot: `"apps": ["org.telegram.messenger", "role:messages"]`, the first one installed that isn't already used. Roles: phone, messages, camera, browser, gallery, music, maps, email, calendar, contacts, calculator, files, settings, clock, store, video, notes.

A decoration: `"deco": { ... }`. It moves, resizes and goes like a widget. All keys are optional:

| key | what it does |
| --- | --- |
| `text` | Text. `{t:<pattern>}` is the date or time ([SimpleDateFormat](https://developer.android.com/reference/java/text/SimpleDateFormat) patterns: `HH:mm`, `EEEE`, `d MMM yyyy`), `{battery}` the battery %, `{status}` charging / discharging, `{greeting}` Good morning / afternoon / evening / night. `\n` breaks a line. |
| `font`, `size`, `color` | A name from `fonts` (or a system family such as `sans-serif-medium`), size in sp (0 fills the space; text that doesn't fit shrinks), colour. |
| `align`, `valign` | start / center / end, top / center / bottom. |
| `upper`, `spacing`, `lineHeight` | Capitals, letter spacing in em, line height multiplier. |
| `caption` | A small line under the text. |
| `bg`, `radius`, `margin`, `padding` | Background colour (#RRGGBB or #AARRGGBB), corner radius, outer and inner space in dp. |
| `stroke`, `strokeColor` | An outline. |
| `shadow`, `shadowColor`, `light` | A soft shadow (blur in dp); `light` adds a pale one above-left for a raised look. |
| `image` | A picture from the zip, filling the box. |
| `ring`, `ringColor`, `trackColor`, `ringWidth` | `"battery"`: a ring filled to the battery level. |
| `symbol`, `symbolColor`, `symbolBg` | A launcher symbol before the text: search, flashlight, clock, play, prev, next, settings, apps... |
| `tap` | calendar, alarms, gallery, music, or an action code: search, drawer, flashlight, notifications, app:&lt;pkg&gt;/&lt;cls&gt;/&lt;user&gt;... |

The fonts here are from Google Fonts under the SIL Open Font License (`fonts/licenses`). The wallpapers and pictures were drawn for these themes.
