#!/usr/bin/env python3
"""Generates app/src/main/java/io/stateoftheart/btaim/hid/KeymapData.kt: which key types which character
in each keyboard layout the app can type on a host.

The tables are read from the XKB layout database of the machine this runs on
(xkeyboard-config, through libxkbcommon), so they describe the standard PC layouts.

    python3 tools/gen_keymaps.py            # rewrite KeymapData.kt
    python3 tools/gen_keymaps.py --print de # show one layout instead

Needs: libxkbcommon and xkb-data (Debian: libxkbcommon0, xkb-data).
"""
import ctypes
import ctypes.util
import os
import subprocess
import sys

# id, XKB layout, XKB variant, name shown to the user, short label for the typing bar
LAYOUTS = [
    ("us", "us", "", "English (US)", "EN"),
    ("gb", "gb", "", "English (UK)", "GB"),
    ("us-intl", "us", "intl", "English (US, international)", "INT"),
    ("dvorak", "us", "dvorak", "English (Dvorak)", "DV"),
    ("colemak", "us", "colemak", "English (Colemak)", "CM"),
    ("ru", "ru", "", "Russian", "RU"),
    ("ua", "ua", "", "Ukrainian", "UA"),
    ("by", "by", "", "Belarusian", "BY"),
    ("kz", "kz", "", "Kazakh", "KZ"),
    ("bg", "bg", "", "Bulgarian", "BG"),
    ("bg-phonetic", "bg", "phonetic", "Bulgarian (phonetic)", "BG-P"),
    ("mk", "mk", "", "Macedonian", "MK"),
    ("rs", "rs", "", "Serbian (Cyrillic)", "SR"),
    ("rs-latin", "rs", "latin", "Serbian (Latin)", "SR-L"),
    ("de", "de", "", "German", "DE"),
    ("ch", "ch", "", "German (Switzerland)", "CH"),
    ("ch-fr", "ch", "fr", "French (Switzerland)", "CH-F"),
    ("fr", "fr", "", "French", "FR"),
    ("be", "be", "", "Belgian", "BE"),
    ("ca", "ca", "", "French (Canada)", "CA"),
    ("es", "es", "", "Spanish", "ES"),
    ("latam", "latam", "", "Spanish (Latin America)", "LA"),
    ("pt", "pt", "", "Portuguese", "PT"),
    ("br", "br", "", "Portuguese (Brazil)", "BR"),
    ("it", "it", "", "Italian", "IT"),
    ("nl", "nl", "", "Dutch", "NL"),
    ("dk", "dk", "", "Danish", "DK"),
    ("no", "no", "", "Norwegian", "NO"),
    ("se", "se", "", "Swedish", "SE"),
    ("fi", "fi", "", "Finnish", "FI"),
    ("is", "is", "", "Icelandic", "IS"),
    ("ee", "ee", "", "Estonian", "EE"),
    ("lv", "lv", "", "Latvian", "LV"),
    ("lt", "lt", "", "Lithuanian", "LT"),
    ("pl", "pl", "", "Polish", "PL"),
    ("cz", "cz", "", "Czech", "CZ"),
    ("sk", "sk", "", "Slovak", "SK"),
    ("hu", "hu", "", "Hungarian", "HU"),
    ("ro", "ro", "", "Romanian", "RO"),
    ("hr", "hr", "", "Croatian", "HR"),
    ("si", "si", "", "Slovenian", "SI"),
    ("gr", "gr", "", "Greek", "GR"),
    ("tr", "tr", "", "Turkish (Q)", "TR"),
    ("tr-f", "tr", "f", "Turkish (F)", "TR-F"),
    ("il", "il", "", "Hebrew", "HE"),
    ("ara", "ara", "", "Arabic", "AR"),
    ("ir", "ir", "", "Persian", "FA"),
    ("ge", "ge", "", "Georgian", "KA"),
    ("am", "am", "", "Armenian", "HY"),
    ("az", "az", "", "Azerbaijani", "AZ"),
    ("th", "th", "", "Thai", "TH"),
    ("jp", "jp", "", "Japanese keyboard (Latin letters)", "JP"),
]

# Keys that carry characters: Linux evdev code -> HID usage. When a layout has the same character
# in several places, the one needing fewer modifiers wins, then the key that comes first here.
LETTER_USAGE = {c: 0x04 + i for i, c in enumerate("abcdefghijklmnopqrstuvwxyz")}
KEYS = (
    [(41, 0x35)]
    + [(2 + i, 0x1E + i) for i in range(10)] + [(12, 0x2D), (13, 0x2E)]
    + [(16 + i, LETTER_USAGE[c]) for i, c in enumerate("qwertyuiop")] + [(26, 0x2F), (27, 0x30)]
    + [(30 + i, LETTER_USAGE[c]) for i, c in enumerate("asdfghjkl")] + [(39, 0x33), (40, 0x34), (43, 0x31)]
    + [(44 + i, LETTER_USAGE[c]) for i, c in enumerate("zxcvbnm")] + [(51, 0x36), (52, 0x37), (53, 0x38)]
    + [(57, 0x2C)]
    # The extra key of ISO keyboards, then the extra keys of Brazilian and Japanese ones.
    + [(86, 0x64), (89, 0x87), (124, 0x89)]
)
# Not every keyboard (and not every system's version of a layout) has these keys, so a
# character is taken from them only if no other key has it.
EXTRA = {0x64, 0x87, 0x89}

# Dead keys the app knows how to use: XKB keysym name -> the combining mark it stands for.
DEAD = {
    "dead_grave": 0x300, "dead_acute": 0x301, "dead_circumflex": 0x302, "dead_tilde": 0x303,
    "dead_macron": 0x304, "dead_breve": 0x306, "dead_abovedot": 0x307, "dead_diaeresis": 0x308,
    "dead_hook": 0x309, "dead_abovering": 0x30A, "dead_doubleacute": 0x30B, "dead_caron": 0x30C,
    "dead_horn": 0x31B, "dead_belowdot": 0x323, "dead_belowcomma": 0x326, "dead_cedilla": 0x327,
    "dead_ogonek": 0x328,
}

SHIFT, LEVEL3 = 0x01, 0x80  # XKB modifier masks: Shift, Mod5 (AltGr)


class Names(ctypes.Structure):
    _fields_ = [(n, ctypes.c_char_p) for n in ("rules", "model", "layout", "variant", "options")]


def load():
    x = ctypes.CDLL(ctypes.util.find_library("xkbcommon"))
    u32, vp = ctypes.c_uint32, ctypes.c_void_p
    x.xkb_context_new.restype = vp
    x.xkb_keymap_new_from_names.restype = vp
    x.xkb_keymap_new_from_names.argtypes = [vp, ctypes.POINTER(Names), ctypes.c_int]
    x.xkb_keymap_num_levels_for_key.argtypes = [vp, u32, u32]
    x.xkb_keymap_key_get_syms_by_level.argtypes = [vp, u32, u32, u32, ctypes.POINTER(ctypes.POINTER(u32))]
    x.xkb_keymap_key_get_mods_for_level.argtypes = [vp, u32, u32, u32, ctypes.POINTER(u32), ctypes.c_size_t]
    x.xkb_keymap_key_get_mods_for_level.restype = ctypes.c_size_t
    x.xkb_keysym_get_name.argtypes = [u32, ctypes.c_char_p, ctypes.c_size_t]
    x.xkb_keysym_to_utf32.argtypes = [u32]
    x.xkb_keysym_to_utf32.restype = u32
    x.xkb_keymap_unref.argtypes = [vp]
    return x


def read_layout(x, ctx, layout, variant):
    """Returns (direct, dead): character -> stroke and combining mark -> stroke, where a
    stroke is (level, usage) and level is 0 plain, 1 Shift, 2 AltGr, 3 Shift+AltGr."""
    names = Names(b"evdev", b"pc105", layout.encode(), variant.encode(), b"")
    km = x.xkb_keymap_new_from_names(ctx, ctypes.byref(names), 0)
    if not km:
        raise SystemExit("XKB cannot build layout %s(%s)" % (layout, variant))
    direct, dead = {}, {}
    for evdev, usage in KEYS:
        key = evdev + 8
        for lvl in range(x.xkb_keymap_num_levels_for_key(km, key, 0)):
            syms = ctypes.POINTER(ctypes.c_uint32)()
            if x.xkb_keymap_key_get_syms_by_level(km, key, 0, lvl, ctypes.byref(syms)) != 1:
                continue
            masks = (ctypes.c_uint32 * 16)()
            n = x.xkb_keymap_key_get_mods_for_level(km, key, 0, lvl, masks, 16)
            # Only what a keyboard without Caps Lock tricks can press: Shift and AltGr.
            usable = [masks[i] for i in range(n) if masks[i] & ~(SHIFT | LEVEL3) == 0]
            if not usable:
                continue
            m = min(usable, key=lambda v: bin(v).count("1"))
            level = (1 if m & SHIFT else 0) + (2 if m & LEVEL3 else 0)
            buf = ctypes.create_string_buffer(64)
            x.xkb_keysym_get_name(syms[0], buf, 64)
            name = buf.value.decode()
            cp = x.xkb_keysym_to_utf32(syms[0])
            if name in DEAD:
                table, char = dead, DEAD[name]
            elif 0x20 <= cp <= 0xFFFF and not 0xD800 <= cp <= 0xDFFF and not 0x7F <= cp < 0xA0:
                table, char = direct, cp
            else:
                continue
            rank = (usage in EXTRA, level)
            old = table.get(char)
            if old is None or rank < (old[1] in EXTRA, old[0]):
                table[char] = (level, usage)
    x.xkb_keymap_unref(km)
    return direct, dead


def encode(table):
    """char, stroke, char, stroke... with a stroke written as the character 0x100 + level * 0x100 + usage."""
    out = []
    for char in sorted(table):
        level, usage = table[char]
        out.append("\\u%04X\\u%04X" % (char, 0x100 + level * 0x100 + usage))
    return "".join(out)


def main():
    x = load()
    ctx = x.xkb_context_new(0)
    if len(sys.argv) > 2 and sys.argv[1] == "--print":
        for ident, layout, variant, name, short in LAYOUTS:
            if ident == sys.argv[2]:
                direct, dead = read_layout(x, ctx, layout, variant)
                mods = ["", "Shift+", "AltGr+", "Shift+AltGr+"]
                for char in sorted(direct):
                    print("%s  U+%04X  %s0x%02X" % (chr(char), char, mods[direct[char][0]], direct[char][1]))
                for char in sorted(dead):
                    print("dead U+%04X  %s0x%02X" % (char, mods[dead[char][0]], dead[char][1]))
        return
    version = subprocess.run(["pkg-config", "--modversion", "xkeyboard-config"], capture_output=True, text=True).stdout.strip() or "unknown"
    lines = [
        "// Generated by tools/gen_keymaps.py from xkeyboard-config %s. Do not edit: run the script again." % version,
        "package io.stateoftheart.btaim.hid",
        "",
        "/**",
        " * One row per keyboard layout: id, name, short label, characters, dead keys.",
        " * The last two are pairs of (character, key press); a key press is the character",
        " * 0x100 + level * 0x100 + HID usage, level being 0 plain, 1 Shift, 2 AltGr, 3 Shift+AltGr.",
        " * For dead keys the character is the combining mark the key adds. Read by [Keymaps].",
        " */",
        "internal val KEYMAP_DATA: Array<Array<String>> = arrayOf(",
    ]
    for ident, layout, variant, name, short in LAYOUTS:
        direct, dead = read_layout(x, ctx, layout, variant)
        print("%-12s %3d characters, %2d dead keys" % (ident, len(direct), len(dead)), file=sys.stderr)
        lines.append('    arrayOf("%s", "%s", "%s",' % (ident, name, short))
        lines.append('        "%s",' % encode(direct))
        lines.append('        "%s"),' % encode(dead))
    lines.append(")")
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app/src/main/java/io/stateoftheart/btaim/hid/KeymapData.kt")
    with open(path, "w", encoding="ascii") as f:
        f.write("\n".join(lines) + "\n")
    print("wrote", os.path.normpath(path), file=sys.stderr)


if __name__ == "__main__":
    main()
