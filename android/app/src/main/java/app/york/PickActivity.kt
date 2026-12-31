package app.york

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView

/** The games there are, to choose from by touch. Saying one works too. */
class PickActivity : Activity() {
    private lateinit var scene: Scene
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); val ui = Ui(this); Games.offer()
        val stage = Stage(this); scene = Scene(this, stage).apply { look(Store.look); alone() }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Pick a game"))
            addView(scene, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(ScrollView(context).apply { addView(ui.column().apply {
                setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(24))
                for (kind in listOf(Game.Kind.CHESS, Game.Kind.CHECKERS, Game.Kind.TICTACTOE, Game.Kind.FOUR)) addView(ui.button(kind.label, true) { finish(); GameActivity.open(this@PickActivity, kind, false) }, ui.wide(bottom = 10))
                if (Status.canThink) for ((name, ask) in listOf("Twenty questions, out loud" to "let's play twenty questions", "Trivia, out loud" to "let's play trivia")) addView(ui.button(name, false) { finish(); Chat.handle(applicationContext, ask, aloud = true) }, ui.wide(bottom = 10))
            }) }, ui.wide())
        }))
    }
    override fun onResume() { super.onResume(); scene.resume() }
    override fun onPause() { scene.pause(); super.onPause() }
    override fun onDestroy() { scene.close(); super.onDestroy() }
    companion object { fun open(context: Context) = context.startActivity(Intent(context, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
