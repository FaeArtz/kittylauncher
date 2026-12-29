# Building a widget for kittylauncher

A widget is one text file in the language OWL (`name.owl`). It sits on the home screen of an Android phone, 4 cells wide.
You write it, the user looks at a preview and at its permissions, and only the user can add it.

1. Read this file and the examples in `examples/` next to it.
2. Write the widget into the folder this file is in, for example `moon-phase.owl`. Short lowercase names with dashes.
3. Run `purr widget moon-phase.owl`. It checks the file and either prints what is wrong, with the line, or hands the
   widget to kittylauncher. Fix and run it again until it says ok.
4. Tell the user to press the home button: the preview is waiting there.

To change a widget later, edit the same file and run `purr widget` again.

## Shape

```owl
widget "coffee" {
  size: 2x2
  meta { owl: 10; description: "Counts your coffees, tap to add one"; version: "1.0"; license: "MIT" }

  state cups = 0 persist
  state day = "" persist
  source now = clock every 1m
  let today = fmtTime(now, "yyyy-MM-dd")
  let count = day == today ? cups : 0

  Column {
    fill: true
    align: center
    justify: center
    gap: 4
    onTap: { cups = count + 1; day = today }
    Text { text: "${count}"; style: title; color: count > 4 ? magenta : accent }
    Text { text: count == 1 ? "coffee" : "coffees"; style: label }
  }
}
```

- `size: 4x2` is width x height in cells, width 1 to 4. One cell is about 85 dp. `padding: 0` for pictures up to the edge.
- `state x = value` changes when you assign to it in a handler. `persist` keeps it after a restart.
- `let x = expression` is worked out again whenever something in it changes. There are no other variables.
- `if … { } else { }` and `for item in list { }` work between nodes. Expressions use `a ? b : c`, `a ?? b`, `"text ${x}"`.
- Several statements in one handler: `onTap: { a = 1; b = 2 }`.

## Nodes

`Column`, `Row`, `Flow`, `Box`, `Grid`, `Text`, `Button`, `Progress`, `Ring`, `Sparkline`, `Spacer`, `Slider`, `Input`, `Image`,
`Canvas`, `Shader`, `Browser`, `Popup`.

- Common: `fill: true`, `weight: 1`, `width`, `height`, `size`, `padding`, `radius`, `background`, `onTap`, `onLongPress`.
- `Column` and `Row`: `gap`, `align: start|center|end`, `justify: start|center|end`, `scroll: true`.
- `Text`: `text`, `style: title|label|small`, `color`, `fontSize`, `bold: true`, `maxLines`.
- `Input`: `text`, `placeholder`, `onChange: x = value`, `onSubmit: { … }`.
- `Progress` and `Ring`: `value`, `max`, `color`. `Sparkline`: `values`, `color`.
- `Canvas` draws with `rect(x, y, w, h, fill: …, radius: …)`, `circle(x, y, r, …)`, `line(x1, y1, x2, y2, stroke: …, width: …)`,
  `arc`, `path`, `text("…", x, y, size: …, color: …, align: center)` and `rotate(degrees, x, y) { … }`. `width` and `height` are its size.

## Colors

Use the names, they follow the theme of the user: `accent`, `foreground`, `background`, `surface`, `muted`, `border`, `magenta`, `cyan`,
`purple`, `blue`, `red`, `green`, `yellow`, `orange`. `alpha(accent, 0.3)` and `mix(purple, magenta, 0.5)` make new ones.
Fixed colors like `#ff00ff` look wrong as soon as the theme changes.

## Data

A source is `null` until its first answer, so always handle that.

```owl
widget "sources" {
  size: 4x2
  source now = clock every 1m
  source battery = android.battery every 30s
  source kernel = cmd("uname -r") every 1h
  source page = http("https://wttr.in/Berlin?format=j1") every 30m json status timeout 20s
  Column {
    Text { text: fmtTime(now, "HH:mm") }
    Text { text: battery == null ? "…" : "${battery.level}%" }
    Text { text: kernel ?? "…"; style: small }
    Text { text: page == null ? "…" : page.ok ? page.out.current_condition[0].temp_C : "offline" }
  }
}
```

- `cmd("…")` runs in Arch Linux on the phone, `file("~/…")` reads a file there, `http("https://…")` needs https and a fixed host.
- The phone gives `android.battery`, `android.media`, `android.calendar` and `android.modes`.
- Actions for handlers: `x = run("command")`, `terminal("command")`, `url("https://…")`, `copy("text")`, `refresh()`.
- The user sees every command, host and file before adding the widget. Ask for as little as possible and never build commands
  out of text that came from the network. If a widget works without Linux and network, build it that way.

## Functions

Numbers: `min max clamp round floor ceil abs sqrt pow sin cos lerp random`. Text: `len trim upper lower split join replace contains
startsWith pad fixed`. Lists: `range map filter find any all count sum sort sortBy take drop first last reverse`, for example
`map(range(5), i => i * 2)`. Time in seconds: `fmtTime(now, "EEE d MMM")`, `parseTime`, `fmtAgo`, `fmtDuration`. Data: `parseJson`, `num`, `str`.

## Movement

`time` counts the seconds, and whatever reads it is drawn 30 times a second. Put `fps: 15` in the widget if that is enough, it
saves battery. Leave `time` out if nothing moves.

## Feeding the agent room

The built-in widget `agent room` shows the Claude Code sessions of the phone. It also shows agents from anywhere else, if
something writes them to `~/.local/state/kittylauncher/agents-feed.json` in Arch (a sync tool, a script, `scp` from your
computer). Nothing is read from the network unless you set that up.

```json
{
  "v": 1,
  "at": 1800000000,
  "agents": [
    { "name": "fix-login", "state": "work", "since": 1799999000 },
    { "name": "laptop", "state": "wait", "since": 1799999500, "at": 1799999990 }
  ],
  "stats": [ { "name": "queued", "value": 7 }, { "name": "week", "value": 40, "max": 100 } ]
}
```

- `state` is `work`, `wait` (it needs the user) or `done` (asleep). Anything else counts as `done`.
- Times are in seconds since 1970. `since` sorts the desks. `at` is the last sign of life, per agent or once for the whole
  file: after 30 minutes without one a cat falls asleep, after 12 hours it leaves. So write the file again from time to time.
- `stats` is optional, up to four short numbers shown in the corner.
- There are twelve desks. With more agents, those who wait come first, then those who work.

To fetch the same JSON from an https address instead, copy the widget and swap its `extra` source, keeping the name:

```owl
source extra = http("https://example.org/agents.json") every 30s
```

A second value of `http` sends headers, for example `{ "Authorization": "Bearer …" }`. The widget then holds your secret,
so do not pass that copy on.
