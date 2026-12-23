# btaim

btaim turns an Android phone into a Bluetooth keyboard, touchpad and remote control for
computers, TVs, media boxes and consoles. The host needs no software: it sees the phone as
an ordinary Bluetooth keyboard and mouse.

You build your own remotes from buttons and touchpads on a grid, type on the host with the
phone's keyboard in any of 52 keyboard layouts, and can add infrared buttons for devices
that have no Bluetooth.

| | | | |
|:-:|:-:|:-:|:-:|
| <img src="docs/screenshots/main.png" width="190" alt="Main screen: touchpad, mouse buttons, keys and media buttons"> | <img src="docs/screenshots/typing.png" width="190" alt="Typing bar with the phone's keyboard open"> | <img src="docs/screenshots/editor.png" width="190" alt="Layout editor with a selected button"> | <img src="docs/screenshots/action.png" width="190" alt="Editing what a button does"> |
| Touchpad and buttons | Typing on the host | Layout editor | What a button does |
| <img src="docs/screenshots/layouts.png" width="190" alt="Keyboard layouts of a host and their hotkeys"> | <img src="docs/screenshots/devices.png" width="190" alt="Devices screen with the ways to add a host"> | <img src="docs/screenshots/main-light.png" width="190" alt="Main screen in the light theme"> | <img src="docs/screenshots/media-light.png" width="190" alt="Media layout in the light theme"> |
| Layouts of a host | Adding a host | Light theme | Built-in media layout |

## Features

**Mouse and keyboard over Bluetooth**

- Works with anything that accepts a Bluetooth keyboard or mouse: Windows, Linux, macOS,
  Android TV, smart TVs, consoles.
- Remembers hosts and reconnects to the last one on start. One host is connected at a time.
- Three ways to add a host: search for it from the app, type its Bluetooth address (for
  devices that never show up in a search), or make the phone visible and add it from the
  host's Bluetooth settings.
- Keeps the connection while the app is in the background; the notification has a Stop button.

**Touchpad**

- One finger moves the pointer, a tap is a left click, tap-and-drag drags.
- Two-finger tap is a right click, three-finger tap a middle click.
- Two fingers scroll vertically and horizontally.
- Each gesture can be switched off per touchpad. Pointer speed, scroll speed and scroll
  direction are in the settings.

**Your own layouts**

- Buttons and touchpads of any size on a grid, with captions and colours.
- A button can press keys and key combinations, media and system keys (volume, play,
  home, back...), mouse buttons, type a text, change the host's keyboard layout, send an
  infrared code, or run a macro of such steps with pauses.
- Key and mouse buttons can latch: one tap holds, the next releases.
- A zone of the layout can be marked to hide while the phone's keyboard is open, so the
  rest stays usable.
- Layouts can be duplicated, exported to a file and imported again.

**Typing with the phone's keyboard**

- What you type appears on the host as you type, corrections included.
- Keys that do not type text (arrows, Esc, Tab, F-keys, Ctrl/Alt/Win combinations) are
  passed through, so on-screen keyboards with PC keys, such as Hacker's Keyboard, can be
  used to the full.
- 52 host keyboard layouts, and automatic switching between the layouts of a host; see
  [Typing in several languages](#typing-in-several-languages).
- Password mode hides what you type and asks the keyboard not to suggest or learn it.
- Paste the phone's clipboard on the host, or send text from any app with Share.

**Infrared**

- Sends codes through the phone's IR emitter: NEC, extended NEC, Samsung32, Sony SIRC
  (12, 15 and 20 bit), RC5, RC6, and raw timings or Pronto hex.
- Imports signals from Flipper Zero `.ir` files.
- Codes cannot be learned from a remote: Android has no API for receiving infrared.

**Other**

- Light and dark theme, following the system by default.
- No Internet permission: what you type goes to the connected host and nowhere else.

## Requirements

- Android 9 or newer, on a phone whose Bluetooth includes the HID Device profile. Most
  phones have it; where a manufacturer left it out, the app reports that its keyboard
  service cannot start.
- A host that accepts Classic Bluetooth keyboards and mice.
- For infrared buttons: a phone with an IR emitter.

## Getting started

There are no prebuilt packages yet: [build the app](#building) and install the APK.

1. Open btaim and allow "Nearby devices" (the Bluetooth permission of Android 12 and newer).
2. Open the menu, then **Devices**, and add a host in one of three ways:
   - **Search nearby**: open the Bluetooth settings on the host so that it is visible, pick
     it from the list and confirm the pairing on both sides.
   - **Connect by address**: for hosts that stay hidden, such as some TVs and media boxes.
     The address is usually in the host's settings under "About" or "Status".
   - **Make visible**: then add the phone from the host's Bluetooth settings, like any
     keyboard.
3. Use the touchpad and buttons. The keyboard icon opens the typing bar, the pencil opens
   the layout editor.

If the host was paired with the phone before btaim was running, it may not have noticed the
keyboard: remove the pairing on both sides and pair again.

Only one app at a time can be the phone's Bluetooth keyboard. If another one is active,
close it and press Start in btaim.

## Typing in several languages

A Bluetooth keyboard sends key positions, not letters: the keyboard layout that is active on
the host decides what appears. To type a text, btaim has to know which layouts the host has
and press the keys that produce each character there.

Set this up per host in **Devices → ⋮ → Typing**:

1. List the host's keyboard layouts, in the same order as on the host.
2. Choose how the app switches between them:
   - **Off**: you switch the layout on the host yourself.
   - **With one hotkey**: the app presses the host's "next layout" hotkey as many times as
     needed.
   - **With a hotkey per layout**: the most reliable, since the app and the host cannot get
     out of step.
3. Make sure the hotkeys exist on the host:
   - Windows: Settings → Time & language → Typing → Advanced keyboard settings → Input
     language hot keys.
   - Linux: desktop settings usually offer Alt+Shift or Win+Space for the next layout; the
     XKB option `grp:caps_select` gives Caps Lock for the first layout and Shift+Caps Lock
     for the second.
   - macOS: Keyboard Shortcuts → Input Sources.

While typing, the chip next to the field shows the layout the app believes the host is in.
If the wrong letters appear, tap it to correct the app.

Characters that none of the host's layouts can produce are skipped, and the app says so.

Supported layouts: English (US, UK, US international, Dvorak, Colemak), Russian, Ukrainian,
Belarusian, Kazakh, Bulgarian (two variants), Macedonian, Serbian (Cyrillic and Latin),
German, Swiss German, Swiss French, French, Belgian, Canadian French, Spanish, Latin
American Spanish, Portuguese, Brazilian Portuguese, Italian, Dutch, Danish, Norwegian,
Swedish, Finnish, Icelandic, Estonian, Latvian, Lithuanian, Polish, Czech, Slovak,
Hungarian, Romanian, Croatian, Slovenian, Greek, Turkish (Q and F), Hebrew, Arabic, Persian,
Georgian, Armenian, Azerbaijani, Thai and the Japanese keyboard (Latin letters).

## Permissions

| Permission | Why |
|---|---|
| Nearby devices (Bluetooth connect, advertise, scan) | Acting as a Bluetooth keyboard, becoming visible, searching for hosts. The search is declared as not used for location. |
| Location, on Android 9 to 11 only | Those versions require it for a Bluetooth search. |
| Notifications, foreground service | Keeping the connection while the app is in the background. |
| Infrared | Sending IR codes. |

## Building

You need JDK 21 and the Android SDK with platform 37.2 and build tools 37. Point the build
at the SDK with `ANDROID_HOME` or with `sdk.dir=...` in `local.properties`.

```sh
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest    # unit tests
```

A signed release is made by `build.sh`. It asks for the keystore password, runs the tests,
builds the release APK and writes `btaim-<version>.apk`:

```sh
KEYSTORE=/path/to/release.keystore ./build.sh
```

Without `KEYSTORE` it uses `~/Documents/state-of-the-art_release.keystore`; `KEY_ALIAS`
selects the key if the keystore holds several. The password is never stored or put on a
command line.

### Keyboard layout tables

`app/src/main/java/io/stateoftheart/btaim/hid/KeymapData.kt` is generated. To add a layout
or refresh the tables, edit the list in `tools/gen_keymaps.py` and run it on a Linux machine
with libxkbcommon and xkeyboard-config (Debian: `libxkbcommon0`, `xkb-data`):

```sh
python3 tools/gen_keymaps.py
```

## Source layout

```
app/src/main/java/io/stateoftheart/btaim/
    MainActivity.kt, App.kt, Runner.kt   screens' entry point, start-up, running button actions
    data/    layouts, hosts and settings, and their storage as JSON files
    hid/     Bluetooth HID device, key codes, host keyboard layouts, typing
    ir/      infrared protocols and file formats
    ui/      screens, layout editor, touchpad gestures, theme
app/src/test/                            unit tests
tools/gen_keymaps.py                     generator of the keyboard layout tables
build.sh                                 signed release build
```

## Limitations

- Classic Bluetooth only. Hosts that accept only Bluetooth Low Energy keyboards are not
  supported.
- The layout tables describe the standard PC layouts as defined by xkeyboard-config. Where an
  operating system has its own version of a layout (macOS often does), rarely used symbols
  may sit on other keys.
- With one "next layout" hotkey the app cannot see the host's actual layout; if you change it
  on the host yourself, correct the app with the chip next to the typing field.

## License

btaim is licensed under the Apache License, Version 2.0; see [LICENSE](LICENSE).

The keyboard layout tables are derived from
[xkeyboard-config](https://www.freedesktop.org/wiki/Software/XKeyboardConfig/), which is
distributed under MIT-style licences. The app is built with AndroidX, Jetpack Compose and
kotlinx.serialization, all under the Apache License 2.0.
