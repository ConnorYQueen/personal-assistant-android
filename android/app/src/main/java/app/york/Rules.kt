package app.york

import java.text.Normalizer
import java.util.Base64
import org.json.JSONObject

data class Pairing(val url: String, val token: String, val pin: String)

sealed interface Spoken {
    data object Stop : Spoken
    data class Music(val command: String) : Spoken
    data class Play(val song: String, val artist: String?) : Spoken
    data class Text(val to: String, val message: String) : Spoken
    /** own: false for a question the app wrote itself, which must not count as the owner's words. */
    data class Ask(val text: String, val own: Boolean = true) : Spoken
}

object Rules {
    const val SPOTIFY = "com.spotify.music"
    /** Google Pay opens over other apps as part of this one. Nothing else in it is ever used. */
    const val GOOGLE = "com.google.android.gms"
    /** True for the Google Pay sheet: it names itself and shows an amount. */
    fun paySheet(lines: List<String>): Boolean = lines.any { Regex("\\b(?:google|g) ?pay\\b").containsMatchIn(simple(it)) } && lines.any { money.containsMatchIn(it) }
    private const val HIDDEN = "[code hidden]"

    /** This app itself, whatever ID it was built with. It must never work its own approvals and settings. */
    @Volatile var self = "app.york"
    private val neverPackages = setOf("android", "com.android.systemui", "com.android.shell", "com.android.stk",
        "com.samsung.android.lool", "com.samsung.android.forest", "com.google.android.apps.wellbeing", "com.oplus.battery", "com.oplus.phonemanager", "com.oplus.ota", "com.oneplus.security", "com.miui.powerkeeper")
    /** The apps that show this phone's settings pages, looked up when the app starts. */
    @Volatile var settingsApps: Set<String> = emptySet()
    private val neverParts = listOf("settings", "permissioncontroller", "packageinstaller", "shizuku", "securitycenter", "safecenter", "devicelock", "superuser", "magisk")

    fun neverUse(packageName: String): Boolean {
        val name = packageName.lowercase()
        return packageName == self || name in neverPackages || packageName in settingsApps || neverParts.any { it in name }
    }

    private val risky = Regex(
        "\\b(send|sent|post|share|reply|publish|submit|confirm|buy|purchase|pay|payment|order|checkout|check out|book|reserve|subscribe|upgrade|premium|" +
            "delete|remove|clear|erase|discard|trash|archive|block|report|follow|unfollow|leave|sign out|log out|logout|call|dial|accept|agree|allow|grant|" +
            "install|uninstall|transfer|donate|tip|bid|join|invite|yes|ok|okay|approve|cancel|save password|continue|start|try|trial|free|offer|plans?|redeem|claim|" +
            "unsubscribe|repost|retweet|resend|reorder|deactivate|withdraw|close account|connect|link|get|update|change|edit|rename|make public)\\b",
    )
    private val harmless = setOf("search", "back", "navigate up", "home", "menu", "close", "play", "pause", "next", "previous", "show more", "see all", "see more",
        "more options", "open navigation drawer", "close navigation drawer", "profile", "explore", "clear search", "cancel search")
    private val tabCount = Regex(" tab \\d+ of \\d+$")

    /** Plain navigation, which never needs asking. "Search YouTube" counts, but a long sentence that starts with "search" doesn't. */
    fun navigates(label: String): Boolean = simple(label).replace(tabCount, "").let { it in harmless || (it.startsWith("search ") && it.split(' ').size <= 2) }

    private val sensitiveNames = Regex("bank|pay|wallet|cash|venmo|zelle|money|financ|credit|invest|trad(e|ing)|broker|crypto|coin|robinhood|schwab|fidelity|chase|citi|amex|wells ?fargo|capital ?one|insur|tax|" +
        "shop|store|amazon|ebay|etsy|walmart|target|temu|shein|market|auction|ticket|uber|lyft|doordash|grubhub|instacart|" +
        "messag|messeng|chat|sms|whatsapp|telegram|signal|discord|slack|teams|snap|wechat|viber|mail|outlook|gmail|proton|" +
        "browser|chrome|firefox|opera|brave|duckduckgo|edge|emmx|instagram|facebook|katana|twitter|tiktok|musically|threads|reddit|linkedin|tinder|bumble|hinge|dating|" +
        "password|authenticat|1password|bitwarden|lastpass|dashlane|health|medical|mychart|infonow|bofa|usaa|truist|pharma|walgreens|\\bcvs|clinic|patient|therap|kaiser|aetna|cigna|\\bally\\b|dialer|phone|contacts")

    /** Apps where a wrong tap can cost money or reach other people. York won't offer the 10-minute approval in these. */
    fun sensitive(packageName: String, name: String) = sensitiveNames.containsMatchIn("$packageName $name".lowercase())

    /** For apps the owner hasn't trusted, plus Spotify's own word list. Trusted apps use trustedNeedsApproval. */
    fun needsApproval(packageName: String, label: String, viewName: String, english: Boolean): Boolean =
        if (packageName == SPOTIFY) risky("$label $viewName", english) else !navigates(label)

    /**
     * What a trusted app may not do without asking.
     * pieces: the button's own text, without buttons nested inside it. careful: a message or checkout screen, where any tap may commit something.
     * listRow: Android reports this as a row in a list, such as a chat or a post, so ordinary words in a long one don't count.
     */
    fun trustedNeedsApproval(pieces: List<String>, viewName: String, toggle: Boolean, careful: Boolean, listRow: Boolean, english: Boolean): Boolean {
        val label = pieces.joinToString(" ")
        val plain = simple(label)
        if (!english || plain.isEmpty() || toggle || viewCommits(viewName)) return true
        if (label.any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }) return true
        if (navigates(label)) return false
        if (careful) return true
        if (plain == "get directions" || ordering.matches(plain)) return false
        if (listRow && pieces.size >= 3) return pieces.any { piece -> simple(piece).let { it in answers || (it.split(' ').size <= 5 && commits.containsMatchIn(it)) || (it.split(' ').size <= 4 && risky(piece, true)) } }
        if (listRow && plain.split(' ').size > 12) return plain.split(' ').take(3).joinToString(" ").let { commits.containsMatchIn(it) || risky(it, true) }
        val rest = plain.replace(opening, " ").trim()
        return rest.isNotEmpty() && (risky(rest, true) || commits.containsMatchIn(rest) || risky(label.replace(Regex("(?i)\\b(edit|change)\\b"), " x "), true))
    }

    /** Names that open an order or a list of them. Nothing is bought until a later button, which is checked again. */
    private val ordering = Regex("^(start|begin) (an? |your |new |a new |my )?order$|^new order$|^(my |your |past |recent )?orders$|^order (history|ahead)$")

    /** Text written by an app or the agent, without line breaks or hidden characters that could make it pass for the phone's own words. */
    fun flat(text: String): String = text.replace(Regex("[\\p{C}\\p{Z}\\s]+"), " ").trim()

    /** A button's name, short enough to read out. */
    fun short(label: String): String = label.split(" · ", "\n").map(::flat).filter { it.isNotEmpty() }.take(2).joinToString(", ").let { if (it.length > 60) it.take(59).trimEnd() + "…" else it }

    private val spends = Regex("\\b(pay|buy|purchase|order|checkout|check out|subscribe|book|reserve|donate|tip|bid|trial|transfer|deposit|invest|reorder|repay)\\b")
    private val sends = Regex("\\b(send|resend|post|repost|share|reply|publish|tweet|retweet|comment|forward|call|dial|invite)\\b")
    private val removes = Regex("\\b(delete|remove|erase|clear|discard|trash|block|unfollow|unfriend|deactivate|cancel)\\b")

    /** Why the owner is being asked, in words they can act on. serious: it would be asked even in an app they trust. */
    fun why(label: String, app: String, serious: Boolean): String = simple(label).replace(Regex("\\bcancel any ?time\\b"), " ").trim().let {
        val costs = spends.containsMatchIn(it) || money.containsMatchIn(label) || "money" in it
        when {
            simple(label).isEmpty() -> "This button has no name, so I can't tell what it does."
            !serious -> "I'm asking because you haven't told me I can use $app freely."
            removes.containsMatchIn(it) -> if (costs) "This may spend money, or remove or cancel something." else "This may remove or cancel something."
            costs -> "This may spend or send money."
            sends.containsMatchIn(it) -> "This may send or share something."
            else -> "This may send, buy or change something, so I'm checking first."
        }
    }

    private val yes = Regex("^(?:(?:yes|yeah|yep|yup|sure|ok|okay|go ahead|do it|just do it|go for it|continue|proceed|approved|i approve|you have my (?:approval|permission)|that is fine|thats fine|sounds good|please|absolutely|of course|correct)\\b ?)+(?:(?:and )?(?:(?:place|submit|send|confirm) (?:it|(?:the|my) order)|order it|buy it|send it|tap it|delete it))?$")
    private val no = Regex("^(?:(?:no|nope|nah|dont|do not|dont do (?:it|that)|do not do (?:it|that)|stop|cancel|not now|no thanks|no thank you|never mind|nevermind)\\b ?)+$")
    /** A plain yes or no. Null for anything with more in it, such as "yes but add cheese", which is a new instruction and never a yes. */
    fun yesNo(said: String): Boolean? = said.lowercase().replace(Regex("['\u2019]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().let { if (no.matches(it)) false else if (it != "please" && yes.matches(it)) true else null }

    private val unfinished = Regex("\\b(?:and|or|but|with|to|the|a|an|of|for|from|in|on|at|my|some|then|also|plus|because|like|um|uh|er|hmm|so|if|when|that|is|are|can you|could you|i want|i need|i would like|id like|add|get|get me|order|text|call|tell|ask|send|play|open|search|find)$")
    /** How long a pause may be before a request counts as finished. An answer such as "yes" or "stop" needs no wait. */
    fun patience(said: String): Long = simple(said).let { when { it.isEmpty() || yesNo(said) != null || understand(said).let { one -> one == Spoken.Stop || one is Spoken.Music } -> 0L; unfinished.containsMatchIn(it) -> 5_000L; else -> 2_500L } }

    private val doing = Regex("^(?:place|pay|buy|order|send|submit|post|share|delete|remove|cancel|confirm|book|check ?out|continue|proceed|schedule|transfer|reply|publish|save|add|request|reserve|sign)\\b")
    /**
     * The question before a tap, as a person would ask it, with what matters for the answer: what is being sent, who or what it's about, and what it costs.
     * Null if that isn't known, or is too long to follow by ear. Then the question is shown instead.
     */
    fun aloud(label: String, app: String, serious: Boolean, fields: List<String>, named: List<String>, prices: List<String>, paying: Boolean = false): String? {
        val name = flat(label); val words = simple(label)
        if (words.isEmpty()) return null
        if (!serious) return "OK if I tap $name in $app?".takeIf { it.length <= 450 }
        val costs = paying || (prices.isNotEmpty() && Regex("\\b(?:continue|submit|upgrade|rent|done|agree|accept|next|start|join)\\b").containsMatchIn(words)) || spends.containsMatchIn(words) || Regex("\\b(?:confirm|complete|finish|swipe|slide|money)\\b").containsMatchIn(words)
        val sure = money.containsMatchIn(label) || prices.size == 1 || prices.any { Regex("(?i)\\btotal\\b").containsMatchIn(it) }
        if (named.isEmpty() || (costs && !sure)) return null
        // A message has to be heard, and all of it: links and some money signs aren't read out as written.
        if (sends.containsMatchIn(words) && fields.all { flat(it).isEmpty() }) return null
        if (!hearable(fields.joinToString("\n")) || (named + prices + label).any { one -> one.any { it in SIGNS } }) return null
        // The app's own words, said as such, because the wrong chat or item may be open.
        val parts = named.map { "It shows ${flat(it)}" } + fields.map(::flat).filter { it.isNotEmpty() }.map { "The text is: $it" } + prices.map(::flat).filter { it !in named.map(::flat) } +
            listOfNotNull("This may remove or cancel something".takeIf { removes.containsMatchIn(words) })
        return (parts.map { it.trimEnd('.') + "." } + if (doing.containsMatchIn(words)) "Ready to ${name.replaceFirstChar { it.lowercase() }} in $app?" else "OK if I tap $name in $app?").joinToString(" ").takeIf { it.length <= 450 }
    }

    private const val SIGNS = "\u20ac\u00a3\u00a5"
    /** False if reading it aloud would leave something out: a link is only called "a link", and some money signs and other alphabets are skipped. */
    fun hearable(text: String): Boolean = !link.containsMatchIn(text) && text.none { it in SIGNS || (it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN) }
    /** Who a Google Pay sheet pays: its first lines that aren't its own name, an email, a card or an amount. */
    fun payee(lines: List<String>): List<String> = about(lines.filterNot { "@" in it || Regex("\\b(?:google|g) ?pay\\b|\\d{4}|\\b(?:total|subtotal|tax)\\b").containsMatchIn(simple(it)) || money.containsMatchIn(it) })
    /** A button that sends what was typed, so the draft is gone after it. */
    fun sending(label: String): Boolean = Regex("\\bsubmit\\b").containsMatchIn(simple(label)) || sends.containsMatchIn(simple(label))
    private val link = Regex("(?i)https?:|www\\.|\\b[\\w-]+\\.[a-z]{2,}(?:/|\\b)")
    private val controls = Regex("^(?:(?:start )?(?:video|voice|audio)? ?call|more(?: options)?|options|info|details|conversation details|back|close|navigate up|emoji|attach\\w*|camera|gallery|help|\\d{1,2} \\d{2}(?: [ap]m)?)$")
    /** The lines most likely to say who or what a screen is about: the first ones that aren't just controls. */
    fun about(lines: List<String>): List<String> = lines.filterNot { navigates(it) || controls.matches(simple(it)) || simple(it).isEmpty() }.take(2)

    /** Boxes only the owner fills in, even when the app doesn't mark them as passwords. */
    private val ownersOnly = Regex("\\b(?:card (?:number|no|num)|cardnumber|cc (?:number|num|no|exp\\w*|csc|cvc)|cvc ?2|cvv ?2|csc|mm yy(?:yy)?|(?:\\d|four|six) digit \\w*|enter (?:the |your )?code|\\d{4} \\d{4} \\d{4}|credit card|debit card|cvv|cvc|cvn|security code|expir\\w*|one time (?:code|pass\\w*)|otp|verification code|confirmation code|auth\\w* code|passcode|password|pin|pin (?:code|number)|ssn|social security|routing number|account number)(?![\\p{L}\\p{N}])")
    fun ownersOnly(hint: String): Boolean = ownersOnly.containsMatchIn(simple(hint.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").replace(Regex("[_\\-./]+"), " ")))
    /** True for a box whose only use is searching, so its key can't send anything or open an address. */
    fun searchBox(hint: String): Boolean = simple(hint.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").replace('_', ' ')).let { Regex("\\bsearch\\b").containsMatchIn(it) && !Regex("\\b(?:message|chat|comment|reply|address|url|type a|say)\\b").containsMatchIn(it) }

    private val money = Regex("[$€£]\\s?\\d|\\d[.,]\\d{2}\\b(?!\\s?(?:mi|miles?|km|m|ft|stars?|%|lbs?|oz|kg|g|gb|mb|cal|hours?|hrs?|min)(?![a-z]))")
    /** The totals an app shows, which matter most before paying. The amount is often in the next line. */
    fun totals(lines: List<String>): List<String> = lines.mapIndexedNotNull { index, line ->
        if (line.length > 80 || !Regex("(?i)\\btotal\\b").containsMatchIn(line)) null
        else if (money.containsMatchIn(line)) line else lines.getOrNull(index + 1)?.takeIf { it.length < 20 && money.containsMatchIn(it) }?.let { "$line $it" }
    }.distinct().takeLast(3)

    /** The totals, or failing that the first prices. */
    fun prices(lines: List<String>): List<String> = totals(lines).ifEmpty { lines.filter { it.length <= 120 && money.containsMatchIn(it) }.distinct().take(3) }

    /** The same for names that are said the same way, such as Maps and Mapz, or "live 360" and Life360. */
    fun sound(name: String): String = simple(name).filter { it.isLetterOrDigit() }.replace("ph", "f").replace("ck", "k").replace('z', 's').replace('c', 'k').replace('q', 'k').replace('v', 'f').replace('y', 'i').replace(Regex("(.)\\1+"), "$1")

    /** These only open something in a trusted app. What they open is checked again. */
    private val opening = Regex("\\b(edit|change)\\b")
    private val answers = setOf("ok", "okay", "yes", "accept", "install", "continue", "done", "confirm", "proceed", "allow", "agree", "join", "get", "update", "exit", "leave")

    private val commits = Regex(
        "\\b(send|resend|pay|repay|buy|purchase|order|reorder|checkout|check out|delete|remove|erase|post|repost|publish|tweet|retweet|confirm|submit|transfer|donate|tip|bid|" +
            "subscribe|unsubscribe|book|reserve|share|forward|call|dial|like|unlike|love|react|vote|upvote|downvote|rate|comment|apply|sign|sign up|register|create account|" +
            "go live|record|unsend|unfriend|unmatch|unfollow|add friend|proceed|done|finish|turn on|turn off|exit|your story|my status|add to story|story|disconnect|mute|unmute|mark as|save|trial|cancel anytime|install|deactivate|donation|upload|withdraw|deposit|invest|sell|trade|swap|request|match|super like|block|report|" +
            "enviar|comprar|pagar|eliminar|borrar|publicar|envoyer|acheter|payer|supprimer|publier|senden|kaufen|bezahlen|loschen|inviare|acquista|paga|elimina)\\b",
    )
    private val commitStems = listOf("send", "submit", "purchase", "checkout", "delete", "publish", "payment", "confirm", "unsubscribe", "subscribe", "transfer")

    /** Button names inside apps are often run together, such as sendbutton or send2. */
    private fun viewCommits(viewName: String): Boolean {
        val words = viewName.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").split(Regex("[^A-Za-z]+")).map { it.lowercase() }.filter { it.isNotEmpty() && it != "sender" }
        return words.any { word -> word in setOf("pay", "buy", "order", "reply", "post", "tweet") || commitStems.any { word.startsWith(it) || word.endsWith(it) } }
    }

    private val searching = Regex("\\b(search|find|filter|where to)\\b")
    private val address = Regex("\\b(url|urlbar|address|location|omnibox|omnibar\\w*)\\b")
    private val paying = Regex("^(proceed to )?check ?out$|\\b(place (your )?order|payment method|order total|pay now|pay with|card ending|billing (address|details)|confirm (and pay|payment|transfer|order|purchase)|send money|transfer money|review order|1 tap buy|buy now|slide to (pay|buy|book|confirm|order))\\b")

    /** hint and viewName come from the app. What's typed in the box is left out, because the agent can choose that. */
    class Box(val hint: String, val viewName: String, val focused: Boolean)

    /** Any text box makes a screen careful unless the app itself says it's for searching. A web address box does while it's being edited, since opening an address can carry private text away. */
    fun carefulScreen(boxes: List<Box>, labels: List<String>): Boolean =
        boxes.any { box ->
            val words = simple("${box.hint} ${box.viewName.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").replace('_', ' ')}")
            if (address.containsMatchIn(words)) box.focused else !searching.containsMatchIn(words)
        } || labels.any { label -> simple(label).let { it.split(' ').size <= 6 && paying.containsMatchIn(it) } }

    private fun risky(label: String, english: Boolean): Boolean {
        val words = label.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_\\-./:]+"), " ").lowercase().trim()
        return !english || words.none { it.isLetterOrDigit() } || risky.containsMatchIn(words)
    }

    private val codeWords = Regex("\\b(codes?|otp|passcode|verification|verify|2fa|one[- ]time|pin|password|reset|confirm|security|log ?in|sign[- ]?in|authenticat\\w*)\\b", RegexOption.IGNORE_CASE)
    private val codes = Regex("(?<![\\w])(?:[A-Za-z]{1,3}-)?\\d(?:[ -]?\\d){3,9}(?![\\w])")

    private val sixDigits = Regex("(?<![\\w.,])\\d{3}[ -]?\\d{3}(?![\\w]|[.,]\\d)")
    private val mixed = Regex("\\b(?=[A-Za-z0-9]*\\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{5,12}\\b")
    private val links = Regex("(?i)\\b(?:https?://|www\\.)\\S+|\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)+/\\S*")

    fun mentionsCodes(text: String) = codeWords.containsMatchIn(text)

    fun hideCodes(text: String, sensitive: Boolean = mentionsCodes(text)): String {
        return sixDigits.replace(if (sensitive) codes.replace(text, HIDDEN) else text, HIDDEN)
    }

    /** Businesses text from short codes or names, so hide every number, mixed code and link they send. */
    fun hideInText(sender: String, body: String): String {
        val business = sender.any(Char::isLetter) || sender.count(Char::isDigit) < 7
        return if (business || mentionsCodes(body)) mixed.replace(codes.replace(links.replace(body, "[link hidden]"), HIDDEN), HIDDEN) else hideCodes(links.replace(body, "[link hidden]"))
    }

    fun simple(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        .replace(Regex("['’]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Names first (starts with, then a word starts with, then contains), then package names. Ties keep their order. */
    fun <T> searchApps(apps: List<T>, query: String, name: (T) -> String, packageName: (T) -> String): List<T> {
        val words = simple(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return apps
        return apps.mapNotNull { app ->
            val label = simple(name(app))
            val tier = when {
                label.startsWith(words.joinToString(" ")) -> 0
                words.all { " $it" in " $label" } -> 1
                words.all { it in label } -> 2
                words.all { it in simple(packageName(app)) } -> 3
                else -> return@mapNotNull null
            }
            tier to app
        }.sortedBy { it.first }.map { it.second }
    }

    private val notSongs = Regex("^more options\\b")
    private val songMark = Regex("(?:^|[·•\\n,])\\s*song\\s*(?=[·•\\n,]|$)", RegexOption.IGNORE_CASE)

    /** Only rows Spotify itself marks as "Song" count, so a button or offer can't pass as a title. */
    fun pickSong(rows: List<String>, song: String, artist: String?): Int? {
        val title = simple(song)
        val by = artist?.let(::simple)?.ifEmpty { null }
        if (title.isEmpty()) return null
        return rows.mapIndexedNotNull { index, raw ->
            val row = " ${simple(raw)} "
            if (" $title " !in row || (by != null && " $by " !in row) || notSongs.containsMatchIn(row.trim()) || !songMark.containsMatchIn(raw)) null
            else index to (if (row.trim().startsWith(title)) 1 else 0)
        }.maxWithOrNull(compareBy({ it.second }, { -it.first }))?.first
    }

    /** The row minus the words that were asked for: what's left must look harmless too. */
    fun songExtras(row: String, song: String, artist: String?): String =
        listOfNotNull(simple(song), artist?.let(::simple), "song").filter { it.isNotEmpty() }.fold(" ${simple(row)} ") { left, part -> left.replace(" $part ", " ") }.trim().ifEmpty { "row" }

    fun phoneNumber(value: String): String? =
        value.trim().takeIf { Regex("\\+?[0-9 ().-]{7,24}").matches(it) }?.let { (if (it.startsWith("+")) "+" else "") + it.filter(Char::isDigit) }?.takeIf { it.count(Char::isDigit) in 7..15 }

    fun understand(heard: String): Spoken {
        val said = heard.trim().replace(Regex("^(hey |ok |okay )?york[, ]+", RegexOption.IGNORE_CASE), "").trimEnd('.', '!', '?', ' ')
        val plain = said.replace(fillers, "")
        when (simple(plain)) {
            "stop", "york", "cancel", "stop everything", "cancel that", "stop that" -> return if (simple(plain) == "york") Spoken.Ask(heard.trim()) else Spoken.Stop
            "pause", "pause music", "stop music", "pause the music", "stop the music" -> return Spoken.Music("pause")
            "play", "resume", "play music", "resume music", "keep playing" -> return Spoken.Music("play")
            "next", "skip", "next song", "skip this", "skip this song", "skip song" -> return Spoken.Music("next")
            "previous", "go back a song", "previous song", "last song" -> return Spoken.Music("previous")
            "volume up", "louder", "turn it up" -> return Spoken.Music("volume_up")
            "volume down", "quieter", "turn it down" -> return Spoken.Music("volume_down")
        }
        val any = RegexOption.IGNORE_CASE
        Regex("^(?:send a )?(?:text|message)(?: to)? (.{1,60}?),? (?:saying|that says|and say|to say)[,:]? (.{1,1000})$", any).matchEntire(plain)?.let { return Spoken.Text(it.groupValues[1], it.groupValues[2]) }
        Regex("^play (.{1,120}?) by (.{1,80}?)(?: (?:on|in) spotify)?$", any).matchEntire(plain.replace(instead, ""))?.let { return Spoken.Play(it.groupValues[1], it.groupValues[2]) }
        Regex("^play (?:the song )?(.{1,120}?) (?:on|in) spotify$", any).matchEntire(plain.replace(instead, ""))?.let { return Spoken.Play(it.groupValues[1], null) }
        return Spoken.Ask(heard.trim())
    }

    /** Small words people start with. They only count when a request the phone knows comes right after them, since songs and names can start with them too. */
    private val fillers = Regex("^(?:(?:and|so|um|uh|okay|ok|please|now|then|actually|wait|no|yes|yeah|can you|could you|would you|will you)[, ]+)+(?=(?:play|resume|pause|stop|skip|next|previous|louder|quieter|volume|turn it|cancel|(?:send a )?(?:text|message))\\b)", RegexOption.IGNORE_CASE)
    private val instead = Regex(",? instead$", RegexOption.IGNORE_CASE)

    private val vague = Regex("^(?:some|something|any|anything|again|back|a|an|my|our|more|that|this|it|both|all|songs?|music)\\b|^the (?:latest|new|newest|next|last|first|news|radio|best|top)\\b|" +
        "\\b(?:playlist|album|podcast|episode|radio|station|mix|music|songs|video|movie|show|audiobook|season|trailer|game)s?\\b|\\b(?:on|in|from) (?:my|the|youtube|netflix|hulu|disney|peacock|pandora|apple|amazon|tidal|soundcloud|max|prime|tv)\\b|\\b(?:and|then) (?:then|turn|set|open|text|send|tell|add|put)\\b")

    /** "Play Redbone" names a song, so the phone can find it by itself. Null if working out what to play needs a model. */
    fun plainSong(text: String): Spoken.Play? = Regex("^play (?:the song )?(.{1,60})$", RegexOption.IGNORE_CASE)
        .matchEntire(text.trim().replace(fillers, "").trimEnd('.', '!', '?', ' ').replace(instead, ""))?.groupValues?.get(1)?.takeUnless { vague.containsMatchIn(simple(it)) }?.let { Spoken.Play(it, null) }

    private fun oneOf(vararg all: String) = all.toSet()
    private val offs = oneOf("cancel", "cancel that", "cancel it", "never mind", "nevermind", "forget it", "forget that", "forget about it")
    private val checks = oneOf("what are you doing", "are you done", "are you done yet", "are you still working", "are you still working on it", "are you working on it", "hows it going", "how is it going", "whats taking so long", "what is taking so long", "is it done", "is it done yet")
    private val closings = oneOf("no", "nope", "no thanks", "no thank you", "thanks", "thank you", "ok", "okay", "ok thanks", "okay thanks", "ok thank you", "okay thank you", "thats all", "that is all", "thatll be all", "im good", "all good", "got it", "cool", "great", "perfect", "great thanks", "bye", "goodbye")

    /** Ends the current request without turning the assistant off, which "stop" does. */
    fun callsOff(text: String) = simple(text).replace(Regex("^(?:(?:and|so|um|uh|okay|ok|please|now|then|actually|wait|no|yeah|just|can you|could you|oh|hey) )+"), "").removeSuffix(" please") in offs
    fun asksProgress(text: String) = simple(text) in checks
    /** The end of a conversation, when nothing was asked. */
    fun closes(text: String) = simple(text) in closings

    private val offers = Regex("\\b(?:i can|i could|would you like|do you want|want me to|let me know|should i|shall i|tell me (?:which|what|who|when|where)|which (?:one|of)|if youd like|if you want|just say)\\b")
    /** True if an answer wants a reply, such as a question or an offer to do more. */
    fun wantsReply(answer: String) = answer.trim().split(Regex("(?<=[.!?])\\s+")).takeLast(2).any { it.trimEnd().endsWith("?") || offers.containsMatchIn(simple(it)) }

    private val notTitles = Regex("^(?:add|answer|arrive|bring|come|drive|drop|eat|feed|head|leave|let|lock|meet|pass|pick|put|run|sit|sleep|stand|start|stay|swing|unlock|wait|wake|walk|wash|water|ask|be|book|buy|call|cancel|check|clean|close|create|do|email|file|find|finish|get|give|go|look|make|message|move|open|order|pay|post|read|remind|remove|reply|review|search|send|set|show|start|stop|submit|summarize|take|tell|text|turn|update|what|whats|when|where|who|why|how|write)\\b")
    private val notArtists = Regex("^(?:\\d|noon|midnight|tomorrow|tonight|today|monday|tuesday|wednesday|thursday|friday|saturday|sunday|next|end|email|text|phone|mail|myself|then|me|you|us|him|it|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\b")

    /** "Redbone by Childish Gambino" with no verb is a song. Null if it could be something else. */
    fun songBy(text: String): Spoken.Play? = Regex("^(.{1,80}?) by (.{1,60})$", RegexOption.IGNORE_CASE).matchEntire(text.trim().trimEnd('.', '!', ' '))
        ?.let { Spoken.Play(it.groupValues[1].trim(), it.groupValues[2].trim()) }
        ?.takeIf { play -> understand(text) is Spoken.Ask && !notTitles.containsMatchIn(simple(play.song)) && !notArtists.containsMatchIn(simple(play.artist!!)) }

    /** The best guess when there's no model to ask. */
    fun song(text: String): Spoken.Play? = songBy(text) ?: Regex("^play (?:the song )?(.{1,120})$", RegexOption.IGNORE_CASE).matchEntire(text.trim().trimEnd('.', '!', '?', ' '))?.let { Spoken.Play(it.groupValues[1], null) }

    fun pairing(code: String): Pairing? = try {
        val json = JSONObject(String(Base64.getUrlDecoder().decode(code.trim().removePrefix("york://pair#"))))
        Pairing(json.getString("u"), json.getString("t"), json.getString("p").lowercase())
            .takeIf { Regex("wss://[A-Za-z0-9.-]+(:\\d{1,5})?/device").matches(it.url) && it.token.length in 32..200 && Regex("[0-9a-f]{64}").matches(it.pin) }
    } catch (_: Exception) { null }

    /** An API key on screen, such as on the page that creates one, is never passed on. */
    fun hideKeys(text: String) = text.replace(Regex("(?:\\b(?:gsk_|xai-|AIza)|sk-)[A-Za-z0-9_-]{12,}"), "[API key hidden]")

    /** A command still counts when it starts with the assistant's own name, such as "Luna, stop". */
    fun understand(heard: String, name: String, word: String): Spoken =
        understand(request(heard, name, word)).let { if (it is Spoken.Ask) Spoken.Ask(heard.trim()) else it }

    fun request(heard: String, name: String, word: String) = withoutWake(withoutWake(heard, name), word)

    /** People often repeat the wake phrase at the start of the request. */
    fun withoutWake(heard: String, word: String): String =
        heard.replace(Regex("^\\s*(hey|hi|okay|ok)?[\\s,]*${Regex.escape(word)}\\b[\\s,.!]*", RegexOption.IGNORE_CASE), "").ifBlank { heard }
}
