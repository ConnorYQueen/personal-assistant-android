package app.york

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Decides what the small model on the phone may answer. It makes facts up and doesn't always notice when it's asked for one, so it isn't left to decide:
 * only what is clearly everyday chat goes to it, and anything else goes to the online model.
 */
object Smalltalk {
    private val hello = Regex("^(?:hey|hi|hello|yo|howdy|good (?:morning|afternoon|evening|night)|sup|whats up)(?: (?:there|buddy|friend|again|you))?(?: how are you(?: doing)?(?: today)?| hows it going)?$")
    private val thanks = Regex("^(?:ok |okay |aw |wow |great |cool )?(?:thanks|thank you)(?: (?:so much|a lot|again|buddy|friend|youre (?:the best|awesome|great|amazing|so (?:nice|sweet|funny))|i appreciate (?:it|you)))*$")
    private val praise = Regex("^(?:youre|you are) (?:so |really |very |pretty |such a )?(?:the best|awesome|great|amazing|funny|hilarious|cute|sweet|nice|cool|smart|good friend|silly|weird)(?: you know(?: that)?)?$")
    private val joke = Regex("^(?:can you |could you |please )?(?:tell|give) (?:me|us) (?:a|another|one more) (?:(?:funny|good|bad|dad|silly|new|quick|clean|cheesy) )?joke(?: please)?$|^(?:please )?(?:make me (?:laugh|smile)|cheer me up)$")
    private val you = Regex("^(?:and |so )?(?:how are you|how have you been|hows it going|hows your day|how was your (?:day|night|weekend)|are you (?:real|human|a robot|happy|sad|bored|lonely|tired|okay|ok|excited|alive|awake|my friend|mad at me|having fun)|do you (?:ever )?(?:sleep|dream|get (?:bored|tired|lonely|sad)|have (?:feelings|friends|a favorite (?:color|song|food|season|holiday))|like me|love me|miss me|like (?:your job|being (?:a robot|an assistant)))|whats your favorite (?:color|food|season|holiday|song|animal|thing(?: to do)?)|did you (?:miss me|sleep well))(?: (?:doing|feeling|today|tonight|this morning|right now|so far|too|really))*$")
    private val me = Regex("^(?:(?:oh|man|wow|ugh|well|so|yeah|no) )*(?:i (?:just |really )?(?:feel|felt|had|got|love|hate|miss|am|was)|im|ive (?:had|been)|(?:today|yesterday|work|school|my (?:day|night|week|weekend|morning|boss|job|coworkers?)) (?:was|is|has been|went)|its been a)\\b.*$")
    /** Words that ask for something, or need real knowledge or care. Better one too many than one too few, because the online model answers small talk well too. */
    private val beyond = Regex("\\b(?:who|whom|whos|whose|what|whats|when|whens|where|wheres|why|which|how|does|did|is it|is there|are there|can|could|would|should|will|tell|explain|define|mean|means|" +
        "need|needs|want|wants|wanna|gonna|going to|help|remind|reminder|remember|forget|text|call|calls|message|messages|email|emails|send|sent|open|play|pause|stop|start|set|turn|find|search|look|looking|google|order|ordered|buy|bought|pay|paid|bill|book|add|delete|remove|show|check|read|write|post|navigate|directions|drive|schedule|cancel|alarm|timer|appointment|meeting|calendar|flight|ticket|app|apps|screen|volume|music|song|photo|download|" +
        "weather|news|score|game|price|cost|costs|money|bank|tax|taxes|loan|debt|rent|law|legal|lawyer|sue|police|arrested|fired|" +
        "sick|ill|hurt|hurts|hurting|pain|ache|fever|dizzy|bleeding|blood|chest|breathe|breathing|doctor|hospital|medicine|medication|pill|pills|dose|drug|drugs|drunk|overdose|pregnant|allergic|allergy|poison|emergency|accident|crash|" +
        "suicide|suicidal|kill|killing|die|died|dies|dying|dead|death|funeral|harm|cutting|worthless|hopeless|depressed|depression|panic|abuse|abused|abusive|hit me|hits me|unsafe|scared|afraid|threatened|alone|end it|give up|lost|" +
        "hungry|thirsty|late|locked|stuck|broke|broken|let|ping|ring|snooze|give|take|capital|tallest|biggest|president|kick|kicked|icon|icons|character)\\b")
    private val numbers = Regex("\\d")

    /** following: it answers something this model just said. names: the apps the owner lets the assistant use. */
    fun fits(asked: String, following: Boolean, names: Collection<String>): Boolean {
        val said = Rules.simple(asked); val count = said.split(' ').size
        if (said.isEmpty() || count > 40 || Rules.hideKeys(asked) != asked) return false
        if (listOf(hello, thanks, praise, joke, you).any { it.matches(said) }) return true
        if (beyond.containsMatchIn(said) || numbers.containsMatchIn(said) || '?' in asked || names.any { name -> Rules.simple(name).let { it.length > 2 && " $it " in " $said " } }) return false
        // A sentence about themselves, or a reply. Single sentences only: "I had a great day. The Eiffel Tower" is more than chat.
        return me.matches(said) || following
    }

    fun rules(name: String, known: String, now: LocalDateTime) = "You are $name, a warm, funny friend who lives on the owner's phone. You chat out loud, so talk like a person: one or two short sentences, no lists, no symbols, no emoji. It is ${now.format(DateTimeFormatter.ofPattern("EEEE, h a", Locale.US))}.\n" +
        "You only do small talk: feelings, their day, jokes, encouragement, and questions about you.\n" +
        "Call pass_on, and say nothing else, whenever they ask about anything in the world (people, places, animals, characters, films, sports, history, science, prices, health, law, money), want something done, or ask about their own plans, messages or apps. You don't know facts, and guessing is not allowed.\n" +
        "Never say you did, sent, set, saved or checked something, and never offer to." + if (known.isEmpty()) "" else "\nAbout the owner, only to be a better friend: ${known.take(1_200)}"

    private val claims = Regex("\\b(?:i|ive|i have|i just|ill|i will|i can|let me|im going to) (?:just |already |now |go ahead and )?(?:sent|send|set|saved|save|texted|text|called|call|ordered|order|booked|book|added|add|turned|turn|opened|open|checked|check|looked|look|searched|search|found|find|played|play|reminded|remind|scheduled|schedule)\\b")
    /** Null if the answer can't be used: it handed the question over, or says it did something it can't do. */
    fun clean(text: String): String? {
        val plain = text.replace(Regex("[*_#`~]|[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]"), "").replace(Regex("\\s+"), " ").trim()
        if (plain.isEmpty() || "pass on" in Rules.simple(text) || '{' in plain || '<' in plain || claims.containsMatchIn(Rules.simple(plain))) return null
        return plain
    }

    private val wrong = Regex("^(?:(?:no|nope|hey|um|actually|sorry|but)[, ]+)*(?:that(?:'s|s| is| was) (?:wrong|not (?:right|true|correct|it|what i (?:asked|said|meant))|incorrect)|that isn(?:'t|t) (?:right|true|correct)|that didn(?:'t|t) work|(?:you're|youre|you are|you were) wrong|you got (?:that|it) wrong|wrong answer)(?:$|[.,!;: ]+(.*)$)", RegexOption.IGNORE_CASE)
    /** Null unless the owner says the last answer was wrong. Otherwise whatever they add about it. */
    fun correction(asked: String): String? = wrong.find(asked.trim().replace('’', '\''))?.let { it.groupValues[1].trim() }
}
