package app.york

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** Facts about the phone itself: its own number, and what its settings say. Nothing here can change anything. */
object Device {
    const val NUMBER = Manifest.permission.READ_PHONE_NUMBERS

    @android.annotation.SuppressLint("MissingPermission", "HardwareIds")
    fun numbers(context: Context): List<String> {
        if (!Store.knowsNumber || !Setup.has(context, NUMBER) || !Setup.has(context, Manifest.permission.READ_PHONE_STATE)) throw Refused("${Store.name} isn't allowed to see the owner's phone number. They can allow it in the app's Settings, under Your phone.")
        val cards = context.getSystemService(SubscriptionManager::class.java)
        val found = cards?.activeSubscriptionInfoList.orEmpty().map { card ->
            @Suppress("DEPRECATION")
            (if (android.os.Build.VERSION.SDK_INT >= 33) try { cards.getPhoneNumber(card.subscriptionId) } catch (_: RuntimeException) { "" } else card.number.orEmpty())
                .ifBlank { context.getSystemService(TelephonyManager::class.java).createForSubscriptionId(card.subscriptionId).line1Number.orEmpty() }
        }
        return found.filter { number -> number.count(Char::isDigit) >= 7 }.distinct()
    }

    /** The only pages that can be opened. None of them shows passwords, accounts or security settings. */
    val pages = linkedMapOf(
        "main" to Settings.ACTION_SETTINGS, "about_phone" to Settings.ACTION_DEVICE_INFO_SETTINGS, "software_update" to "android.settings.SYSTEM_UPDATE_SETTINGS", "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "wifi" to Settings.ACTION_WIFI_SETTINGS, "mobile_data" to Settings.ACTION_DATA_USAGE_SETTINGS, "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS, "sound" to Settings.ACTION_SOUND_SETTINGS, "do_not_disturb" to "android.settings.ZEN_MODE_SETTINGS", "apps" to Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS, "date_time" to Settings.ACTION_DATE_SETTINGS, "language" to Settings.ACTION_LOCALE_SETTINGS,
    )

    private val ids = Regex("(?i)\\b(imei|meid|eid|iccid|imsi|serial|(?:mac|ip|bluetooth(?: device)?) address|wi-?fi mac|bssid|android id|build fingerprint)\\b")
    private val long = Regex("(?<!\\d)\\d(?:[ -]?\\d){13,}(?!\\d)")

    private val address = Regex("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b")
    private val email = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
    private val phone = Regex("(?<![\\d.])(?!\\d{4}-\\d{2}-\\d{2})\\+?\\(?\\d(?:[ ()-]*\\d){9,12}(?![\\d.])")
    private val account = Regex("(?i)\\b(google|samsung|oneplus|heytap|oppo|xiaomi|mi) account\\b")

    /** Whether a web search contains this phone's own number, however it's written. */
    fun mentions(context: Context, text: String): Boolean {
        if (!Store.knowsNumber) return false
        val digits = text.filter(Char::isDigit); if (digits.length < 7) return false
        return try { numbers(context).any { number -> number.filter(Char::isDigit).takeLast(10) in digits } } catch (_: RuntimeException) { false }
    }

    /** Every app that shows a settings page. It can never be allowed to tap in one, whatever the phone's maker called it. */
    fun settingsApps(context: Context): Set<String> = pages.values.mapNotNull { action ->
        context.packageManager.resolveActivity(Intent(action), android.content.pm.PackageManager.MATCH_SYSTEM_ONLY or android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }.toSet()

    /** Numbers that identify this phone aren't needed to answer anything, so they never leave it. */
    fun tidy(lines: List<String>, number: Boolean = false): List<String> {
        val result = ArrayList<String>(); var hide = false
        for (line in lines) {
            val text = Rules.flat(line); if (text.isEmpty()) continue
            if (email.containsMatchIn(text) || account.containsMatchIn(text)) { hide = false; result += "[account hidden]"; continue }
            val name = ids.find(text)
            if (name != null) { result += "${name.value}: [hidden]"; hide = text.none(Char::isDigit) && ':' !in text; continue }
            // The value is often a line of its own, under the name.
            if (hide) { hide = false; if (text.any(Char::isDigit) || ':' in text) continue }
            result += Rules.hideKeys(Rules.hideCodes(text.replace(long, "[number hidden]").replace(address, "[address hidden]").let { if (number) it else it.replace(phone, "[number hidden]") }))
        }
        return result
    }
}
