package io.stateoftheart.btaim.hid

/**
 * Keeps the typing field and the host in step when the app empties the field itself (after
 * Send, after a key that went straight to the host, with the clear button).
 *
 * The field is only a local echo: every change of its text is replayed on the host as
 * backspaces plus new characters. Emptying it is not such a change, the host keeps the text.
 * But until the emptied field has been drawn, the on-screen keyboard is still editing the text
 * from before, and whatever it does then (typically: finishing the word it was composing)
 * arrives as that old text again. Compared with an empty field it would look like new typing
 * and the host would get the whole text a second time. So until [drawn], incoming text is
 * compared with what the keyboard is really editing: the removed text plus what came since.
 */
class LocalEcho {
    /** One change of the field: what to do on the host, and what the field shows afterwards. */
    data class Edit(val backspaces: Int, val typed: String, val shown: String)

    /** Text that is on the host and still in the keyboard's hands, but no longer in the field. */
    private var hidden = ""

    /** True from the moment the field was emptied until that has been drawn. */
    var pending = false
        private set

    /** The app emptied the field, which showed [text]. */
    fun cleared(text: String) {
        if (text.isEmpty()) return
        hidden = if (pending) hidden + text else text
        pending = true
    }

    /** The field has been drawn as the app left it: the keyboard starts from that now. */
    fun drawn() {
        pending = false
        hidden = ""
    }

    /** The keyboard reports [new] as the text; the field shows [shown]. */
    fun edit(shown: String, new: String): Edit {
        if (!pending) return diff(shown, new, new)
        val edit = diff(hidden + shown, new, if (new.startsWith(hidden)) new.substring(hidden.length) else "")
        // The keyboard changed the removed text itself (a late correction): all of it stays out of the field.
        if (!new.startsWith(hidden)) hidden = new
        return edit
    }

    private fun diff(old: String, new: String, shown: String): Edit {
        val keep = old.commonPrefixWith(new).length
        return Edit(old.length - keep, new.substring(keep), shown)
    }
}
