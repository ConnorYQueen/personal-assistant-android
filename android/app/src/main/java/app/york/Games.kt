package app.york

import kotlin.math.abs

/** from is -1 when a piece is put down instead of moved. over: squares passed on a longer jump, with the ones that were taken in between. */
data class Move(val from: Int, val to: Int, val promote: Char = ' ', val over: List<Int> = emptyList())

/** A board at one moment. It never changes: a move makes a new one, so thinking ahead can't disturb the real game. */
abstract class Game {
    enum class Kind(val label: String) { TICTACTOE("Tic-tac-toe"), CHESS("Chess"), CHECKERS("Checkers"), FOUR("Four in a row") }
    abstract val kind: Kind
    abstract val columns: Int
    abstract val rows: Int
    /** ' ' is empty. Capital letters belong to the first player. Square 0 is top left. */
    abstract val board: CharArray
    /** 1 for the first player, -1 for the second. */
    abstract val turn: Int
    abstract val moves: List<Move>
    abstract fun after(move: Move): Game
    /** From the view of whoever is to move, when nothing is decided yet. */
    abstract fun score(): Int
    /** Null while the game goes on, 0 for a draw, otherwise the winner. */
    abstract val result: Int?
    open val check: Boolean get() = false
    /** How deep to look for easy, medium and hard. */
    abstract val depths: IntArray
    /** The move in words, as seen from this board. */
    abstract fun say(move: Move): String

    fun owner(square: Int) = board[square].let { if (it == ' ') 0 else if (it.isUpperCase()) 1 else -1 }
    fun name(square: Int) = "${'a' + square % columns}${rows - square / columns}"

    companion object {
        fun new(kind: Kind): Game = when (kind) { Kind.TICTACTOE -> TicTacToe(); Kind.CHESS -> Chess(); Kind.CHECKERS -> Checkers(); Kind.FOUR -> Four() }
    }
}

class TicTacToe(override val board: CharArray = CharArray(9) { ' ' }, override val turn: Int = 1) : Game() {
    override val kind = Kind.TICTACTOE; override val columns = 3; override val rows = 3; override val depths = intArrayOf(1, 3, 9)
    override val moves get() = if (result != null) emptyList() else board.indices.filter { board[it] == ' ' }.map { Move(-1, it) }
    override fun after(move: Move) = TicTacToe(board.copyOf().also { it[move.to] = if (turn == 1) 'X' else 'o' }, -turn)
    override fun score() = 0
    override val result by lazy { LINES.firstOrNull { line -> line.all { owner(it) != 0 && owner(it) == owner(line[0]) } }?.let { owner(it[0]) } ?: if (board.none { it == ' ' }) 0 else null }
    override fun say(move: Move) = PLACES[move.to]
    companion object {
        val PLACES = listOf("top left", "top middle", "top right", "middle left", "center", "middle right", "bottom left", "bottom middle", "bottom right")
        private val LINES = listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8), listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8), listOf(0, 4, 8), listOf(2, 4, 6))
    }
}

class Four(override val board: CharArray = CharArray(42) { ' ' }, override val turn: Int = 1, private val last: Int = -1) : Game() {
    override val kind = Kind.FOUR; override val columns = 7; override val rows = 6; override val depths = intArrayOf(2, 5, 8)
    private fun lands(column: Int) = (5 downTo 0).firstOrNull { board[it * 7 + column] == ' ' }
    /** The middle first, because good moves there let the search skip more. */
    override val moves get() = if (result != null) emptyList() else MIDDLE.mapNotNull { column -> lands(column)?.let { Move(-1, it * 7 + column) } }
    override fun after(move: Move) = Four(board.copyOf().also { it[move.to] = if (turn == 1) 'R' else 'y' }, -turn, move.to)
    override val result by lazy {
        if (last >= 0 && WAYS.any { (dx, dy) -> 1 + run(last, dx, dy) + run(last, -dx, -dy) >= 4 }) owner(last) else if (board.none { it == ' ' }) 0 else null
    }
    private fun run(from: Int, dx: Int, dy: Int): Int { var x = from % 7 + dx; var y = from / 7 + dy; var count = 0; while (x in 0..6 && y in 0..5 && board[y * 7 + x] == board[from]) { count++; x += dx; y += dy }; return count }
    override fun score(): Int {
        var total = 0
        for (line in FOURS) { var mine = 0; var theirs = 0; for (square in line) { val who = owner(square); if (who == turn) mine++ else if (who != 0) theirs++ }
            if (theirs == 0) total += WORTH[mine] else if (mine == 0) total -= WORTH[theirs] }
        return total
    }
    override fun say(move: Move) = "column ${move.to % 7 + 1}"
    private companion object {
        val MIDDLE = listOf(3, 2, 4, 1, 5, 0, 6); val WAYS = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1); val WORTH = intArrayOf(0, 1, 6, 30, 0)
        val FOURS = (0..5).flatMap { y -> (0..6).flatMap { x -> WAYS.filter { (dx, dy) -> x + dx * 3 in 0..6 && y + dy * 3 in 0..5 }.map { (dx, dy) -> IntArray(4) { (y + dy * it) * 7 + x + dx * it } } } }
    }
}

/** American checkers: jumps must be taken, a longer jump goes to its end, and a new king stops. */
class Checkers(override val board: CharArray = START, override val turn: Int = 1, private val quiet: Int = 0) : Game() {
    override val kind = Kind.CHECKERS; override val columns = 8; override val rows = 8; override val depths = intArrayOf(2, 5, 8)
    override val moves: List<Move> by lazy {
        if (quiet >= 80) return@lazy emptyList()
        val jumps = ArrayList<Move>(); val steps = ArrayList<Move>()
        for (square in board.indices) if (owner(square) == turn) jump(square, square, board[square], board, emptyList(), jumps)
        if (jumps.isEmpty()) for (square in board.indices) if (owner(square) == turn) for ((dx, dy) in ways(board[square])) at(square, dx, dy)?.let { if (board[it] == ' ') steps += Move(square, it) }
        jumps.ifEmpty { steps }
    }
    private fun ways(piece: Char) = if (piece == 'K' || piece == 'k') ALL else if (piece == 'M') UP else DOWN
    private fun at(square: Int, dx: Int, dy: Int): Int? { val x = square % 8 + dx; val y = square / 8 + dy; return if (x in 0..7 && y in 0..7) y * 8 + x else null }
    private fun jump(start: Int, now: Int, piece: Char, on: CharArray, over: List<Int>, found: MutableList<Move>) {
        var more = false
        for ((dx, dy) in ways(piece)) {
            val taken = at(now, dx, dy) ?: continue; val lands = at(now, dx * 2, dy * 2) ?: continue
            if (on[taken] == ' ' || on[taken].isUpperCase() == (turn == 1) || on[lands] != ' ') continue
            more = true
            val next = on.copyOf(); next[now] = ' '; next[taken] = ' '; next[lands] = piece
            if (piece.lowercaseChar() == 'm' && lands / 8 == (if (turn == 1) 0 else 7)) found += Move(start, lands, over = over + taken) else jump(start, lands, piece, next, over + taken, found)
        }
        if (!more && over.isNotEmpty()) found += Move(start, now, over = over)
    }
    override fun after(move: Move): Game {
        val next = board.copyOf(); val piece = next[move.from]; next[move.from] = ' '; move.over.forEach { next[it] = ' ' }
        next[move.to] = if (piece == 'M' && move.to < 8) 'K' else if (piece == 'm' && move.to >= 56) 'k' else piece
        return Checkers(next, -turn, if (move.over.isEmpty() && piece.lowercaseChar() == 'k') quiet + 1 else 0)
    }
    override val result get() = if (quiet >= 80) 0 else if (moves.isEmpty()) -turn else null
    override fun score(): Int {
        var total = 0
        for (square in board.indices) total += when (board[square]) { 'M' -> 100 + (7 - square / 8) * 3 + if (square >= 56) 8 else 0; 'm' -> -100 - square / 8 * 3 - if (square < 8) 8 else 0; 'K' -> 165 + near(square); 'k' -> -165 - near(square); else -> 0 }
        return total * turn
    }
    private fun near(square: Int) = 7 - abs(square % 8 * 2 - 7) / 2 - abs(square / 8 * 2 - 7) / 2
    override fun say(move: Move) = "${name(move.from)} ${if (move.over.isEmpty()) "to" else if (move.over.size == 1) "jumps to" else "jumps ${move.over.size} pieces to"} ${name(move.to)}"
    private companion object {
        val UP = listOf(-1 to -1, 1 to -1); val DOWN = listOf(-1 to 1, 1 to 1); val ALL = UP + DOWN
        val START = CharArray(64) { if ((it % 8 + it / 8) % 2 == 0) ' ' else if (it / 8 < 3) 'm' else if (it / 8 > 4) 'M' else ' ' }
    }
}

/** All the rules of chess. White is the first player and starts at the bottom. */
class Chess(override val board: CharArray = START.toCharArray(), override val turn: Int = 1, private val castles: String = "KQkq", private val passant: Int = -1, private val quiet: Int = 0, private val seen: Map<String, Int> = emptyMap()) : Game() {
    override val kind = Kind.CHESS; override val columns = 8; override val rows = 8; override val depths = intArrayOf(1, 2, 4)
    private val king: Int get() = board.indexOf(if (turn == 1) 'K' else 'k')
    override val check by lazy { attacked(king, -turn) }
    override val moves: List<Move> by lazy { all().filter { move -> val next = place(move); val at = next.indexOf(if (turn == 1) 'K' else 'k'); !attacked(at, -turn, next) } }
    private val key by lazy { "${String(board)}$turn$castles$passant" }
    override val result: Int? get() = if (quiet >= 100 || (seen[key] ?: 0) >= 2 || tooFew()) (if (moves.isEmpty() && check) -turn else 0) else if (moves.isNotEmpty()) null else if (check) -turn else 0
    private fun tooFew(): Boolean { val left = board.filter { it != ' ' && it.lowercaseChar() != 'k' }; return left.isEmpty() || (left.size == 1 && left[0].lowercaseChar() in "bn") }

    private fun slides(from: Int, ways: Array<IntArray>, far: Boolean, found: MutableList<Move>) {
        for ((dx, dy) in ways) { var x = from % 8 + dx; var y = from / 8 + dy
            while (x in 0..7 && y in 0..7) { val to = y * 8 + x; val who = owner(to); if (who == turn) break; found += Move(from, to); if (who != 0 || !far) break; x += dx; y += dy } }
    }

    private fun all(): List<Move> {
        val found = ArrayList<Move>(48)
        for (from in board.indices) if (owner(from) == turn) when (board[from].lowercaseChar()) {
            'n' -> slides(from, KNIGHT, false, found); 'b' -> slides(from, BISHOP, true, found); 'r' -> slides(from, ROOK, true, found); 'q' -> slides(from, QUEEN, true, found)
            'k' -> { slides(from, QUEEN, false, found); castle(from, found) }
            'p' -> {
                val x = from % 8; val y = from / 8; val on = y - turn
                fun add(to: Int) { if (on == 0 || on == 7) for (piece in "qrbn") found += Move(from, to, piece) else found += Move(from, to) }
                if (on in 0..7) {
                    if (board[on * 8 + x] == ' ') { add(on * 8 + x); if (y == (if (turn == 1) 6 else 1) && board[(on - turn) * 8 + x] == ' ') found += Move(from, (on - turn) * 8 + x) }
                    for (side in intArrayOf(-1, 1)) if (x + side in 0..7) { val to = on * 8 + x + side; if (owner(to) == -turn || to == passant) add(to) }
                }
            }
        }
        return found
    }

    private fun castle(from: Int, found: MutableList<Move>) {
        val row = if (turn == 1) 56 else 0; if (from != row + 4 || check) return
        val short = if (turn == 1) 'K' else 'k'; val long = if (turn == 1) 'Q' else 'q'
        if (short in castles && board[row + 5] == ' ' && board[row + 6] == ' ' && !attacked(row + 5, -turn)) found += Move(from, row + 6)
        if (long in castles && board[row + 3] == ' ' && board[row + 2] == ' ' && board[row + 1] == ' ' && !attacked(row + 3, -turn)) found += Move(from, row + 2)
    }

    private fun attacked(square: Int, by: Int, on: CharArray = board): Boolean {
        if (square < 0) return false
        val x = square % 8; val y = square / 8
        fun has(ax: Int, ay: Int, piece: Char) = ax in 0..7 && ay in 0..7 && on[ay * 8 + ax] == if (by == 1) piece.uppercaseChar() else piece
        if (has(x - 1, y + by, 'p') || has(x + 1, y + by, 'p')) return true
        for ((dx, dy) in KNIGHT) if (has(x + dx, y + dy, 'n')) return true
        for ((dx, dy) in QUEEN) {
            if (has(x + dx, y + dy, 'k')) return true
            var ax = x + dx; var ay = y + dy; val other = if (dx == 0 || dy == 0) 'r' else 'b'
            while (ax in 0..7 && ay in 0..7) { if (on[ay * 8 + ax] != ' ') { if (has(ax, ay, other) || has(ax, ay, 'q')) return true; break }; ax += dx; ay += dy }
        }
        return false
    }

    private fun place(move: Move): CharArray {
        val next = board.copyOf(); val piece = next[move.from]; next[move.from] = ' '
        if (piece.lowercaseChar() == 'p' && move.to == passant) next[move.to + turn * 8] = ' '
        if (piece.lowercaseChar() == 'k' && abs(move.to - move.from) == 2) { val short = move.to > move.from; val rook = if (short) move.from + 3 else move.from - 4; next[(move.from + move.to) / 2] = next[rook]; next[rook] = ' ' }
        next[move.to] = if (move.promote == ' ') piece else if (turn == 1) move.promote.uppercaseChar() else move.promote
        return next
    }

    override fun after(move: Move): Game {
        val pawn = board[move.from].lowercaseChar() == 'p'; val still = pawn || board[move.to] != ' '
        val lost = buildString { for (square in intArrayOf(move.from, move.to)) when (square) { 60 -> append("KQ"); 4 -> append("kq"); 63 -> append('K'); 56 -> append('Q'); 7 -> append('k'); 0 -> append('q') } }
        // Only positions since the last pawn move or capture can come back.
        return Chess(place(move), -turn, castles.filter { it !in lost }, if (pawn && abs(move.to - move.from) == 16) (move.from + move.to) / 2 else -1, if (still) 0 else quiet + 1, if (still) emptyMap() else seen + (key to (seen[key] ?: 0) + 1))
    }

    override fun score(): Int {
        var total = 0; var pieces = 0
        for (square in board.indices) { val piece = board[square]; if (piece == ' ') continue; val white = piece.isUpperCase()
            val x = square % 8; val y = if (white) square / 8 else 7 - square / 8; val middle = 7 - abs(x * 2 - 7) / 2 - abs(y * 2 - 7) / 2; if (piece.lowercaseChar() !in "pk") pieces++
            val worth = when (piece.lowercaseChar()) { 'p' -> 100 + (6 - y) * 4 + (if (x in 3..4 && y in 3..4) 22 else 0) + (if (y == 1) 60 else 0); 'n' -> 300 + middle * 8; 'b' -> 320 + middle * 5; 'r' -> 500 + (if (y == 1) 20 else 0) + if (x in 3..4) 6 else 0; 'q' -> 900 + middle * 2; else -> 0 }
            total += if (white) worth else -worth }
        // The king hides while there are many pieces, and comes to the middle at the end.
        for (white in booleanArrayOf(true, false)) { val at = board.indexOf(if (white) 'K' else 'k'); if (at < 0) continue; val x = at % 8; val y = if (white) at / 8 else 7 - at / 8
            val worth = if (pieces > 6) (if (y == 7 && (x == 6 || x == 2)) 45 else if (y == 7) 10 else -30) else (7 - abs(x * 2 - 7) / 2 - abs(y * 2 - 7) / 2) * 8; total += if (white) worth else -worth }
        return total * turn
    }

    override fun say(move: Move): String {
        val piece = NAMES.getValue(board[move.from].lowercaseChar())
        if (piece == "king" && abs(move.to - move.from) == 2) return if (move.to > move.from) "castle kingside" else "castle queenside"
        return "$piece ${if (board[move.to] != ' ' || (piece == "pawn" && move.to == passant)) "takes" else "to"} ${name(move.to)}" + if (move.promote == ' ') "" else ", and it becomes a ${NAMES[move.promote]}"
    }

    companion object {
        val NAMES = mapOf('p' to "pawn", 'n' to "knight", 'b' to "bishop", 'r' to "rook", 'q' to "queen", 'k' to "king")
        private const val START = "rnbqkbnrpppppppp                                PPPPPPPPRNBQKBNR"
        private val BISHOP = arrayOf(intArrayOf(-1, -1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(1, 1)); private val ROOK = arrayOf(intArrayOf(0, -1), intArrayOf(0, 1), intArrayOf(-1, 0), intArrayOf(1, 0)); private val QUEEN = BISHOP + ROOK
        private val KNIGHT = arrayOf(intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(-1, 2), intArrayOf(-2, 1), intArrayOf(1, -2), intArrayOf(2, -1), intArrayOf(-1, -2), intArrayOf(-2, -1))
        /** From the usual one-line notation, for tests. */
        fun from(text: String): Chess { val part = text.split(' '); val board = part[0].filter { it != '/' }.flatMap { if (it.isDigit()) List(it.digitToInt()) { ' ' } else listOf(it) }.toCharArray()
            return Chess(board, if (part[1] == "w") 1 else -1, part[2].replace("-", ""), if (part[3] == "-") -1 else (8 - part[3][1].digitToInt()) * 8 + (part[3][0] - 'a')) }
    }
}

/** Picks the assistant's moves by looking ahead. Everything runs on the phone. */
class Thinker(private val dice: kotlin.random.Random = kotlin.random.Random.Default, private val limitMs: Long = 2_500) {
    private class Late : Exception() { override fun fillInStackTrace() = this }
    private var end = 0L

    /** level: 0 easy, 1 medium, 2 hard. */
    fun pick(game: Game, level: Int): Move {
        val moves = game.moves; if (moves.size == 1) return moves[0]
        // On easy it sometimes just plays something, so a beginner can win.
        if (level == 0 && dice.nextInt(4) == 0) return moves.random(dice)
        end = System.nanoTime() + limitMs * 1_000_000
        var ranked = moves.shuffled(dice).sortedByDescending { value(game, it) }; var best = ranked[0]
        for (depth in 1..game.depths[level]) {
            try {
                var top = -BIG; val scores = HashMap<Move, Int>()
                for (move in ranked) { val score = -search(game.after(move), depth - 1, -BIG, -top + 1); scores[move] = score; if (score > top) { top = score; best = move } }
                ranked = ranked.sortedByDescending { scores[it] }
                if (abs(top) > WIN - 100) break
            } catch (_: Late) { break }
        }
        return best
    }

    private fun value(game: Game, move: Move) = move.over.size * 100 + (if (move.from >= 0 && game.board[move.to] != ' ') 10 * WORTH.getValue(game.board[move.to].lowercaseChar()) - WORTH.getValue(game.board[move.from].lowercaseChar()) + 100 else 0) + if (move.promote == 'q') 90 else 0

    private fun search(game: Game, depth: Int, low: Int, high: Int): Int {
        if (System.nanoTime() > end) throw Late()
        game.result?.let { return if (it == 0) 0 else if (it == game.turn) WIN + depth else -WIN - depth }
        if (depth <= 0) return calm(game, low, high, 0)
        var a = low
        for (move in game.moves.sortedByDescending { value(game, it) }) { val score = -search(game.after(move), depth - 1, -high, -a); if (score >= high) return score; if (score > a) a = score }
        return a
    }

    /** Plays out captures, so it doesn't stop looking in the middle of a trade. */
    private fun calm(game: Game, low: Int, high: Int, deep: Int): Int {
        if (System.nanoTime() > end) throw Late()
        val now = game.score(); if (game.kind != Game.Kind.CHESS && game.kind != Game.Kind.CHECKERS || deep >= 5) return now
        val takes = game.moves.filter { it.over.isNotEmpty() || game.board[it.to] != ' ' }; if (takes.isEmpty()) return now
        // In checkers a jump has to be taken, so standing still isn't a choice.
        var a = if (game.kind == Game.Kind.CHECKERS) low else { if (now >= high) return now; maxOf(low, now) }
        for (move in takes.sortedByDescending { value(game, it) }) { val next = game.after(move); val score = next.result?.let { if (it == 0) 0 else WIN } ?: -calm(next, -high, -a, deep + 1); if (score >= high) return score; if (score > a) a = score }
        return a
    }

    private companion object { const val WIN = 1_000_000; const val BIG = 10_000_000; val WORTH = mapOf('p' to 1, 'n' to 3, 'b' to 3, 'r' to 5, 'q' to 9, 'k' to 0, 'm' to 1) }
}

/** The game being played, and the words that start and steer one. Call on the main thread. */
object Games {
    enum class Do { UNDO, NEW, HARDER, EASIER, HINT, SWITCH, QUIT, BOARD }
    sealed interface Said {
        data object Which : Said
        data class Start(val kind: Game.Kind) : Said
        /** Played in the conversation, by the model. */
        data class Talk(val ask: String) : Said
        data class Steer(val what: Do) : Said
        data class Play(val move: Move) : Said
        data class Say(val text: String) : Said
    }

    @Volatile var screen: GameActivity? = null
    val front: Boolean get() = screen != null
    private var offered = 0L
    /** The owner was just asked to choose, so a game's name is enough for the next two minutes. */
    fun offer(clock: Long = System.currentTimeMillis()) { offered = clock }

    private const val NAMES = "(tic ?tac ?toe|tick ?tack ?toe|noughts and crosses|chess|checkers|draughts|connect (?:four|4|for)|four in a row|4 in a row|(?:20|twenty) questions|trivia|a trivia game|a quiz|(?:a )?word game)"
    private val named = Regex("\\b$NAMES\\b")
    /** With the game's name taken out, a request to play has only words like these left. "Text Sam want to play chess" has more. */
    private val filler = ("hey ok okay so um uh oh no nope nah actually well yes yeah yep sure alright please can could will would shall should do does we you i us me id ill lets let want wanna like to how about maybe a an some any another of play playing start open pick choose take try go going with for against " +
        "rather instead then now together again round game games board sounds good great fun think im bored quick real one this have in is it be that kind").split(' ').toSet()
    private val nods = setOf("hey", "ok", "okay", "so", "um", "uh", "oh", "no", "actually", "well", "yes", "yeah", "yep", "sure", "alright", "please", "then", "maybe")
    private val eager = Regex("\\b(?:play|playing|start|open|lets|let us|want|wanna|rather|instead|pick|choose|take|try|how about|shall|id like|bored|go with|game of|round of)\\b")
    /** Only about playing here. "What games are on tonight" is a question for someone else. */
    private val listing = Regex("(?:(?:hey|ok|okay|so|well|um|yes|yeah|sure|please|im bored) )*(?:(?:what|which) (?:(?:kinds? of|other|board) )*games? (?:(?:can|could|should|shall) (?:we|you|i) play|do (?:you|we) (?:have|know|play)|are there|have you got)|what (?:can|could|should) we play|(?:show|list|tell) me (?:the |your |what )?games(?: (?:you|we) (?:have|can play|know))?)(?: (?:with|against) (?:you|me)| together| now| to play| here| please)*")
    private val declines = Regex("\\bno .+ for me\\b|\\bdo you (?:like|know)\\b|\\bno (?:more )?games?\\b")
    /** "How do I play chess" is a question. "How about chess" isn't. */
    private val how = Regex("\\bhow (?!about\\b)")
    private fun plain(said: String) = !how.containsMatchIn("$said ") && !declines.containsMatchIn(said) && said.split(' ').all { it.isEmpty() || it in filler }

    /** What the owner wants to do with games, or null. in: the game on screen and which side the owner has. */
    fun find(asked: String, now: Game?, mine: Int, clock: Long = System.currentTimeMillis()): Said? {
        val said = Rules.simple(asked); val just = clock - offered < 120_000
        val match = this.named.findAll(said).toList().singleOrNull(); val left = match?.let { said.removeRange(it.range).replace(Regex(" +"), " ").trim() }
        // A board game's name is enough, with or without a "please". The others only count when they're asked for.
        val named = match?.groupValues?.get(1)?.takeIf { plain(left!!) && !declines.containsMatchIn(said) && (just || eager.containsMatchIn(left) || (kind(it) != null && left.split(' ').all { word -> word.isEmpty() || word in nods })) }
        if (named != null) { offered = 0; return kind(named)?.let { Said.Start(it) } ?: Said.Talk(if ("question" in named) "Let's play twenty questions. You think of something and I'll ask yes or no questions. Keep count, and answer only yes, no or sort of." else if ("word" in named) "Let's play a word game. Pick a short one, explain it in one sentence and start." else "Let's play trivia. Ask me one question at a time, tell me if I'm right, and keep score.") }
        if (now != null) steer(said)?.let { return it }
        if (listing.matches(said) || (Regex("\\bgames?\\b|\\bbored\\b").containsMatchIn(said) && plain(said) && eager.containsMatchIn(said))) return Said.Which
        return if (now != null) read(said, now, mine) else null
    }

    private fun kind(name: String): Game.Kind? = when { "chess" in name -> Game.Kind.CHESS; "toe" in name || "noughts" in name -> Game.Kind.TICTACTOE; "check" in name || "draught" in name -> Game.Kind.CHECKERS; "connect" in name || "row" in name -> Game.Kind.FOUR; else -> null }

    private fun steer(said: String): Said? = when {
        Regex("(?:undo|take (?:that|it) back|take back(?: my| the| that)?(?: last)?(?: move)?|go back)(?: please)?(?: that| my (?:last )?move)?").matches(said) -> Do.UNDO
        Regex("(?:(?:new|another|next) (?:game|round|one)|(?:play|go) again|rematch|start over|again|one more(?: game| round)?|restart(?: the game)?)(?: please)?").matches(said) -> Do.NEW
        Regex("(?:make it |play |be |go )?(?:harder|more difficult|tougher)|(?:its|that was|this is) too easy").matches(said) -> Do.HARDER
        Regex("(?:make it |play |be |go )?easier|(?:its|that was|this is) too (?:hard|difficult)|go easy on me").matches(said) -> Do.EASIER
        Regex("(?:give me a |a )?(?:hint|tip)(?: please)?|help me(?: out)?|what should i (?:do|play|move)(?: here| now| next)?").matches(said) -> Do.HINT
        Regex("(?:switch|swap|change) (?:sides|places|colou?rs)|you (?:go|start|play) first|you start|let me be (?:black|white|second|first)|ill (?:be|play) (?:black|white|second|first)|i (?:go|start) first").matches(said) -> Do.SWITCH
        Regex("(?:quit|exit|end|leave|close|stop)(?: playing)?(?: the| this)? ?(?:game|chess|checkers|board)?|im done(?: playing)?|stop playing|i give up|i resign|no more games").matches(said) && said != "stop" -> Do.QUIT
        Regex("whose turn(?: is it)?|is it my turn").matches(said) -> Do.BOARD
        else -> null
    }?.let { Said.Steer(it) }

    private val digits = mapOf("one" to "1", "two" to "2", "too" to "2", "three" to "3", "four" to "4", "for" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "ate" to "8", "nine" to "9", "first" to "1", "second" to "2", "third" to "3", "fourth" to "4", "fifth" to "5", "sixth" to "6", "seventh" to "7")

    /** Turns what was said into one legal move. Null when it doesn't sound like a move at all. */
    fun read(said: String, game: Game, mine: Int): Said? {
        val text = Rules.simple(said)
        val move: List<Move>; val spoken: String
        when (game.kind) {
            Game.Kind.TICTACTOE -> {
                val words = text.replace("centre", "center").replace("upper", "top").replace("lower", "bottom").replace(Regex("\\b(?:put|place|play|go|it|an?|x|o|in|on|at|the|to|my|corner|square|spot|box|please|ill|take|mark|number|side|move)\\b"), " ").trim().split(Regex("\\s+")).map { digits[it] ?: it }.filter { it.isNotEmpty() }
                if (words.isEmpty() || words.any { it !in PLACE_WORDS }) return null
                val number = words.singleOrNull()?.toIntOrNull()
                val square = if (number != null) number - 1 else { val row = if ("top" in words) 0 else if ("bottom" in words) 2 else 1; val column = if ("left" in words) 0 else if ("right" in words) 2 else 1; row * 3 + column }
                if (square !in 0..8) return null
                spoken = TicTacToe.PLACES[square]; move = game.moves.filter { it.to == square }
            }
            Game.Kind.FOUR -> {
                val words = text.replace(Regex("\\b(?:put|place|play|go|drop|it|an?|in|on|at|the|to|my|column|row|number|please|ill|take|slot|one move)\\b"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                val word = words.singleOrNull() ?: return null
                val column = when (word) { "middle", "center", "centre" -> 4; "left" -> 1; "right" -> 7; else -> (digits[word] ?: word).toIntOrNull() } ?: return null
                if (column !in 1..7) return null
                spoken = "column $column"; move = game.moves.filter { it.to % 7 == column - 1 }
            }
            else -> {
                val clean = text.replace(Regex("\\bnight\\b"), "knight").replace(Regex("\\bbishops?\\b"), "bishop").replace(Regex("\\b(?:book|brook|rock|rooks)\\b"), "rook").replace(Regex("\\b(?:pond|pon|palm|pawns)\\b"), "pawn")
                    .replace(Regex("\\b([a-h]|bee|be|sea|see|dee|gee|he|age)[ -]?([1-8]|one|two|three|four|for|five|six|seven|eight|ate)\\b")) { (SOUNDS[it.groupValues[1]] ?: it.groupValues[1]) + (digits[it.groupValues[2]] ?: it.groupValues[2]) }
                val squares = Regex("\\b([a-h])([1-8])\\b").findAll(clean.replace(Regex("([a-h][1-8])(?=[a-h][1-8])"), "$1 ")).map { (8 - it.groupValues[2].toInt()) * 8 + (it.groupValues[1][0] - 'a') }.toList()
                if (game.kind == Game.Kind.CHESS && ("castle" in clean || "castling" in clean)) {
                    val sides = game.moves.filter { game.board[it.from].lowercaseChar() == 'k' && abs(it.to - it.from) == 2 }
                    val long = "queen" in clean || "long" in clean; val short = "king" in clean || "short" in clean
                    spoken = "castle"; move = sides.filter { if (long) it.to < it.from else if (short) it.to > it.from else true }
                } else {
                    if (squares.isEmpty() || squares.size > 2) return null
                    val to = squares.last(); val from = squares.first().takeIf { squares.size == 2 }
                    val grows = Regex("(?:promote|becomes?|into|make|equals?|turn)\\b.*\\b(queen|rook|bishop|knight)").find(clean)?.groupValues?.get(1)
                    val piece = Chess.NAMES.entries.firstOrNull { (_, name) -> Regex("\\b$name\\b").containsMatchIn(clean.substringBefore(" make ").substringBefore("promote").substringBefore("becom").substringBefore(" into ")) }?.key
                    val fits = game.moves.filter { it.to == to && (from == null || it.from == from) && (game.kind != Game.Kind.CHESS || piece == null || from != null || game.board[it.from].lowercaseChar() == piece) && (it.promote == ' ' || it.promote == (Chess.NAMES.entries.firstOrNull { (_, name) -> name == grows }?.key ?: 'q')) }
                    // Players say just the square for a pawn move.
                    move = if (game.kind == Game.Kind.CHESS && piece == null && from == null) fits.filter { game.board[it.from].lowercaseChar() == 'p' }.ifEmpty { fits } else fits
                    spoken = listOfNotNull(piece?.let { Chess.NAMES[it] }, from?.let { game.name(it) }, "to ${game.name(to)}").joinToString(" ")
                }
            }
        }
        if (game.result != null) return Said.Say("This game is over. Say \"new game\" to play again.")
        if (game.turn != mine) return Said.Say("Hang on, I'm still thinking about my move.")
        val starts = move.map { it.from }.distinct()
        return if (move.isEmpty()) Said.Say(if (game.check) "You're in check, so $spoken isn't allowed. Try another move." else if (game.kind == Game.Kind.CHECKERS && game.moves.any { it.over.isNotEmpty() }) "You have to jump. Try ${game.say(game.moves.first())}." else "You can't play $spoken. Try another move.")
            else if (starts.size > 1) Said.Say("Which one, the one on ${starts.joinToString(" or ") { game.name(it) }}?") else Said.Play(move.first())
    }
    private val PLACE_WORDS = setOf("top", "bottom", "middle", "center", "left", "right") + (1..9).map { "$it" }
    private val SOUNDS = mapOf("bee" to "b", "be" to "b", "sea" to "c", "see" to "c", "dee" to "d", "gee" to "g", "he" to "e", "age" to "h")
}
