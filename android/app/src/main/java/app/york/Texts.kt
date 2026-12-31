package app.york

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

class Texts(private val context: Context) {
    data class Person(val name: String?, val number: String)

    private fun need(permission: String, what: String) {
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) throw Refused("${Store.name} needs permission to $what. The owner can allow it in the app.")
    }

    private fun people(wanted: String): List<Person> {
        need(Manifest.permission.READ_CONTACTS, "read contacts")
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val found = ArrayList<Person>()
        context.contentResolver.query(phone, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
            while (it.moveToNext()) Rules.phoneNumber(it.getString(1).orEmpty())?.let { number -> found.add(Person(it.getString(0), number)) }
        }
        return Names.find(found, wanted, Store.names) { it.name.orEmpty() }.distinctBy { it.number.takeLast(10) }
    }

    private fun one(wanted: String): Person {
        Rules.phoneNumber(wanted)?.let { return Person(null, it) }
        val matches = people(wanted)
        if (matches.isEmpty()) throw Refused("No contact with a phone number matches \"$wanted\".")
        if (matches.size > 1) throw Refused("Several numbers match \"$wanted\": ${matches.take(5).joinToString { "${it.name} (ends ${it.number.takeLast(4)})" }}. Ask the owner which one, then use the full name or number.")
        return matches.first()
    }

    fun read(with: String?, limit: Int): JSONObject {
        need(Manifest.permission.READ_SMS, "read texts")
        val numbers = with?.let { wanted -> Rules.phoneNumber(wanted)?.let(::listOf) ?: people(wanted).map { it.number }.ifEmpty { throw Refused("No contact matches \"$wanted\".") } }?.map { it.takeLast(10) }
        val list = JSONArray()
        context.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE), null, null, "${Telephony.Sms.DATE} DESC")?.use {
            var seen = 0
            while (it.moveToNext() && list.length() < limit.coerceIn(1, 30) && seen++ < 2_000) {
                val address = it.getString(0).orEmpty()
                if (numbers != null && address.filter(Char::isDigit).takeLast(10) !in numbers) continue
                list.put(JSONObject().put(if (it.getInt(3) == Telephony.Sms.MESSAGE_TYPE_INBOX) "from" else "to", address)
                    .put("when", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.getLong(2)))).put("text", Rules.hideInText(address, it.getString(1).orEmpty()).take(1_000)))
            }
        }
        return JSONObject().put("texts", list).put("note", "SMS only. RCS chats may not appear here.")
    }

    fun send(to: String, message: String, live: () -> Boolean): JSONObject {
        need(Manifest.permission.SEND_SMS, "send texts")
        if (message.isBlank() || message.length > 1_000) throw Refused("Write a message of 1 to 1,000 characters.")
        val person = one(to)
        val who = person.name?.let { "$it, ${person.number}" } ?: person.number
        val sim = SmsManager.getDefaultSmsSubscriptionId()
        if (sim < 0) throw Refused("Android has no default SIM for texts. The owner can choose one in the phone's SIM settings.")
        // The owner can agree once to a timed text. That covers this task, number and exact message only.
        // A display name can be faked, so a text started by someone's message always asks.
        val task = Approvals.task.get()?.takeIf { id -> Tasks.all.firstOrNull { it.id == id }?.event?.kind != Event.Kind.MESSAGE }
        if (task == null || !Store.mayRepeat(task, person.number, message)) {
            val said = Approvals.ask(context, "Send this text to $who?", message, if (task == null) "Send" else "Send this once", live, wider = if (task == null) null else "Send, and don't ask next time", byVoice = Rules.hearable("$who $message"))
            if (said == Approvals.Answer.WIDER && task != null && live()) Store.allowRepeat(task, person.number, message)
        }
        if (!live()) throw Refused("The request ended before ${Store.name} could send, so nothing was sent.")
        // A timed text may have waited its turn, and it must not go out by itself after the phone locks.
        if (task != null && context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) throw Refused("The phone locked before the text could be sent, so nothing was sent.")
        return deliver(context.getSystemService(SmsManager::class.java).createForSubscriptionId(sim), person, message)
    }

    private fun deliver(sms: SmsManager, person: Person, message: String): JSONObject {
        val parts = sms.divideMessage(message)
        val done = CountDownLatch(parts.size); val failed = AtomicBoolean(false)
        val action = "app.york.SENT.${UUID.randomUUID()}"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(from: Context, intent: Intent) { if (resultCode != Activity.RESULT_OK) failed.set(true); done.countDown() }
        }
        context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            val sent = parts.indices.map { PendingIntent.getBroadcast(context, it, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT) }
            sms.sendMultipartTextMessage(person.number, null, parts, ArrayList(sent), null)
            val finished = done.await(12, TimeUnit.SECONDS)
            if (failed.get()) throw Refused("The phone reported that the text failed to send. Don't retry unless the owner asks.")
            return JSONObject().put("sent", finished).put("to", person.name ?: person.number).put("note", if (finished) "Sent." else "Handed to the phone, but it hasn't confirmed yet. Don't send again.")
        } finally { context.unregisterReceiver(receiver) }
    }
}
