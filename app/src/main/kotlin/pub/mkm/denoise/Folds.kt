package pub.mkm.denoise

import org.json.JSONObject

/**
 * What the user folded or unfolded in the list of Spaces, by name: [Seen.place] for a Space, [machine]
 * for a connection, and [host] for a Host. Only the phone knows this. What the user didn't touch is as usual:
 * a Space as it is on its Mac, the others open.
 */
data class Folds(private val changed: Map<String, Boolean> = emptyMap()) {
    fun open(name: String, usual: Boolean): Boolean = changed[name] ?: usual

    /** Opens or folds something. What is as usual again gets forgotten, so that it follows the Mac again. */
    fun with(name: String, open: Boolean, usual: Boolean) = Folds(if (open == usual) changed - name else changed + (name to open))

    /** Without what belongs to the [connection] with this id. */
    fun without(connection: String) = Folds(changed.filterKeys { it != machine(connection) && !it.startsWith("$connection ") })

    fun write(): String = JSONObject(changed).toString()

    companion object {
        fun machine(connection: String) = "machine $connection"

        /** No Space has such a name, because its id has no blank. */
        fun host(connection: String, name: String) = "$connection host $name"

        /** Reads what [write] wrote, or nothing. */
        fun read(text: String?): Folds {
            val o = JSONObject(text ?: return Folds())
            return Folds(o.keys().asSequence().associateWith(o::getBoolean))
        }
    }
}
