// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import cmmh.rorider.engine.*

enum class Outcome { UNKNOWN, ACCEPTED, LOST, REFUSED }

@Serializable
data class OfferRow(
    val id: Long = 0,
    val ts: Long,
    val platform: Platform,
    val fare: Double,
    val currency: String,
    val pickupKm: Double? = null,
    val pickupMin: Int? = null,
    val tripKm: Double? = null,
    val tripMin: Int? = null,
    val pickup: String? = null,
    val dest: String? = null,
    val product: String? = null,
    val multiplier: Double? = null,
    val toll: Double = 0.0,
    val source: Source = Source.TREE,
    val suspect: Boolean = false,
    val outcome: Outcome = Outcome.UNKNOWN,
    /** What the ride really paid, when it differs from the offer. */
    val finalFare: Double? = null,
    val tip: Double = 0.0,
    /** Shown during another ride. */
    val onTrip: Boolean = false,
    /** Measured minutes from acceptance to the end of the ride. */
    val rideMin: Int? = null,
    /** Refusing it would not count, the offer said. */
    val free: Boolean = false,
) {
    fun offer() = Offer(
        platform, finalFare ?: fare, currency,
        if (pickupKm != null && pickupMin != null) Leg(pickupMin, pickupKm) else null,
        if (tripKm != null && tripMin != null) Leg(tripMin, tripKm) else null,
        pickup, dest, product, multiplier, toll, source = source,
        issues = buildSet { if (pickupKm == null || tripKm == null) add(Issue.PARTIAL); if (suspect) add(Issue.SUSPECT) },
    )
    /** Came during a ride, and nothing has told yet whether it was accepted. */
    val unsure: Boolean get() = onTrip && outcome == Outcome.UNKNOWN
    val tooShort: Boolean get() = rideMin != null && pickupMin != null && tripMin != null && rideMin * 2 < pickupMin + tripMin
    /** What it left the driver: after commission and tolls, tip included. */
    fun earned(costs: CostProfile): Double = MetricsEngine.compute(offer(), costs, Thresholds()).net + tip

    fun past(costs: CostProfile): Past {
        val o = offer(); val m = MetricsEngine.compute(o, costs, Thresholds())
        return Past(ts, platform, m.perKm, m.perHour, m.totalKm, m.totalMin, outcome == Outcome.ACCEPTED, m.net + tip, onTrip, unsure, rideMin, pickup, dest, o.issues.isEmpty(), tripKm, outcome == Outcome.LOST, free)
    }
}

@Serializable
data class Shift(
    val id: Long = 0,
    val start: Long,
    val end: Long? = null,
    val pausedMs: Long = 0,
    val pausedAt: Long? = null,
    val odoStart: Int? = null,
    val odoEnd: Int? = null,
    /** Finished breaks. Null in shifts recorded before their times were kept. */
    val breaks: List<Break>? = null,
) {
    fun pause(t: Long) = copy(pausedAt = t)
    fun resume(t: Long): Shift = if (pausedAt == null) this else copy(
        pausedAt = null, pausedMs = pausedMs + (t - pausedAt),
        breaks = if (pausedMs > 0 && breaks == null) null else breaks.orEmpty() + Break(pausedAt, t),
    )
    /** Ends at [t]; what was recorded after it no longer counts. */
    fun endAt(t: Long): Shift = resume(t).let { s ->
        val kept = s.breaks?.filter { it.from < t }?.map { it.copy(to = minOf(it.to, t)) }
        s.copy(end = t, breaks = kept, pausedMs = kept?.sumOf { it.to - it.from } ?: s.pausedMs)
    }
    fun work(now: Long) = Work(start, end ?: pausedAt ?: now, breaks ?: if (pausedMs == 0L) emptyList() else null, if (odoStart != null && odoEnd != null && odoEnd > odoStart) odoEnd - odoStart else null, open = end == null, running = end == null && pausedAt == null)

    fun workedMs(now: Long): Long = ((end ?: pausedAt ?: now) - start - pausedMs).coerceAtLeast(0)
}

class Db(context: Context, name: String? = "rorider.db") : SQLiteOpenHelper(context, name, null, 4) {
    private val changes = MutableStateFlow(0)
    /** Ticks on every write, so screens know to reload. */
    val version: StateFlow<Int> = changes

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE offers(id INTEGER PRIMARY KEY, ts INTEGER NOT NULL, platform TEXT NOT NULL, fare REAL NOT NULL, currency TEXT NOT NULL,
            pickup_km REAL, pickup_min INTEGER, trip_km REAL, trip_min INTEGER, pickup TEXT, dest TEXT, product TEXT, multiplier REAL,
            toll REAL NOT NULL, source TEXT NOT NULL, suspect INTEGER NOT NULL, outcome TEXT NOT NULL, final_fare REAL, tip REAL NOT NULL,
            on_trip INTEGER NOT NULL DEFAULT 0, ride_min INTEGER, free INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX offers_ts ON offers(ts)")
        db.execSQL(
            """CREATE TABLE shifts(id INTEGER PRIMARY KEY, start INTEGER NOT NULL, stop INTEGER, paused_ms INTEGER NOT NULL, paused_at INTEGER,
            odo_start INTEGER, odo_end INTEGER, breaks TEXT)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("ALTER TABLE offers ADD COLUMN on_trip INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE offers ADD COLUMN ride_min INTEGER")
            db.execSQL("ALTER TABLE shifts ADD COLUMN breaks TEXT")
        }
        if (old < 4) db.execSQL("ALTER TABLE offers ADD COLUMN free INTEGER NOT NULL DEFAULT 0")
        // Earlier versions left some house numbers in, such as "12-14", "l18" and flats.
        if (old < 4 && !App.settings.now.houseNumbers) for (c in listOf("pickup", "dest"))
            db.rawQuery("SELECT DISTINCT $c AS a FROM offers WHERE $c IS NOT NULL", null).rows { text("a")!! }.forEach { a ->
                val clean = Places.withoutNumbers(a)
                if (clean != a) db.execSQL("UPDATE offers SET $c=?1 WHERE $c=?2", arrayOf<Any?>(clean.ifEmpty { null }, a))
            }
    }

    private fun changed() = changes.update { it + 1 }

    fun saveOffer(o: OfferRow): Long {
        val v = ContentValues().apply {
            put("ts", o.ts); put("platform", o.platform.name); put("fare", o.fare); put("currency", o.currency)
            put("pickup_km", o.pickupKm); put("pickup_min", o.pickupMin); put("trip_km", o.tripKm); put("trip_min", o.tripMin)
            put("pickup", o.pickup); put("dest", o.dest); put("product", o.product); put("multiplier", o.multiplier); put("toll", o.toll)
            put("source", o.source.name); put("suspect", o.suspect); put("outcome", o.outcome.name); put("final_fare", o.finalFare); put("tip", o.tip)
            put("on_trip", o.onTrip); put("ride_min", o.rideMin); put("free", o.free)
        }
        return save("offers", o.id, v)
    }

    /** The same offer, read more completely. Never touches what is known about its outcome, and does not bring back a deleted one. */
    fun refine(o: OfferRow) {
        writableDatabase.update("offers", ContentValues().apply {
            put("pickup_km", o.pickupKm); put("pickup_min", o.pickupMin); put("trip_km", o.tripKm); put("trip_min", o.tripMin)
            put("pickup", o.pickup); put("dest", o.dest); put("product", o.product); put("multiplier", o.multiplier); put("suspect", o.suspect); put("free", o.free)
        }, "id=?", arrayOf("${o.id}")); changed()
    }

    /** Writes only what the driver changed, so nothing learned meanwhile is lost. */
    fun edit(before: OfferRow, after: OfferRow) {
        val v = ContentValues().apply {
            if (after.outcome != before.outcome) put("outcome", after.outcome.name)
            if (after.finalFare != before.finalFare) put("final_fare", after.finalFare)
            if (after.tip != before.tip) put("tip", after.tip)
            if (after.suspect != before.suspect) put("suspect", after.suspect)
        }
        if (v.size() > 0) { writableDatabase.update("offers", v, "id=?", arrayOf("${after.id}")); changed() }
    }

    /** Starts a shift unless one is running. */
    @Synchronized fun startShift(s: Shift) { if (openShift() == null) saveShift(s) }

    fun saveShift(s: Shift): Long = save("shifts", s.id, ContentValues().apply {
        put("start", s.start); put("stop", s.end); put("paused_ms", s.pausedMs); put("paused_at", s.pausedAt)
        put("odo_start", s.odoStart); put("odo_end", s.odoEnd)
        put("breaks", s.breaks?.let { json.encodeToString(it) })
    })

    private var lastId = 0L
    @Synchronized private fun newId(): Long = maxOf(System.currentTimeMillis(), lastId + 1).also { lastId = it }

    private fun save(table: String, id: Long, v: ContentValues): Long {
        // SQLite would give a deleted row's number to the next one, and a late measurement would land on the wrong offer.
        v.put("id", if (id != 0L) id else newId())
        return writableDatabase.insertWithOnConflict(table, null, v, SQLiteDatabase.CONFLICT_REPLACE).also { changed() }
    }

    /** [duringRide]: a ride in the other app was on at the same time. */
    fun setOutcome(id: Long, outcome: Outcome, duringRide: Boolean = false) {
        writableDatabase.update("offers", ContentValues().apply { put("outcome", outcome.name); if (duringRide) put("on_trip", true) }, "id=?", arrayOf("$id")); changed()
    }

    /** What the ride screens showed. An answer the driver already gave stays. [ownRide]: it was not a second ride after all. */
    fun settle(id: Long, outcome: Outcome, ownRide: Boolean = false) {
        writableDatabase.execSQL("UPDATE offers SET outcome=?1, on_trip=CASE WHEN ?2 THEN 0 ELSE on_trip END WHERE id=?3 AND outcome='UNKNOWN'", arrayOf<Any>(outcome.name, if (ownRide) 1 else 0, id)); changed()
    }

    /** Leaves the answer to the driver. */
    fun ask(id: Long) { writableDatabase.execSQL("UPDATE offers SET on_trip=1 WHERE id=?1 AND outcome='UNKNOWN'", arrayOf<Any>(id)); changed() }

    /** The driver says none of these were accepted. */
    fun refuse(ids: List<Long>) {
        if (ids.isEmpty()) return
        writableDatabase.execSQL("UPDATE offers SET outcome='REFUSED' WHERE outcome='UNKNOWN' AND id IN (${ids.joinToString(",")})"); changed()
    }

    fun unsure(from: Long): List<OfferRow> = offers(from).filter { it.unsure }

    fun setRideMinutes(id: Long, min: Int) {
        // Far shorter than promised usually means cancelled. That cannot be seen, so the driver is asked.
        writableDatabase.execSQL("UPDATE offers SET ride_min=?1, suspect=CASE WHEN ?1*2<pickup_min+trip_min THEN 1 ELSE suspect END WHERE id=?2", arrayOf<Any>(min, id)); changed()
    }

    fun deleteOffer(id: Long) { writableDatabase.delete("offers", "id=?", arrayOf("$id")); changed() }
    fun deleteShift(id: Long) { writableDatabase.delete("shifts", "id=?", arrayOf("$id")); changed() }

    fun deleteAll() {
        writableDatabase.run { delete("offers", null, null); delete("shifts", null, null); execSQL("VACUUM") }
        changed()
    }

    fun offers(from: Long = 0, to: Long = Long.MAX_VALUE): List<OfferRow> =
        readableDatabase.rawQuery("SELECT * FROM offers WHERE ts>=? AND ts<? ORDER BY ts DESC", arrayOf("$from", "$to")).rows {
            OfferRow(
                long("id")!!, long("ts")!!, enumValueOf(text("platform")!!), real("fare")!!, text("currency")!!,
                real("pickup_km"), long("pickup_min")?.toInt(), real("trip_km"), long("trip_min")?.toInt(),
                text("pickup"), text("dest"), text("product"), real("multiplier"), real("toll")!!,
                enumValueOf(text("source")!!), long("suspect") != 0L, enumValueOf(text("outcome")!!), real("final_fare"), real("tip")!!,
                long("on_trip") != 0L, long("ride_min")?.toInt(), long("free") != 0L,
            )
        }

    fun shifts(): List<Shift> = readableDatabase.rawQuery("SELECT * FROM shifts ORDER BY start DESC", null).rows {
        Shift(long("id")!!, long("start")!!, long("stop"), long("paused_ms")!!, long("paused_at"), long("odo_start")?.toInt(), long("odo_end")?.toInt(),
            text("breaks")?.let { json.decodeFromString<List<Break>>(it) })
    }

    fun openShift(): Shift? = shifts().firstOrNull { it.end == null }

    /** Adds what is not already there. Returns how many records were new. */
    fun merge(offers: List<OfferRow>, shifts: List<Shift>): Int {
        val haveOffers = offers().mapTo(HashSet()) { Triple(it.ts, it.platform, it.fare) }
        val haveShifts = shifts().mapTo(HashSet()) { it.start }
        val newOffers = offers.filter { haveOffers.add(Triple(it.ts, it.platform, it.fare)) }
        val newShifts = shifts.filter { haveShifts.add(it.start) }
        writableDatabase.beginTransaction()
        try {
            newOffers.forEach { saveOffer(it.copy(id = 0)) }
            // A shift that was running when the file was made ended there; it must not come back to life.
            newShifts.forEach { s ->
                val done = if (s.end != null) s else s.endAt(s.pausedAt ?: offers.filter { it.ts >= s.start }.maxOfOrNull { it.ts + 1 } ?: s.start)
                saveShift(done.copy(id = 0))
            }
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
        changed()
        return newOffers.size + newShifts.size
    }

    private fun <T> Cursor.rows(read: Cursor.() -> T): List<T> = use { buildList { while (moveToNext()) add(read()) } }
    private fun Cursor.long(c: String): Long? = getColumnIndexOrThrow(c).let { if (isNull(it)) null else getLong(it) }
    private fun Cursor.real(c: String): Double? = getColumnIndexOrThrow(c).let { if (isNull(it)) null else getDouble(it) }
    private fun Cursor.text(c: String): String? = getString(getColumnIndexOrThrow(c))
}

fun Offer.toRow(ts: Long, id: Long, keepHouseNumbers: Boolean, onTrip: Boolean): OfferRow {
    fun clean(a: String?) = if (keepHouseNumbers) a else a?.let(Places::withoutNumbers)?.ifEmpty { null }
    return OfferRow(
        id, ts, platform, fare, currency, pickup?.km, pickup?.min, trip?.km, trip?.min, clean(pickupAddress), clean(destAddress),
        product, multiplier, toll, source, Issue.SUSPECT in issues, onTrip = onTrip, free = freeToRefuse,
    )
}
