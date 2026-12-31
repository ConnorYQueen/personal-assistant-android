package app.york

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import org.json.JSONObject
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Roughly where the phone is: the city, never the street. Looked up only when an answer needs it. */
object Here {
    const val PERMISSION = Manifest.permission.ACCESS_COARSE_LOCATION
    private const val FRESH_MS = 10 * 60_000L
    private const val OLD_MS = 12 * 3_600_000L

    fun allowed(context: Context) = Setup.has(context, PERMISSION)

    /** Null if the phone can't tell. Blocks for up to about 6 seconds, so never call it on the main thread. */
    fun place(context: Context): Lookup.Place? {
        if (!allowed(context)) return null
        val saved = Store.here; val age = System.currentTimeMillis() - Store.hereAt
        if (saved != null && age in 0..FRESH_MS) return saved
        // Android can refuse a location while the app is in the background. The last place is then the best answer.
        val at = locate(context) ?: return saved?.takeIf { age in 0..OLD_MS }
        val seen = System.currentTimeMillis() - maxOf(0, (SystemClock.elapsedRealtimeNanos() - at.elapsedRealtimeNanos) / 1_000_000)
        if (saved != null && Store.hereAt > seen) return saved
        val (latitude, longitude) = rough(at.latitude) to rough(at.longitude)
        if (saved != null && saved.latitude == latitude && saved.longitude == longitude && saved.name.isNotEmpty()) return saved.also { Store.found(it, seen) }
        return Lookup.Place(name(context, latitude, longitude), latitude, longitude).also { Store.found(it, seen) }
    }

    /** Within about a kilometre, so no service is told the exact spot. */
    fun rough(degrees: Double) = Math.round(degrees * 100) / 100.0

    @SuppressLint("MissingPermission")
    private fun locate(context: Context): Location? {
        val manager = context.getSystemService(LocationManager::class.java)
        val from = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { try { manager.isProviderEnabled(it) } catch (_: Exception) { false } }
        val last = { from.mapNotNull { try { manager.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.elapsedRealtimeNanos }
            ?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < OLD_MS * 1_000_000 } }
        last()?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < FRESH_MS * 1_000_000 }?.let { return it }
        val provider = from.firstOrNull() ?: return null
        val found = CompletableFuture<Location?>(); val cancel = CancellationSignal()
        return try { manager.getCurrentLocation(provider, cancel, { it.run() }) { found.complete(it) }; found.get(5, TimeUnit.SECONDS) }
            catch (_: Exception) { cancel.cancel(); null } ?: last()
    }

    @Suppress("DEPRECATION")
    private fun name(context: Context, latitude: Double, longitude: Double): String = try {
        CompletableFuture.supplyAsync { Geocoder(context, Locale.US).getFromLocation(latitude, longitude, 1)?.firstOrNull() }.get(4, TimeUnit.SECONDS)
            ?.let { listOfNotNull(it.locality ?: it.subAdminArea, it.adminArea, it.countryCode).distinct().joinToString(", ") }.orEmpty()
    } catch (_: Exception) { "" }

    /** For the agent or the model, when a request depends on where the owner is or what time it is there. */
    fun tell(context: Context): JSONObject {
        val now = ZonedDateTime.now(); val place = place(context)
        val answer = JSONObject().put("localTime", now.toLocalDateTime().withNano(0).toString()).put("timeZone", now.zone.id)
        if (place != null) return answer.put("city", place.name.ifEmpty { "unknown" }).put("latitude", place.latitude).put("longitude", place.longitude).put("minutesAgo", (System.currentTimeMillis() - Store.hereAt) / 60_000)
        Store.place?.let { answer.put("chosenCity", it.name) }
        return answer.put("location", if (allowed(context)) "The phone couldn't tell where it is. Location may be off." else "Not allowed. The owner can allow it in the app's Settings, under Location.")
    }
}
