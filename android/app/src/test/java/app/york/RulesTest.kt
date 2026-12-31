package app.york

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    @Test fun systemAndOwnScreensAreNeverUsable() {
        listOf("app.york", "com.android.settings", "com.oneplus.settings", "com.google.android.permissioncontroller", "com.google.android.packageinstaller", "moe.shizuku.privileged.api", "com.android.systemui").forEach { assertTrue(it, Rules.neverUse(it)) }
        assertFalse(Rules.neverUse(Rules.SPOTIFY))
    }

    @Test fun consequentialAndUnclearTapsNeedApproval() {
        listOf("Send", "send_message_button", "btnSendMessage", "Buy now", "Pay \$12", "Place order", "Delete chat", "Get Premium", "Post", "Share", "OK", "Confirm", "", "   ", "•••", "Video call").forEach { assertTrue(it, Rules.needsApproval(Rules.SPOTIFY, it, "", true)) }
        listOf("Get Premium", "Start free trial", "Continue", "Redeem", "Unsubscribe").forEach { assertTrue(it, Rules.needsApproval(Rules.SPOTIFY, it, "", true)) }
        assertTrue(Rules.needsApproval(Rules.SPOTIFY, "Next", "btnSendMessage", true))
        listOf("Sounds good", "Senden", "Archive chat").forEach { assertTrue(it, Rules.needsApproval("com.google.android.apps.messaging", it, "", true)) }
        assertFalse(Rules.needsApproval("com.google.android.apps.messaging", "Search", "", true))
        listOf("Search", "Play", "Home", "Your Library", "Shuffle", "Settings gear").forEach { assertFalse(it, Rules.needsApproval(Rules.SPOTIFY, it, "", true)) }
        assertTrue(Rules.needsApproval(Rules.SPOTIFY, "Enviar", "", false))
    }

    @Test fun questionsSoundLikeAPersonAndHideNothing() {
        val none = emptyList<String>()
        assertEquals("It shows 2 × Hot Dog, mustard. Total ${'$'}12.40. Ready to place order in Mapz?", Rules.aloud("Place order", "Mapz", true, none, listOf("2 × Hot Dog, mustard"), listOf("Total ${'$'}12.40")))
        assertEquals("It shows Sam Lee. The text is: See you at 6. Ready to send in Messages?", Rules.aloud("Send", "Messages", true, listOf("See you at 6"), listOf("Sam Lee"), none))
        assertTrue("may remove" in Rules.aloud("Delete chat", "Messages", true, none, listOf("Sam Lee"), none)!!)
        // A message must be heard in full, a payment needs one clear amount, and controls don't say who it's for.
        assertNull(Rules.aloud("Send", "Messages", true, none, listOf("Sam Lee"), none)); assertNull(Rules.aloud("Send", "Messages", true, listOf("Verify at evil.example/x"), listOf("Sam Lee"), none))
        assertNull(Rules.aloud("Buy", "Shop", true, none, listOf("Cable"), listOf("${'$'}8.99", "${'$'}11.49"))); assertNull(Rules.aloud("Confirm", "Shop", true, none, listOf("Cable"), none)); assertNull(Rules.aloud("Pay \u20ac5.00", "Shop", true, none, listOf("Cable"), none))
        assertEquals(listOf("Sam Lee", "Yesterday"), Rules.about(listOf("Video call", "More options", "Sam Lee", "Yesterday", "Hi")))
        assertTrue(Rules.hearable("See you at 6!")); listOf("Go to evil.example/x", "https://a.b", "\u20ac5", "\u043f\u0440\u0438\u0432\u0435\u0442").forEach { assertFalse(it, Rules.hearable(it)) }
        assertEquals(listOf("Mapz"), Rules.payee(listOf("Google Pay", "me@mail.example", "Mapz", "Total ${'$'}4.98", "Visa 1111"))); assertNull(Rules.aloud("Continue", "Google Pay", true, none, listOf("Mapz"), none, true))
        assertTrue(Rules.sending("Send message")); assertFalse(Rules.sending("Emoji"))
        assertTrue(Rules.paySheet(listOf("Google Pay", "Mapz", "Total ${'$'}4.98"))); assertFalse(Rules.paySheet(listOf("Choose an account", "${'$'}4.98"))); assertFalse(Rules.paySheet(listOf("Set up Google Pay")))
        // Without the price, or who or what it's about, or when it's too long to follow by ear, it's shown instead.
        assertNull(Rules.aloud("Pay", "Venmo", true, none, listOf("Sam Lee"), none)); assertNull(Rules.aloud("Send", "Messages", true, listOf("Hi"), none, none))
        assertNull(Rules.aloud("Send", "Messages", true, listOf("a".repeat(500)), listOf("Sam"), none)); assertNull(Rules.aloud("", "Mapz", true, none, listOf("x"), none))
        listOf("Card number", "CVV", "verification_code", "One-time code", "PIN", "cardNumber", "cc-number", "cardnumber", "cvc2", "MM/YY", "1234 1234 1234 1234", "Enter code", "6-digit code").forEach { assertTrue(it, Rules.ownersOnly(it)) }; listOf("ZIP code", "Promo code", "Search pins", "Street").forEach { assertFalse(it, Rules.ownersOnly(it)) }
        listOf("Search menu", "search_box").forEach { assertTrue(it, Rules.searchBox(it)) }; listOf("Search or type web address", "Search or type a message", "Message #research").forEach { assertFalse(it, Rules.searchBox(it)) }
        listOf("Yes", "yeah go ahead", "Yes, place the order.", "ok send it", "You have my approval").forEach { assertEquals(it, true, Rules.yesNo(it)) }
        listOf("no", "Don't do that", "no thanks", "Stop").forEach { assertEquals(it, false, Rules.yesNo(it)) }
        listOf("yes but not the cheese", "no onions", "send it to Sam", "place the order", "what's the total", "").forEach { assertNull(it, Rules.yesNo(it)) }
    }

    @Test fun aPauseIsNotTheEnd() {
        listOf("yes", "no", "stop").forEach { assertEquals(it, 0L, Rules.patience(it)) }
        listOf("order two hot dogs with", "I want", "add mustard and", "um").forEach { assertEquals(it, 5_000L, Rules.patience(it)) }
        assertEquals(2_500L, Rules.patience("order two hot dogs"))
    }

    @Test fun codesAreHiddenButOrdinaryNumbersStay() {
        assertEquals("Your verification code is [code hidden]", Rules.hideCodes("Your verification code is 123456"))
        assertEquals("[code hidden] is your Google code", Rules.hideCodes("G-482913 is your Google code"))
        assertEquals("Login code: [code hidden].", Rules.hideCodes("Login code: 123 456."))
        assertEquals("Use [code hidden] to continue", Rules.hideCodes("Use 482913 to continue"))
        assertEquals("Reset here: [link hidden] or enter [code hidden]", Rules.hideInText("72345", "Reset here: https://x.co/r/abc or enter 8KX2P9"))
        assertEquals("[code hidden]", Rules.hideCodes("4829", sensitive = true))
        assertEquals("Reset your password: [link hidden]", Rules.hideInText("+18005551234", "Reset your password: https://x.co/r/abc"))
        assertEquals("See you at 7, gate B12", Rules.hideInText("+15551234567", "See you at 7, gate B12"))
        assertEquals("Meet at 1200 Main St", Rules.hideCodes("Meet at 1200 Main St"))
    }

    @Test fun picksTheRightSong() {
        val rows = listOf("Search · redbone", "More options for Redbone", "Redbone · Playlist · Spotify", "Redbone · Song • Someone Else", "Redbone · Song • Childish Gambino", "Come and Get Your Love · Song • Redbone")
        assertEquals(4, Rules.pickSong(rows, "Redbone", "Childish Gambino"))
        assertEquals(3, Rules.pickSong(rows, "redbone", null))
        assertNull(Rules.pickSong(rows, "Redbone", "Drake"))
        assertNull(Rules.pickSong(listOf("Halo · Playlist"), "Halo", null))
        assertEquals(1, Rules.pickSong(listOf("Your Song · Playlist", "Your Song · Song • Elton John"), "Your Song", null))
        assertEquals(0, Rules.pickSong(listOf("Follow You · Song • Imagine Dragons"), "Follow You", "Imagine Dragons"))
        assertNull(Rules.pickSong(listOf("Get Premium", "Get Premium to play any song"), "Get Premium", null))
        assertEquals("subscribe now", Rules.songExtras("Halo · Song • Subscribe now", "Halo", null))
        assertEquals(0, Rules.pickSong(listOf("Déjà Vu · Song • Beyoncé"), "Deja Vu", "Beyonce"))
    }

    @Test fun commonRequestsSkipTheModel() {
        assertEquals(Spoken.Music("pause"), Rules.understand("Hey York, pause the music."))
        assertEquals(Spoken.Stop, Rules.understand("York, stop!"))
        assertEquals(Spoken.Stop, Rules.understand("Luna, stop", "Luna", "Luna"))
        assertEquals(Spoken.Stop, Rules.understand("hey Friday stop", "Zyxxq", "Friday"))
        assertEquals(Spoken.Ask("Sam's birthday is when?"), Rules.understand("Sam's birthday is when?", "Sam", "Sam"))
        assertEquals("Key [API key hidden] copied", Rules.hideKeys("Key sk-ant-api03-abcDEF_123-456 copied"))
        listOf("gsk_abcdefgh12345678", "xai-abcdefgh12345678", "AIzaSyabcdefgh12345678").forEach { assertEquals("[API key hidden]", Rules.hideKeys(it)) }
        assertEquals(Spoken.Play("Redbone", "Childish Gambino"), Rules.understand("play Redbone by Childish Gambino on Spotify"))
        assertEquals(Spoken.Text("Sam Lee", "I'm running late"), Rules.understand("Text Sam Lee saying I'm running late"))
        assertEquals(Spoken.Ask("What's on my calendar today?"), Rules.understand("What's on my calendar today?"))
    }

    @Test fun onlyFullNumbersAreDialable() {
        assertEquals("+15551234567", Rules.phoneNumber("+1 (555) 123-4567"))
        listOf("911", "72345", "Sam", "*21*5551234567#").forEach { assertNull(it, Rules.phoneNumber(it)) }
    }

    @Test fun pairingNeedsEncryptionTokenAndPin() {
        fun code(url: String, token: String = "t".repeat(43), pin: String = "ab".repeat(32)) = "york://pair#" + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"u":"$url","t":"$token","p":"$pin"}""".toByteArray())
        assertNotNull(Rules.pairing(code("wss://100.1.2.3:17443/device")))
        assertNull(Rules.pairing(code("ws://100.1.2.3:17443/device")))
        assertNull(Rules.pairing(code("wss://100.1.2.3:17443/device", token = "short")))
        assertNull(Rules.pairing(code("wss://100.1.2.3:17443/device", pin = "")))
        assertNull(Rules.pairing(code("wss://100.1.2.3@evil.example/device")))
        assertNull(Rules.pairing("nonsense"))
    }

    @Test fun appSearchPutsNamesFirst() {
        val apps = listOf("Files" to "com.google.photos.files", "Google Photos" to "com.google.photos", "Photos" to "com.oneplus.gallery", "Telephoto" to "x.y", "Maps" to "a.b")
        fun search(query: String) = Rules.searchApps(apps, query, { it.first }, { it.second }).map { it.first }
        assertEquals(listOf("Photos", "Google Photos", "Files"), search("photos"))
        assertEquals(listOf("Photos", "Google Photos", "Telephoto", "Files"), search("photo"))
        assertEquals(apps.map { it.first }, search("  "))
        assertEquals(listOf("Google Photos"), search("photos goo").filter { it != "Files" })
    }

    private fun asks(vararg pieces: String, view: String = "", toggle: Boolean = false, careful: Boolean = false, row: Boolean = false) = Rules.trustedNeedsApproval(pieces.toList(), view, toggle, careful, row, true)

    @Test fun trustedAppsMoveFreely() {
        listOf("Explore", "Profile", "Reels", "Inbox", "Today", "Downloads", "Directions", "Sam Lee", "Edit", "Change route").forEach { assertFalse(it, asks(it)) }
        assertFalse(asks("Sam Lee", "ok see you at the start", "10:32", row = true))
        assertFalse(asks("BBC News", "Shoppers buy more than last year as prices fall across the country", "2h", row = true))
        assertFalse(asks("Unread, BBC News, get the latest free update on the markets as they change today, 10:32", row = true))
        assertFalse(asks("Sam", view = "sender_name"))
        assertFalse(asks("Back", careful = true))
    }

    @Test fun trustedAppsStillAskBeforeCommitting() {
        listOf("Send", "Buy now", "Pay \$12", "Post", "Delete", "Like", "Place order", "Call", "Apply", "Sign up", "Follow", "Your story", "Exit", "Unsend", "Unfriend", "Proceed", "Done", "Finish", "Start free trial", "Change plan", "Enviar", "Löschen", "Отправить", "送信", "", "•••", "👍").forEach { assertTrue(it, asks(it)) }
        listOf("sendbutton", "send2", "btnSend", "compose_send_button", "pay_btn", "deleteItem").forEach { assertTrue(it, asks("Go", view = it)) }
        assertTrue(asks("Sam", "\$20", "Pay again", row = true))
        assertTrue(asks("Start free trial", "\$9.99 a month", "Cancel anytime", row = true))
        assertTrue(asks("Buy now with 1-Click", "\$20", "Arrives Friday", row = true))
        assertTrue(asks("Clear all history", "Removes everything", "Cannot be undone", row = true)); assertTrue(asks("Start"))
        assertTrue(asks("Terms", "Privacy", "OK", row = true))
        assertTrue(asks("Sam", "ok get it free", "10:32"))
        assertTrue(asks("Dark mode", toggle = true))
        assertTrue(asks("Sounds good", careful = true))
        assertTrue(Rules.trustedNeedsApproval(listOf("Explore"), "", false, false, false, false))
    }

    @Test fun messageAndCheckoutScreensAreCareful() {
        fun careful(hint: String?, vararg labels: String, view: String = "", focused: Boolean = false) = Rules.carefulScreen(hint?.let { listOf(Rules.Box(it, view, focused)) } ?: emptyList(), labels.toList())
        listOf("Text message", "Add a comment…", "What's happening?", "Reply", "", "Amount", "hello").forEach { assertTrue(it, careful(it)) }
        assertTrue(careful(null, "Order total", "\$40")); assertTrue(careful(null, "Checkout")); assertTrue(careful(null, "Visa card ending 1234"))
        listOf("Search", "Search messages", "Where to?").forEach { assertFalse(it, careful(it)) }
        assertFalse(careful("", view = "search_src_text"))
        assertFalse(careful("Search Google or type URL", view = "url_bar")); assertTrue(careful("Search Google or type URL", view = "url_bar", focused = true))
        assertFalse(careful(null, "Home", "Explore", "Check out my new video", "The company said its billing had been fixed"))
    }

    @Test fun plainNavigationNeverAsks() {
        listOf("Search YouTube", "More options", "Open navigation drawer", "Home, tab 1 of 5", "Profile").forEach { assertFalse(it, Rules.needsApproval("com.example.x", it, "", true)); assertFalse(it, asks(it, careful = true)) }
        listOf("Search and buy now", "Cancel ride", "Home delivery").forEach { assertTrue(it, Rules.needsApproval("com.example.x", it, "", true)) }
        assertFalse(asks("Get directions")); assertTrue(asks("Cancel")); assertTrue(asks("Cancel subscription"))
    }

    @Test fun sensitiveAppsGetNoTenMinuteApproval() {
        listOf("com.chase.sig.android" to "Chase", "com.google.android.apps.messaging" to "Messages", "com.android.chrome" to "Chrome", "com.instagram.android" to "Instagram", "com.amazon.mShop.android.shopping" to "Amazon", "com.google.android.gm" to "Gmail").forEach { assertTrue(it.second, Rules.sensitive(it.first, it.second)) }
        listOf("com.google.android.apps.maps" to "Maps", "com.google.android.youtube" to "YouTube", "com.google.android.calendar" to "Calendar", "com.weather.Weather" to "The Weather Channel").forEach { assertFalse(it.second, Rules.sensitive(it.first, it.second)) }
    }

    @Test fun aSongWithoutPlayIsStillASong() {
        assertEquals("Play Redbone by childish gambino", Timing.tidy("Redbone by childish gambino"))
        listOf("Finish the report by Friday", "remind me to stop by Sam's", "what is that by the door", "Send Sam the file by email", "Text Sam saying I'll be there by 5", "Be home by 6", "Stand by me", "Lock the door by six", "Drop by the store", "play Redbone by Childish Gambino", "read my texts").forEach { assertEquals(it, Timing.tidy(it)) }
        assertEquals("Redbone", Rules.song("play Redbone")!!.song); assertNull(Rules.song("read my texts"))
    }
}
