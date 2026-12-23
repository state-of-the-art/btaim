package io.stateoftheart.btaim.hid

import java.text.Normalizer
import java.util.Locale

/**
 * How to type one character: one key press, or two when a dead key (accent) comes first.
 * Each press is `modifiers shl 8 or usage`.
 */
class Typed(val strokes: IntArray, val weak: Boolean)

/**
 * A keyboard layout as a host may have it: which key presses give which character.
 * The tables come from [KEYMAP_DATA] (standard PC layouts).
 */
class Keymap internal constructor(
    val id: String,
    /** Name for lists, e.g. "German". */
    val name: String,
    /** A few letters for tight places, e.g. "DE". */
    val short: String,
    private val directData: String,
    private val deadData: String,
) {
    // Character (or combining mark, for dead keys) -> level shl 8 or usage; see KEYMAP_DATA.
    private val direct: Map<Int, Int> by lazy { parse(directData) }
    private val dead: Map<Int, Int> by lazy { parse(deadData) }
    private val cache = HashMap<Int, Typed?>()

    private fun parse(data: String): Map<Int, Int> {
        val map = HashMap<Int, Int>(data.length)
        for (i in 0 until data.length - 1 step 2) map[data[i].code] = data[i + 1].code - 0x100
        return map
    }

    /** How to type the code point [cp] in this layout; null if the layout has no key for it. */
    fun type(cp: Int): Typed? = synchronized(cache) {
        if (cp in cache) cache[cp] else find(cp).also { cache[cp] = it }
    }

    private fun find(cp: Int): Typed? {
        when (cp) {
            '\n'.code -> return Typed(intArrayOf(Keys.ENTER), false)
            '\t'.code -> return Typed(intArrayOf(Keys.TAB), false)
        }
        val own = direct[cp]
        val space = direct[' '.code]
        // ' " ` ~ ^ are often dead keys; a dead key followed by Space gives the plain character.
        val mark = SPACING[cp]?.let { dead[it] }
        if (mark != null && space != null) {
            // An unshifted dead key beats a direct key that needs AltGr: AltGr levels are where
            // versions of the same layout disagree most.
            if (level(mark) <= 1 && (own == null || level(own) >= 2)) return Typed(intArrayOf(press(mark), press(space)), false)
        }
        if (own != null) return Typed(intArrayOf(press(own)), usage(own) in EXTRA_KEYS)
        if (mark != null && space != null) return Typed(intArrayOf(press(mark), press(space)), true)
        // A letter with an accent: the accent's dead key, then the letter.
        val parts = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFD)
        if (parts.codePointCount(0, parts.length) == 2) {
            val base = parts.codePointAt(0)
            val accent = dead[parts.codePointAt(Character.charCount(base))]
            val letter = direct[base]
            if (accent != null && letter != null) {
                return Typed(intArrayOf(press(accent), press(letter)), level(accent) >= 2 || usage(letter) in EXTRA_KEYS)
            }
        }
        return null
    }

    companion object {
        private fun level(code: Int) = code shr 8
        private fun usage(code: Int) = code and 0xFF
        private fun press(code: Int): Int {
            val mods = (if (level(code) and 1 != 0) Keys.SHIFT else 0) or (if (level(code) and 2 != 0) Keys.ALTGR else 0)
            return mods shl 8 or usage(code)
        }

        /** Keys that exist only on some keyboards: the ISO key next to left Shift and its Brazilian and Japanese cousins. */
        private val EXTRA_KEYS = setOf(0x64, 0x87, 0x89)

        /** Plain characters and the accent whose dead key can produce them. */
        private val SPACING = mapOf('^'.code to 0x302, '`'.code to 0x300, '~'.code to 0x303, '\''.code to 0x301, '"'.code to 0x308)
    }
}

/** Every keyboard layout the app can type in. */
object Keymaps {
    val all: List<Keymap> = KEYMAP_DATA.map { Keymap(it[0], it[1], it[2], it[3], it[4]) }
    private val byId = all.associateBy { it.id }

    operator fun get(id: String): Keymap? = byId[id]

    // Language (and where it matters, country) -> layout id, for a first guess at a new host's layouts.
    private val BY_LANGUAGE = mapOf(
        "en" to "us", "en-GB" to "gb", "en-IE" to "gb", "ru" to "ru", "uk" to "ua", "be" to "by", "kk" to "kz",
        "bg" to "bg", "mk" to "mk", "sr" to "rs", "de" to "de", "de-CH" to "ch", "fr" to "fr", "fr-CH" to "ch-fr",
        "fr-CA" to "ca", "fr-BE" to "be", "nl-BE" to "be", "es" to "latam", "es-ES" to "es", "pt" to "pt", "pt-BR" to "br",
        "it" to "it", "nl" to "nl", "da" to "dk", "nb" to "no", "nn" to "no", "no" to "no", "sv" to "se", "fi" to "fi",
        "is" to "is", "et" to "ee", "lv" to "lv", "lt" to "lt", "pl" to "pl", "cs" to "cz", "sk" to "sk", "hu" to "hu",
        "ro" to "ro", "hr" to "hr", "sl" to "si", "el" to "gr", "tr" to "tr", "he" to "il", "iw" to "il", "ar" to "ara",
        "fa" to "ir", "ka" to "ge", "hy" to "am", "az" to "az", "th" to "th", "ja" to "jp",
    )

    /** The layout a user of [locale] most likely has on their computers, if the app knows one. */
    fun forLocale(locale: Locale): String? = BY_LANGUAGE[locale.language + "-" + locale.country] ?: BY_LANGUAGE[locale.language]
}
