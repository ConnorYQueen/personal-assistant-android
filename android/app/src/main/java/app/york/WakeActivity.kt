package app.york

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.view.Gravity

/** Turns the screen on for a timed task when no PIN, pattern or fingerprint is needed. It never gets past a secured lock screen. */
class WakeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setShowWhenLocked(true); setTurnScreenOn(true)
        val ui = Ui(this)
        setContentView(ui.inset(ui.column().apply { gravity = Gravity.CENTER; addView(ui.text("Starting your timed task…", 20f, bold = true).apply { gravity = Gravity.CENTER }, ui.wide()) }))
    }

    /** Android only turns the screen on for a screen that gets this far. */
    override fun onResume() {
        super.onResume()
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isDeviceLocked) return finish()
        if (!keyguard.isKeyguardLocked) return done()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = done()
            override fun onDismissError() = finish()
            override fun onDismissCancelled() = finish()
        })
    }

    private fun done(tries: Int = 10) {
        if (isFinishing) return
        if (!getSystemService(android.os.PowerManager::class.java).isInteractive && tries > 0) { window.decorView.postDelayed({ done(tries - 1) }, 200); return }
        finish(); Tasks.unlocked(applicationContext)
    }
}
