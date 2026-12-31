package app.york

import org.json.JSONObject

/** Names the owner has taught it: how each is written, and how it sounds. */
object Names {
    const val MOST = 200
    private val letters = Regex("""\p{L}[\p{L}\p{M}'’ -]{0,39}""")

    fun read(text: String): Map<String, String> = try { JSONObject(text).let { all -> all.keys().asSequence().associateWith(all::getString).toSortedMap(String.CASE_INSENSITIVE_ORDER) } } catch (_: org.json.JSONException) { emptyMap() }

    fun with(all: Map<String, String>, name: String, sound: String): Map<String, String> {
        val written = name.trim().replace('’', '\''); val said = sound.trim().replace('’', '\'')
        if (!letters.matches(written) || !letters.matches(said)) throw Refused("Use letters only, up to 40.")
        if (written.equals(said, true)) throw Refused("Write the second one the way it sounds.")
        val rest = all.filterKeys { !it.equals(written, true) }
        if (rest.size >= MOST) throw Refused("That's the most names it can hold. Remove one first.")
        return rest + (written to said)
    }

    /** For speaking: Machenour becomes Makenour. */
    fun say(text: String, all: Map<String, String>) = swap(text.replace('’', '\''), all)

    /** For finding a contact by how the name sounds: Makenour becomes Machenour. Never used on a message or a command. */
    fun hear(text: String, all: Map<String, String>) = swap(text, all.entries.associate { (written, said) -> said to written })

    /** The contacts that match a name. How it sounds only counts if nobody has the name as it was heard. */
    fun <T> find(people: List<T>, wanted: String, all: Map<String, String>, name: (T) -> String): List<T> {
        fun match(text: String): List<T> {
            val plain = Rules.simple(text); if (plain.isEmpty()) return emptyList()
            return people.filter { Rules.simple(name(it)) == plain }.ifEmpty { people.filter { " $plain " in " ${Rules.simple(name(it))} " } }
        }
        return match(wanted).ifEmpty { hear(wanted, all).let { if (it == wanted) emptyList() else match(it) } }
    }

    private fun swap(text: String, all: Map<String, String>): String {
        if (all.isEmpty()) return text
        val byLower = all.entries.associate { it.key.lowercase() to it.value }
        // One pass with the longest first, so a swapped name isn't swapped again.
        val any = all.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }
        return Regex("""(?<![\p{L}\p{M}])(?:$any)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE).replace(text) { byLower[it.value.lowercase()] ?: it.value }
    }
}
