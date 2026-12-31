package app.york

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.york.Games.Do
import app.york.Games.Said

/** A game against the assistant, played by touch or by voice. */
class GameActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var scene: Scene
    private lateinit var says: TextView
    private lateinit var title: TextView
    private lateinit var level: TextView
    private lateinit var table: Table
    private val main = Handler(Looper.getMainLooper())
    var game: Game = TicTacToe()
        private set
    /** Which side the owner has. */
    var mine = 1
        private set
    private val past = ArrayList<Game>()
    private var picked = -1
    private var last: Move? = null
    /** The last move, until the 3D view has been told about it. */
    private var fresh = true
    /** Goes up whenever the board changes by itself, so a move that was still being worked out is dropped. */
    private var round = 0
    private var byVoice = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = Ui(this); says = ui.text("", 18f); table = Table(this); scene = Scene(this, table, tapped = ::tap)
        level = ui.smallButton("") { set((Store.gameLevel + 1) % 3) }
        val head = ui.header(""); title = head.getChildAt(1) as TextView
        setContentView(ui.inset(ui.column().apply {
            addView(head)
            addView(says.apply { gravity = Gravity.CENTER; minLines = 2; maxLines = 3; background = ui.shape(R.color.card, 20, R.color.line); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, ui.wide().apply { leftMargin = ui.dp(20); rightMargin = ui.dp(20) })
            addView(scene, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(ui.row().apply {
                setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16))
                for ((name, what) in listOf("New game" to Do.NEW, "Undo" to Do.UNDO, "Hint" to Do.HINT, "Switch sides" to Do.SWITCH)) addView(ui.smallButton(name) { byVoice = false; steer(what) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(8) })
                addView(level)
            }) })
        }))
        byVoice = intent.getBooleanExtra("aloud", false); begin(kind(intent), 1)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); byVoice = intent.getBooleanExtra("aloud", false); begin(kind(intent), 1) }
    override fun onResume() { super.onResume(); Games.screen = this; scene.resume(); scene.look(Store.look); YorkService.stateChanged() }
    override fun onPause() { if (Games.screen === this) Games.screen = null; scene.pause(); super.onPause() }
    override fun onDestroy() { round++; scene.close(); super.onDestroy() }
    private fun kind(intent: Intent) = Game.Kind.entries.firstOrNull { it.name == intent.getStringExtra("kind") } ?: Game.Kind.TICTACTOE

    private fun begin(kind: Game.Kind, side: Int) {
        round++; game = Game.new(kind); mine = side; past.clear(); picked = -1; last = null; fresh = true; title.text = kind.label
        val how = when (kind) { Game.Kind.TICTACTOE -> "Say a square, like \"top left\""; Game.Kind.CHESS -> "Tap a piece, then the square to move it to. Or say it, like \"knight to f3\""; Game.Kind.CHECKERS -> "Say a move, like \"c3 to d4\""; Game.Kind.FOUR -> "Say a column, like \"three\"" }
        tell(if (side == 1) "You go first. $how${if (kind == Game.Kind.CHESS) "." else ", or tap."}" else "I'll go first.", speak = byVoice && side == 1); render(); answer()
    }

    private fun set(to: Int) { Store.gameLevel = to; tell("OK, I'll play on ${LEVELS[to].lowercase()}.", byVoice); render() }

    /** Words from the owner. Call on the main thread. */
    fun hear(said: Said) { byVoice = true; when (said) { is Said.Play -> play(said.move); is Said.Steer -> steer(said.what); is Said.Say -> tell(said.text, true); else -> Unit } }

    private fun steer(what: Do) { when (what) {
        Do.NEW -> begin(game.kind, mine)
        Do.SWITCH -> begin(game.kind, -mine)
        Do.HARDER -> if (Store.gameLevel == 2) tell("This is already my hardest.", byVoice) else set(Store.gameLevel + 1)
        Do.EASIER -> if (Store.gameLevel == 0) tell("This is already my easiest.", byVoice) else set(Store.gameLevel - 1)
        Do.QUIT -> { byVoice = false; tell("Good game!", true); finish() }
        Do.BOARD -> tell(if (game.result != null) "This game is over." else if (game.turn == mine) "It's your turn." else "It's my turn.", byVoice)
        Do.UNDO -> {
            // Back to the owner's own turn, past the answer to it.
            var back = past.size - 1; while (back >= 0 && past[back].turn != mine) back--
            if (back < 0) tell("There's nothing to take back.", byVoice) else { round++; game = past[back]; while (past.size > back) past.removeAt(past.size - 1); picked = -1; last = null; tell("OK, your turn again.", byVoice); render() }
        }
        Do.HINT -> if (game.result == null && game.turn == mine) { val now = round; val board = game; Thread { val best = Thinker().pick(board, 2); main.post { if (now == round) { last = best; tell("Try ${board.say(best)}.", byVoice); render() } } }.start() } else tell("Wait for your turn.", byVoice)
    } }

    private fun play(move: Move) {
        past += game; game = game.after(move); last = move; picked = -1; round++
        render(move); if (!over()) answer()
    }

    private fun answer() {
        if (game.result != null || game.turn == mine) return
        val now = round; val board = game; val began = System.currentTimeMillis(); val hard = Store.gameLevel
        if (past.isNotEmpty()) says.text = "Hmm…"; scene.mood("think")
        Thread {
            val move = Thinker().pick(board, hard); val words = board.say(move)
            // A moment's pause makes it feel like a turn.
            main.postDelayed({ if (now == round && !isDestroyed) { past += game; game = game.after(move); last = move; round++; render(move, theirs = true); if (!over(words)) tell("${words.replaceFirstChar(Char::uppercase)}. ${if (game.check) "Check!" else "Your turn."}", byVoice) } }, maxOf(0, 900 - (System.currentTimeMillis() - began)))
        }.start()
    }

    private fun over(words: String? = null): Boolean {
        val won = game.result ?: return false
        val how = if (game.kind == Game.Kind.CHESS && won != 0) "checkmate" else ""
        scene.mood(when (won) { 0 -> "wave"; mine -> "lose"; else -> "win" })
        tell((if (words == null) "" else "${words.replaceFirstChar(Char::uppercase)}. ") + when (won) { 0 -> "It's a draw. Again?"; mine -> "${if (how.isEmpty()) "You win" else "Checkmate, you win"}! Want a rematch?"; else -> "${if (how.isEmpty()) "I win" else "Checkmate, I win"} this one. Want a rematch?" }, true)
        return true
    }

    private fun tell(text: String, speak: Boolean) {
        says.text = text; scene.talk(text); if (!speak) return
        Speaker.say(applicationContext, text)
        // The owner is playing by voice, so listen for the next move without the wake phrase.
        if (byVoice && !isFinishing) ListenService.follow(true)
    }

    private fun tap(square: Int) {
        byVoice = false
        if (game.turn != mine || game.result != null) return
        if (game.kind == Game.Kind.FOUR) { game.moves.firstOrNull { it.to % 7 == square % 7 }?.let(::play); return }
        if (game.kind == Game.Kind.TICTACTOE) { game.moves.firstOrNull { it.to == square }?.let(::play); return }
        if (game.owner(square) == mine) {
            picked = if (picked == square) -1 else square
            if (picked >= 0 && game.moves.none { it.from == square }) says.text = if (game.check) "You're in check, and that piece can't help." else if (game.moves.any { it.over.isNotEmpty() }) "You have to jump with another piece." else "That piece can't move."
            return render()
        }
        val fits = game.moves.filter { it.from == picked && it.to == square }
        if (fits.isEmpty()) { picked = -1; return render() }
        if (fits[0].promote != ' ') AlertDialog.Builder(this).setTitle("Your pawn becomes a").setItems(fits.map { Chess.NAMES.getValue(it.promote).replaceFirstChar(Char::uppercase) }.toTypedArray()) { _, index -> play(fits[index]) }.show() else play(fits[0])
    }

    private fun render(move: Move? = null, theirs: Boolean = false) {
        level.text = LEVELS[Store.gameLevel]; level.contentDescription = "Difficulty: ${LEVELS[Store.gameLevel]}"; table.show()
        val turned = mine == -1 && (game.kind == Game.Kind.CHESS || game.kind == Game.Kind.CHECKERS); val list = { all: Collection<Int> -> org.json.JSONArray(all) }
        scene.show(org.json.JSONObject().put("kind", game.kind.name).put("columns", game.columns).put("rows", game.rows).put("board", String(game.board)).put("flipped", turned).put("fresh", fresh).put("theirs", theirs)
            .put("picked", picked).put("goals", list(goals())).put("recent", list(last?.let { listOf(it.from, it.to).filter { square -> square >= 0 } }.orEmpty())).put("names", org.json.JSONArray(game.board.indices.map { name(it, goals()) }))
            .put("mood", when (game.result) { null -> if (fresh) "wave" else if (game.turn == mine) "idle" else "think"; 0 -> "wave"; mine -> "lose"; else -> "win" })
            .apply { if (move != null) put("move", org.json.JSONObject().put("from", move.from).put("to", move.to).put("over", list(move.over))) })
        fresh = false
    }

    private fun goals() = if (picked < 0) emptySet() else game.moves.filter { it.from == picked }.map { it.to }.toSet()

    /** A square in words, for a screen reader. */
    private fun name(square: Int, ways: Set<Int>): String { val piece = game.board[square]
        val what = when { piece == ' ' -> "empty"; game.kind == Game.Kind.CHESS -> "${if (piece.isUpperCase()) "white" else "black"} ${Chess.NAMES[piece.lowercaseChar()]}"; else -> "${if (game.owner(square) == mine) "your" else "my"} ${if (piece.lowercaseChar() == 'k') "king" else "piece"}" }
        return "${when (game.kind) { Game.Kind.TICTACTOE -> TicTacToe.PLACES[square]; Game.Kind.FOUR -> "Column ${square % 7 + 1}, row ${square / 7 + 1}"; else -> game.name(square) }}, $what${if (square in ways) ", you can move here" else ""}"
    }

    private inner class Table(context: Context) : ViewGroup(context) {
        fun show() {
            if (childCount != game.board.size) { removeAllViews(); repeat(game.board.size) { index -> addView(Cell(context).apply { setOnClickListener { tap(at(index)) } }) } }
            val ways = goals()
            for (index in 0 until childCount) (getChildAt(index) as Cell).set(at(index), ways)
            requestLayout()
        }
        /** The owner's own pieces are always at the bottom. */
        private fun at(index: Int) = if (mine == -1 && game.kind in setOf(Game.Kind.CHESS, Game.Kind.CHECKERS)) game.board.size - 1 - index else index
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val side = minOf(width / game.columns, height / game.rows); val left = (width - side * game.columns) / 2; val top = (height - side * game.rows) / 2
            for (index in 0 until childCount) { val x = left + index % game.columns * side; val y = top + index / game.columns * side; getChildAt(index).apply { measure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)); layout(x, y, x + side, y + side) } }
        }
    }

    private inner class Cell(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        private var square = 0; private var piece = ' '; private var goal = false; private var chosen = false; private var recent = false
        fun set(square: Int, ways: Set<Int>) {
            this.square = square; piece = game.board[square]; goal = square in ways; chosen = square == picked; recent = last?.let { it.to == square || it.from == square } == true
            contentDescription = name(square, ways)
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            val s = width.toFloat(); val c = s / 2; val dark = (square % game.columns + square / game.columns) % 2 == 1
            when (game.kind) {
                Game.Kind.FOUR -> { fill.color = 0xFF3557D8.toInt(); canvas.drawRect(0f, 0f, s + 1, s + 1, fill); fill.color = when (piece) { 'R' -> 0xFFFF5A5A.toInt(); 'y' -> 0xFFFFD23F.toInt(); else -> ui.color(R.color.page) }; canvas.drawCircle(c, c, s * 0.4f, fill) }
                Game.Kind.TICTACTOE -> {
                    fill.color = ui.color(if (recent) R.color.soft else R.color.card); canvas.drawRoundRect(s * 0.03f, s * 0.03f, s * 0.97f, s * 0.97f, s * 0.12f, s * 0.12f, fill)
                    edge.strokeWidth = s * 0.1f; edge.strokeCap = Paint.Cap.ROUND
                    if (piece == 'X') { edge.color = ui.color(R.color.accent); canvas.drawLine(s * 0.28f, s * 0.28f, s * 0.72f, s * 0.72f, edge); canvas.drawLine(s * 0.72f, s * 0.28f, s * 0.28f, s * 0.72f, edge) }
                    if (piece == 'o') { edge.color = 0xFFFF7A59.toInt(); canvas.drawCircle(c, c, s * 0.23f, edge) }
                }
                else -> {
                    fill.color = if (chosen) 0xFFFFD86B.toInt() else if (recent) (if (dark) 0xFFC9B458.toInt() else 0xFFEEE08F.toInt()) else if (dark) 0xFF7D8FCB.toInt() else 0xFFE9EDF8.toInt(); canvas.drawRect(0f, 0f, s, s, fill)
                    fill.textAlign = Paint.Align.LEFT; fill.textSize = s * 0.22f; fill.color = if (dark) 0xFFE9EDF8.toInt() else 0xFF4E5F9E.toInt()
                    val name = game.name(square); if (left == (parent as View).let { (it.width - width * 8) / 2 }) canvas.drawText(name.drop(1), s * 0.05f, s * 0.24f, fill); if (bottom >= (parent as View).let { (it.height + height * 8) / 2 }) canvas.drawText(name.take(1), s * 0.82f, s * 0.95f, fill)
                    if (game.kind == Game.Kind.CHECKERS && piece != ' ') {
                        val mainTint = if (piece.isUpperCase()) 0xFFE2483D.toInt() else 0xFF2B2F3A.toInt(); fill.color = 0x40000000; canvas.drawCircle(c, c + s * 0.05f, s * 0.38f, fill); fill.color = mainTint; canvas.drawCircle(c, c, s * 0.37f, fill)
                        edge.color = 0x55FFFFFF; edge.strokeWidth = s * 0.035f; canvas.drawCircle(c, c, s * 0.26f, edge)
                        if (piece.lowercaseChar() == 'k') glyph(canvas, "\u265A", s * 0.42f, 0xFFFFD23F.toInt(), 0x00000000)
                    } else if (piece != ' ') glyph(canvas, GLYPHS.getValue(piece.lowercaseChar()), s * 0.78f, if (piece.isUpperCase()) 0xFFFFFFFF.toInt() else 0xFF23283A.toInt(), if (piece.isUpperCase()) 0xFF23283A.toInt() else 0xFFB9C3E6.toInt())
                    if (goal) { fill.color = 0x9927A860.toInt(); if (piece == ' ') canvas.drawCircle(c, c, s * 0.15f, fill) else { edge.color = 0xCC27A860.toInt(); edge.strokeWidth = s * 0.07f; canvas.drawCircle(c, c, s * 0.44f, edge) } }
                }
            }
        }
        /** The last mark asks for plain text, because some phones would draw the pawn as an emoji. */
        private fun glyph(canvas: Canvas, sign: String, size: Float, tint: Int, line: Int) {
            val text = sign + "\uFE0E"; fill.textAlign = Paint.Align.CENTER; edge.textAlign = Paint.Align.CENTER; fill.textSize = size; edge.textSize = size
            val y = height / 2f - (fill.ascent() + fill.descent()) / 2
            if (line != 0) { edge.color = line; edge.strokeWidth = size * 0.07f; canvas.drawText(text, width / 2f, y, edge) }
            fill.color = tint; canvas.drawText(text, width / 2f, y, fill)
        }
    }

    companion object {
        val LEVELS = listOf("Easy", "Medium", "Hard")
        private val GLYPHS = mapOf('k' to "\u265A", 'q' to "\u265B", 'r' to "\u265C", 'b' to "\u265D", 'n' to "\u265E", 'p' to "\u265F")
        fun open(context: Context, kind: Game.Kind, aloud: Boolean) = context.startActivity(Intent(context, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("kind", kind.name).putExtra("aloud", aloud))
    }
}
