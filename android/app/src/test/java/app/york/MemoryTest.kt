package app.york

import app.york.Memory.Command
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoryTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun start() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { secret }
        Memory.start(context); Memory.erase(); Store.remembers = true; Store.learns = true
    }

    private fun refused(work: () -> Unit) { try { work(); fail("should have been refused") } catch (_: Refused) { } }

    @Test fun understandsWhatTheOwnerSays() {
        assertEquals(Command.Remember("my sister's name is Ana"), Memory.command("Remember that my sister's name is Ana."))
        assertEquals(Command.Remember("I park on level 3"), Memory.command("remember I park on level 3"))
        assertEquals(Command.Tell, Memory.command("What do you know about me?"))
        assertEquals(Command.Style("a bit more sarcastic"), Memory.command("Change your personality to a bit more sarcastic"))
        assertEquals(Command.Style("be more playful"), Memory.command("be more playful"))
        assertEquals(Command.Style("Call me Boss"), Memory.command("Call me Boss"))
        assertEquals(Command.StyleBack, Memory.command("undo that personality change"))
        assertEquals(Command.StyleTell, Memory.command("what's your personality?"))
        for (other in listOf("remember to buy milk", "do you remember the song", "call me a cab", "call me at 5", "forget that", "forget it", "play Remember by Harry Nilsson", "text Sam be more careful", "what do you know about jazz"))
            assertNull(other, Memory.command(other))
    }

    @Test fun newerNotesReplaceOlderOnesAndSurviveARestart() {
        Memory.remember("my dentist is Dr. Lee"); Memory.remember("my dentist is Dr. Park"); Memory.remember("I like window seats")
        assertEquals(listOf("my dentist is Dr. Park", "I like window seats").toSet(), Memory.current.map { it.text }.toSet())
        assertEquals("my dentist is Dr. Lee", Memory.replaced.single().text)
        val saved = File(context.filesDir, "memory").readText(); assertFalse("dentist" in saved)
        Memory.start(context); assertEquals(2, Memory.current.size)
        Memory.restore(Memory.replaced.single().id); assertTrue(Memory.current.any { it.text == "my dentist is Dr. Lee" })
        assertEquals("my dentist is Dr. Lee", Memory.recall("call the dentist", all = false).single().text)
        assertTrue(Memory.recall("play some jazz", all = false).isEmpty())
    }

    @Test fun neverKeepsSecrets() {
        for (secret in listOf("my password is hunter2", "my PIN is 4821", "the door code is 5591", "my card is 4111 1111 1111 1111", "my social is 123-45-6789", "my key is sk-ant-abcdefghijklmnopqrstuvwxyz0123456789"))
            refused { Memory.remember(secret) }
        Memory.heard("my wifi password is hunter2 ok"); assertTrue(Memory.unread().isEmpty()); assertTrue(Memory.current.isEmpty())
        refused { Memory.style("say my password is hunter2") }
    }

    @Test fun aLostKeyDoesNotOverwriteTheMemory() {
        Memory.remember("I like tea"); val saved = File(context.filesDir, "memory").readBytes(); val good = Vault.source
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { other }; Memory.start(context)
        assertTrue(Memory.unreadable); refused { Memory.remember("I like coffee") }
        assertArrayEquals(saved, File(context.filesDir, "memory").readBytes())
        Vault.source = good; Memory.start(context); assertEquals("I like tea", Memory.current.single().text)
    }

    @Test fun personalityChangesAndGoesBack() {
        Memory.run(Command.Style("be more playful"), null); assertEquals("Be more playful.", Memory.style)
        Memory.run(Command.Style("keep it short")) { "Playful, with short answers." }; assertEquals("Playful, with short answers.", Memory.style)
        Memory.run(Command.Style("be calm")) { throw Refused("offline") }; assertEquals("Playful, with short answers. Be calm.", Memory.style)
        Memory.run(Command.StyleBack, null); assertEquals("Playful, with short answers.", Memory.style)
        assertTrue("Playful" in Memory.note("hello", all = false)); Store.remembers = false; assertEquals("", Memory.note("hello", all = true))
    }

    @Test fun learnsOnlyWellFormedFacts() {
        Memory.heard("play some jazz while I cook dinner"); Memory.heard("find a vegetarian place, I don't eat meat")
        assertEquals(2, Memory.unread().size)
        Memory.learned(2, "Sure: {\"facts\":[{\"topic\":\"diet\",\"text\":\"The owner doesn't eat meat\"},{\"topic\":\"x\",\"text\":\"The owner's PIN is 1234\"}]}")
        assertEquals("The owner doesn't eat meat", Memory.current.single().text); assertTrue(Memory.unread().isEmpty())
        Memory.learned(0, "not json"); assertEquals(1, Memory.current.size)
    }
}
