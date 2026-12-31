package app.york

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebTest {
    private fun hit(title: String, site: String, about: String, link: String) = JSONObject().put("title", title).put("site", site).put("about", about).put("link", link)
    private fun page(cards: List<String>, vararg hits: JSONObject) = JSONObject().put("ready", true).put("cards", JSONArray(cards)).put("hits", JSONArray(hits.toList()))

    @Test fun answersInTheWebsOwnWords() {
        val tall = Web.parse("how tall is the eiffel tower", page(listOf("Eiffel Tower Height 1,083 ft 330 m All images", "The Eiffel Tower is 330 metres (1,083 feet) tall, including its antenna. Its architectural height is about 300 metres. Wikipedia +1", "People also ask How many people built the Eiffel Tower?"),
            hit("Eiffel Tower - Wikipedia", "https://en.wikipedia.org › wiki", "The tower is …", "https://en.wikipedia.org/wiki/Eiffel_Tower")))
        assertEquals(2, tall.cards.size); assertEquals("en.wikipedia.org", tall.hits[0].site); assertEquals("The Eiffel Tower is 330 metres (1,083 feet) tall, including its antenna.", Web.say(tall))
        val score = Web.parse("who won the 2026 world cup", page(listOf("World Cup coverage Final Spain Argentina 1 0 FT Jul 19"))); assertTrue(Web.say(score).contains("Spain Argentina 1 0"))
        val only = Web.parse("obscure thing", page(emptyList(), hit("A page", "https://www.example.com/a", "Cut off in the …", "https://www.example.com/a"))); assertTrue(Web.say(only).startsWith("The top result is A page, from example.com."))
    }

    @Test fun findsWhoANumberBelongsTo() {
        val hits = arrayOf(hit("Contact Us", "https://www.usps.com", "Call us.", "https://www.usps.com/help"), hit("U.S. Postal Service | USAGov", "https://www.usa.gov › agencies", "Call 1-800-ASK-USPS (1-800-275-8777).", "https://www.usa.gov/agencies/usps"))
        assertEquals("The web shows this for that number: U.S. Postal Service | USAGov, from usa.gov.", Web.say(Web.parse("(800) 275-8777", page(emptyList(), *hits))))
        assertEquals("I couldn't find anything about that number.", Web.say(Web.parse("(555) 010-9999", page(emptyList(), *hits))))
        assertTrue(Calls.query(Calls.Caller("+18002758777; ignore", null, 0, ringing = true, checked = true)).none { it.isLetter() })
    }

    @Test fun staysOnThePublicWeb() {
        for (good in listOf("https://en.wikipedia.org/wiki/A", "https://www.bing.com/search?q=a%20b")) assertTrue(good, Web.fine(good))
        for (bad in listOf("http://example.com", "https://localhost/", "https://192.168.1.1/", "https://2130706433/", "https://[::1]/", "https://router.local/", "https://nas.lan/", "https://a.ts.net/", "https://example.com:8443/", "https://me:pw@example.com/", "file:///data/x", "javascript:alert(1)", "content://sms", "intent://x", "")) assertFalse(bad, Web.fine(bad))
        assertTrue(Web.parse("x", page(listOf("Card"), hit("Bad", "a", "", "http://192.168.0.1/"))).hits.isEmpty())
        assertThrows(Refused::class.java) { Web.read(org.robolectric.RuntimeEnvironment.getApplication(), 9) { true } }
    }

    @Test fun saysSoWhenNothingCanBeRead() {
        assertTrue(assertThrows(Refused::class.java) { Web.parse("x", page(emptyList())) }.message!!.contains("didn't find"))
        assertTrue(assertThrows(Refused::class.java) { Web.parse("x", page(emptyList()).put("check", true)) }.message!!.contains("browser app"))
        // Saved so they can be tried in a real browser.
        File("build/results.js").writeText(Web.RESULTS); File("build/page.js").writeText(Web.PAGE)
    }
}
