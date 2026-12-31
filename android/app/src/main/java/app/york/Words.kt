package app.york

/** Writes a reply the way it should be said, because the built-in voices stumble over prices, times and phone numbers. */
object Words {
    private val ones = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
    private val tens = " | |twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety".split("|")
    private val scales = listOf(1_000_000_000L to "billion", 1_000_000L to "million", 1_000L to "thousand", 100L to "hundred")
    private val firsts = mapOf("one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth")

    fun number(value: Long): String {
        if (value < 20) return ones[value.toInt()]
        if (value < 100) return tens[(value / 10).toInt()] + if (value % 10 > 0) " " + ones[(value % 10).toInt()] else ""
        val (size, name) = scales.first { value >= it.first }
        return number(value / size) + " " + name + if (value % size > 0) " " + number(value % size) else ""
    }

    private fun ordinal(value: Long): String {
        val words = number(value); val last = words.substringAfterLast(' ')
        return words.dropLast(last.length) + (firsts[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th")
    }

    private fun digits(text: String) = text.filter { it in '0'..'9' }.map { ones[it - '0'] }.joinToString(" ")

    /** A whole number as written, such as 1,200. Codes and very long ones are read a digit at a time. */
    private fun whole(text: String): String {
        val plain = text.replace(",", "")
        return if (plain.length > 9 || (plain.length > 1 && plain[0] == '0')) digits(plain) else number(plain.toLong())
    }

    private fun decimal(text: String) = whole(text.substringBefore('.')) + if ('.' in text) " point " + digits(text.substringAfter('.')) else ""

    private fun year(value: Int) = when {
        value in 2000..2009 -> number(value.toLong())
        value % 100 == 0 -> number(value / 100L) + " hundred"
        value % 100 < 10 -> number(value / 100L) + " oh " + ones[value % 100]
        else -> number(value / 100L) + " " + number(value % 100L)
    }

    private const val NUM = """[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+"""
    private val link = Regex("""\b(?:https?://|www\.)\S+[^\s.,;:!?)]""", RegexOption.IGNORE_CASE)
    private val money = Regex("""\$\s?($NUM)(?:\.([0-9]+))?(?:\s?(thousand|million|billion|k|m|b)\b)?""", RegexOption.IGNORE_CASE)
    private val clock = Regex("""\b([01]?[0-9]|2[0-3]):([0-5][0-9])(?:\s?([ap])\.?m\b(?:\.(?!\s*$|\s+(?-i:\p{Lu})))?)?""", RegexOption.IGNORE_CASE)
    private val hour = Regex("""\b(1[0-2]|[1-9])\s?([ap])\.?m\b(?:\.(?!\s*$|\s+(?-i:\p{Lu})))?""", RegexOption.IGNORE_CASE)
    private val phone = Regex("""(?<![\w.])\+?(?:[0-9]{1,3}[ .-])?\(?[0-9]{3}\)?[ .-][0-9]{3}[ .-][0-9]{4}\b|(?<![\w.-])[0-9]{3}-[0-9]{4}\b|(?<!\w)\+[0-9]{7,15}\b|\b[0-9]{10,15}\b""")
    private val nth = Regex("""\b([0-9]{1,9})(?:st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)
    private val percent = Regex("""\b((?:$NUM)(?:\.[0-9]+)?)\s?%""")
    private val years = Regex("""\b(?:19|20)[0-9][0-9]\b(?![,.][0-9])""")
    private val plain = Regex("""(?:$NUM)(?:\.[0-9]+)?""")

    fun say(text: String): String {
        var said = link.replace(text, "a link")
        said = money.replace(said) { found ->
            val amount = found.groupValues[1]; val cents = found.groupValues[2]
            val scale = when (found.groupValues[3].lowercase()) { "" -> ""; "k", "thousand" -> " thousand"; "m", "million" -> " million"; else -> " billion" }
            when {
                scale.isNotEmpty() -> decimal(amount + if (cents.isEmpty()) "" else ".$cents") + scale + " dollars"
                cents.isNotEmpty() && cents.length != 2 -> decimal("$amount.$cents") + " dollars"
                cents.isEmpty() || cents == "00" -> whole(amount) + if (amount == "1") " dollar" else " dollars"
                amount == "0" -> number(cents.toLong()) + if (cents == "01") " cent" else " cents"
                else -> whole(amount) + (if (amount == "1") " dollar" else " dollars") + " and " + number(cents.toLong()) + if (cents == "01") " cent" else " cents"
            }
        }
        said = clock.replace(said) { found ->
            val (h, m, half) = found.destructured
            val minutes = when { m != "00" -> if (m[0] == '0') " oh " + ones[m[1] - '0'] else " " + number(m.toLong()); half.isEmpty() -> if (h.toInt() in 1..12) " o'clock" else " hundred"; else -> "" }
            number(h.toLong()) + minutes + (if (half.isEmpty()) "" else " ${half.uppercase()}M")
        }
        said = hour.replace(said) { number(it.groupValues[1].toLong()) + " ${it.groupValues[2].uppercase()}M" }
        // Pauses between the groups make a phone number easier to follow.
        said = phone.replace(said) { found -> found.value.split(Regex("""[^0-9]+""")).filter(String::isNotEmpty).joinToString(", ") { digits(it) } }
        said = nth.replace(said) { ordinal(it.groupValues[1].toLong()) }
        said = said.replace(Regex("""(?<![\w.)-])[-−](?=[0-9])"""), "minus ").replace(Regex("""(?<=[0-9])\s?°\s?([CF])\b""")) { " degrees " + if (it.groupValues[1] == "F") "Fahrenheit" else "Celsius" }.replace(Regex("""(?<=[0-9])\s?°"""), " degrees")
        said = percent.replace(said) { decimal(it.groupValues[1]) + " percent" }
        said = years.replace(said) { year(it.value.toInt()) }
        said = plain.replace(said) { found ->
            // Keeps a space where a number touches a word, as in "5G".
            val before = found.range.first.let { it > 0 && said[it - 1].isLetter() }; val after = found.range.last.let { it + 1 < said.length && said[it + 1].isLetter() }
            (if (before) " " else "") + decimal(found.value) + if (after) " " else ""
        }
        said = said.replace("&", " and ").replace("@", " at ").replace("+", " plus ").replace("=", " equals ").replace('’', '\'').replace('‘', '\'')
        return said.replace(Regex("""\s*(?:\n+|[—–·•|])\s*"""), ". ").replace(Regex("""[^\p{L}\p{M}\s.,;:!?'"()/-]"""), " ")
            .replace('/', ' ').replace(Regex("""([.!?,;:])(?:\s*\.)+"""), "$1").replace(Regex("""\s+"""), " ").replace(Regex(""" ([.,!?;:])"""), "$1").trim().trimStart('.', ' ')
    }

    /** Short pieces, so the first can be heard while the next is being made. */
    fun parts(text: String, most: Int = 160): List<String> = text.split(Regex("""(?<=[.!?])\s+""")).flatMap { sentence ->
        val out = ArrayList<String>(); var rest = sentence.trim()
        while (rest.length > most) {
            val cut = rest.lastIndexOfAny(charArrayOf(',', ';', ':'), most - 1).takeIf { it > 30 } ?: rest.lastIndexOf(' ', most - 1).takeIf { it > 0 } ?: (most - 1)
            out += rest.take(cut + 1).trim(); rest = rest.drop(cut + 1).trim()
        }
        out + rest
    }.filter { part -> part.any(Char::isLetter) }

    private val word = Regex("""\p{L}[\p{L}\p{M}']*""")

    /** The slower voices leave out a word they don't know, so it's spelled with ones they do. */
    fun known(text: String, knows: (String) -> Boolean) = word.replace(text) { found ->
        val said = java.text.Normalizer.normalize(found.value, java.text.Normalizer.Form.NFD).replace(Regex("""\p{M}"""), "").trimEnd('\'')
        val low = said.lowercase()
        when {
            knows(low) -> said
            low.endsWith("'s") && knows(low.dropLast(2) + "s") -> said.dropLast(2) + "s"
            else -> pieces(low.replace("'", ""), knows)
        }
    }

    /** The fewest pieces, and even ones, so Makenour is "ma ken our" and not "ma keno ur". A letter by itself is a last resort. */
    private fun pieces(word: String, knows: (String) -> Boolean): String {
        if (knows(word) || word.length > 40) return word
        val cost = IntArray(word.length + 1) { if (it == 0) 0 else Int.MAX_VALUE }; val from = IntArray(word.length + 1)
        for (end in 1..word.length) for (start in 0 until end) {
            val size = end - start
            val more = if (size == 1) 5_000 else if (knows(word.substring(start, end))) 1_000 + size * size else continue
            if (cost[start] + more < cost[end]) { cost[end] = cost[start] + more; from[end] = start }
        }
        val out = ArrayList<String>(); var end = word.length
        while (end > 0) { out += word.substring(from[end], end); end = from[end] }
        return out.reversed().joinToString(" ")
    }
}
