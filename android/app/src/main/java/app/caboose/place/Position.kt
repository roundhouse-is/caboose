package app.caboose.place

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import java.util.Locale
import kotlin.coroutines.resume

/** The phone's own positioning and address lookup. No Google Play services: the app is also installed where there are none. */
object Position {
    const val LIMIT_MS = 20_000L
    /** Android looks for an approximate position no more than once in this time, whatever is asked, so a last one this old is as new as it gets. */
    const val ROUGH_FRESH_MS = 10 * 60_000L
    /** A provider may first hand out what it still had. Older than this is not where the user is now. */
    private const val FRESH_MS = 15_000L
    private const val LOOKUP_MS = 5_000L
    /** Among places of the same name, one this close is the one that is meant. */
    private const val NEAR_M = 50_000.0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun on(ctx: Context) = ctx.getSystemService(LocationManager::class.java).isLocationEnabled

    fun fix(l: Location) = Fix(Spot(l.latitude, l.longitude), if (l.hasAccuracy()) l.accuracy else PlaceText.ROUGH_M,
        (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000, if (l.hasSpeed()) l.speed else -1f, if (l.hasBearing()) l.bearing else -1f)

    /** The satellites are asked by name too: the fused provider may settle for the network indoors and then never turn them on. */
    private fun providers(m: LocationManager, precise: Boolean): List<String> {
        val has = m.allProviders.toSet()
        return listOfNotNull(if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER.takeIf { precise }, LocationManager.NETWORK_PROVIDER).filter { it in has }
    }

    /** Positions as they come, until the collector stops. The caller has checked the permission. */
    fun updates(ctx: Context, precise: Boolean, everyMs: Long): Flow<Location> = listen(ctx, precise, everyMs, sharp = true)

    /** Now and then, from the network, which costs little. Only a phone that has no such positions turns the satellites on. What a maps app looks up in between is taken too. */
    fun slow(ctx: Context, everyMs: Long): Flow<Location> = listen(ctx, !ctx.getSystemService(LocationManager::class.java).run { NETWORK in allProviders && isProviderEnabled(NETWORK) }, everyMs, sharp = false)
    private const val NETWORK = LocationManager.NETWORK_PROVIDER

    @SuppressLint("MissingPermission")
    private fun listen(ctx: Context, precise: Boolean, everyMs: Long, sharp: Boolean): Flow<Location> = callbackFlow {
        val m = ctx.getSystemService(LocationManager::class.java)
        // All four are written out: before Android 11 the interface has no bodies for them and calls the missing ones.
        val l = object : LocationListener {
            override fun onLocationChanged(p: Location) { trySend(p) }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        providers(m, precise).forEach { p ->
            // Without the quality the fused provider only balances: it repeats the place it last knew, with the time of now on it.
            if (Build.VERSION.SDK_INT >= 31) m.requestLocationUpdates(p, LocationRequest.Builder(everyMs).setQuality(if (sharp) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).setMinUpdateIntervalMillis(if (sharp) everyMs else everyMs / 4).build(), ctx.mainExecutor, l)
            else m.requestLocationUpdates(p, everyMs, 0f, l, Looper.getMainLooper())
        }
        awaitClose { m.removeUpdates(l) }
    }

    /** A position of now, or null after [LIMIT_MS]. The best so far is taken when nothing sharp comes. */
    suspend fun now(ctx: Context, precise: Boolean): Fix? {
        val t0 = SystemClock.elapsedRealtime()
        var best: Location? = null
        withTimeoutOrNull(LIMIT_MS) {
            updates(ctx, precise, 1_000).first { l ->
                if (fix(l).ageMs > FRESH_MS) return@first false
                if (best.let { it == null || fix(l).within <= fix(it).within || fix(it).ageMs > 5_000 }) best = l
                PlaceText.enough(fix(l).within, SystemClock.elapsedRealtime() - t0, precise)
            }
        }
        return best?.let(::fix)
    }

    /** The newest position the phone still has, of whatever age. */
    @SuppressLint("MissingPermission")
    fun last(ctx: Context, precise: Boolean): Fix? {
        val m = ctx.getSystemService(LocationManager::class.java)
        return (providers(m, precise) + LocationManager.PASSIVE_PROVIDER).mapNotNull { p -> runCatching { m.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }?.let(::fix)
    }

    /** Null when the phone has no lookup, it is offline or it took too long. The old call cannot be interrupted, so it is left behind. */
    private suspend fun lookup(ctx: Context, ask: (Geocoder) -> List<Address>?, askNew: (Geocoder, Geocoder.GeocodeListener) -> Unit): List<Address>? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(ctx, Locale.getDefault())
        return withTimeoutOrNull(LOOKUP_MS) {
            if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { c ->
                val l = object : Geocoder.GeocodeListener {
                    override fun onGeocode(a: MutableList<Address>) { if (c.isActive) c.resume(a) }
                    override fun onError(m: String?) { if (c.isActive) c.resume(null) }
                }
                runCatching { askNew(g, l) }.onFailure { if (c.isActive) c.resume(null) }
            } else scope.async { runCatching { ask(g) }.getOrNull() }.await()
        }
    }

    /** Whether the phone's geocoder finds [word] as a town, region or country by that name. False when it cannot tell. */
    @Suppress("DEPRECATION")
    suspend fun isPlace(ctx: Context, word: String): Boolean = lookup(ctx, { it.getFromLocationName(word, 3) }, { g, l -> g.getFromLocationName(word, 3, l) }).orEmpty()
        .any { a -> listOfNotNull(a.locality, a.subAdminArea, a.adminArea, a.countryName, a.featureName.takeIf { a.locality == null }).any { it.equals(word, true) } }

    @Suppress("DEPRECATION")
    suspend fun place(ctx: Context, s: Spot): Place? = lookup(ctx, { it.getFromLocation(s.lat, s.lon, 1) }, { g, l -> g.getFromLocation(s.lat, s.lon, 1, l) })?.firstOrNull()?.let { a ->
        Place(PlaceText.flat(a.getAddressLine(0).orEmpty()), PlaceText.flat(listOf(a.subLocality, a.locality ?: a.subAdminArea, a.adminArea, a.countryName).filter { !it.isNullOrBlank() }.distinct().joinToString(", ")))
            .takeIf { it.line.isNotBlank() || it.area.isNotBlank() }
    }

    /** A town for the weather: its name and region, as the phone's geocoder writes them. Null: no lookup. Empty: no such place. */
    @Suppress("DEPRECATION")
    suspend fun towns(ctx: Context, name: String): List<Town>? = lookup(ctx, { it.getFromLocationName(name, 1) }, { g, l -> g.getFromLocationName(name, 1, l) })
        ?.filter { it.hasLatitude() && it.hasLongitude() }?.map { a -> Town(Spot(a.latitude, a.longitude), town(a) ?: PlaceText.flat(name, 60), region(a)) }

    /** Places of this name or postcode with their country codes, for a search about one. Null: no lookup. */
    @Suppress("DEPRECATION")
    suspend fun places(ctx: Context, words: String): List<app.caboose.agent.FoundPlace>? = lookup(ctx, { it.getFromLocationName(words, 5) }, { g, l -> g.getFromLocationName(words, 5, l) })
        ?.map { a -> app.caboose.agent.FoundPlace(town(a).orEmpty(), a.countryCode.orEmpty()) }

    /** The country a town is in, as the phone's geocoder names it. Null when it cannot tell. */
    @Suppress("DEPRECATION")
    suspend fun country(ctx: Context, town: String): String? = lookup(ctx, { it.getFromLocationName(town, 1) }, { g, l -> g.getFromLocationName(town, 1, l) })?.firstOrNull()?.countryName?.takeIf { it.isNotBlank() }

    /** Places the geocoder finds for [q] with the name it gives each, such as a business, and its address. */
    @Suppress("DEPRECATION")
    suspend fun listings(ctx: Context, q: String): List<app.caboose.folders.RentalBranch.Listing> = lookup(ctx, { it.getFromLocationName(q, 5) }, { g, l -> g.getFromLocationName(q, 5, l) }).orEmpty()
        .filter { it.hasLatitude() && it.hasLongitude() && !it.featureName.isNullOrBlank() }
        .map { app.caboose.folders.RentalBranch.Listing(it.featureName, PlaceText.flat(it.getAddressLine(0).orEmpty()), it.latitude, it.longitude) }

    /** The town of a position, for the head of the weather card. Null when the phone cannot tell. */
    @Suppress("DEPRECATION")
    suspend fun town(ctx: Context, s: Spot): Town? = lookup(ctx, { it.getFromLocation(s.lat, s.lon, 1) }, { g, l -> g.getFromLocation(s.lat, s.lon, 1, l) })
        ?.firstOrNull()?.let { a -> town(a)?.let { Town(s, it, region(a)) } }

    /** The town and the country of a position, for [TownNow]. */
    @Suppress("DEPRECATION")
    suspend fun townAt(ctx: Context, s: Spot): TownNow.Town? = lookup(ctx, { it.getFromLocation(s.lat, s.lon, 1) }, { g, l -> g.getFromLocation(s.lat, s.lon, 1, l) })
        ?.firstOrNull()?.let { a -> listOf(a.locality, a.subAdminArea, a.adminArea).firstOrNull { !it.isNullOrBlank() }?.let { TownNow.Town(PlaceText.flat(it, 60), PlaceText.flat(a.countryName.orEmpty(), 60)) } }

    private fun town(a: Address) = listOf(a.locality, a.subAdminArea, a.featureName.takeIf { a.locality == null && a.featureName?.any { it.isLetter() } == true }).firstOrNull { !it.isNullOrBlank() }?.let { PlaceText.flat(it, 60) }
    private fun region(a: Address) = PlaceText.flat((a.adminArea ?: a.countryName).orEmpty(), 60)

    /** Null: no lookup. Empty: it knows no such place. */
    @Suppress("DEPRECATION")
    private suspend fun named(ctx: Context, name: String): List<Target>? = lookup(ctx, { it.getFromLocationName(name, 5) }, { g, l -> g.getFromLocationName(name, 5, l) })
        ?.filter { it.hasLatitude() && it.hasLongitude() }?.map { Target(Spot(it.latitude, it.longitude), PlaceText.flat(it.getAddressLine(0) ?: it.featureName ?: name)) }

    /** Where an address is that the phone's geocoder knows, or null when it does not. Stays on the phone. The geocoder gives no time zone, so a country with several on land has none. */
    suspend fun located(ctx: Context, address: String): Located? = whereabouts(ctx, address)?.firstOrNull()
    /** The same. Null: no lookup, as while offline. Empty: it knows no such place. */
    @Suppress("DEPRECATION")
    suspend fun whereabouts(ctx: Context, address: String): List<Located>? =
        lookup(ctx, { it.getFromLocationName(address, 1) }, { g, l -> g.getFromLocationName(address, 1, l) })
            ?.filter { it.hasLatitude() && it.hasLongitude() }?.map { val p = Spot(it.latitude, it.longitude); val code = it.countryCode.orEmpty(); Located(p, app.caboose.folders.Zones.at(code, p), code) }
    suspend fun coords(ctx: Context, address: String): Spot? = located(ctx, address)?.spot

    /** Where [words] is. [near] helps to choose between places of the same name. */
    suspend fun find(ctx: Context, words: String, near: Spot?): Found {
        PlaceText.spot(words)?.let { return Found.At(Target(it, PlaceText.POINT)) }
        val l = named(ctx, words) ?: return Found.NoLookup
        return pick(l, near)?.let { Found.At(it) } ?: Found.Unknown
    }

    internal fun pick(l: List<Target>, near: Spot?): Target? =
        near?.let { n -> l.minByOrNull { PlaceText.distance(n, it.spot) }?.takeIf { PlaceText.distance(n, it.spot) <= NEAR_M } } ?: l.firstOrNull()
}

sealed interface Found {
    data class At(val to: Target) : Found
    data object NoLookup : Found
    data object Unknown : Found
}
