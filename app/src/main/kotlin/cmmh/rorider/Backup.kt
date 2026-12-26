// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import kotlinx.serialization.Serializable
import android.content.Context
import cmmh.rorider.engine.Engine
import cmmh.rorider.engine.MetricsEngine
import cmmh.rorider.engine.Places
import cmmh.rorider.engine.Thresholds
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class Backup(val version: Int, val settings: Settings, val offers: List<OfferRow>, val shifts: List<Shift>)

object BackupFile {
    class NeedsPassword : Exception()
    class WrongPassword : Exception()
    class NotABackup : Exception()

    private const val VERSION = 1
    private val MAGIC = "RORIDER1".toByteArray()
    private const val ROUNDS = 310_000

    fun write(b: Backup, password: String): ByteArray {
        val plain = json.encodeToString(Backup.serializer(), b.copy(version = VERSION)).toByteArray()
        if (password.isEmpty()) return plain
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        return MAGIC + salt + iv + cipher(Cipher.ENCRYPT_MODE, password, salt, iv).doFinal(plain)
    }

    fun read(bytes: ByteArray, password: String): Backup {
        val locked = bytes.size > MAGIC.size + 28 && bytes.copyOf(MAGIC.size).contentEquals(MAGIC)
        if (locked && password.isEmpty()) throw NeedsPassword()
        val plain = if (!locked) bytes else try {
            val salt = bytes.copyOfRange(8, 24); val iv = bytes.copyOfRange(24, 36)
            cipher(Cipher.DECRYPT_MODE, password, salt, iv).doFinal(bytes, 36, bytes.size - 36)
        } catch (_: AEADBadTagException) { throw WrongPassword() }
        val b = try { json.decodeFromString(Backup.serializer(), plain.decodeToString()) } catch (_: IllegalArgumentException) { throw NotABackup() }
        if (b.version > VERSION) throw NotABackup()
        return b
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
    }

    fun csv(rows: List<OfferRow>, s: Settings): String = buildString {
        // Spreadsheets split columns by the phone's convention: where decimals use a comma, they expect semicolons. The mark in front keeps diacritics right.
        val comma = java.text.DecimalFormatSymbols.getInstance(Format.locale).decimalSeparator == ','
        val sep = if (comma) ";" else ","
        append('\uFEFF')
        append("date,time,platform,product,outcome,fare,final_fare,tip,currency,pickup_km,pickup_min,trip_km,trip_min,net_per_km,net_per_hour,profit,measured_min,pickup,destination\n".replace(",", sep))
        val day = SimpleDateFormat("yyyy-MM-dd'$sep'HH:mm:ss", Locale.ROOT)
        for (r in rows) {
            val m = MetricsEngine.compute(r.offer(), s.costs, Thresholds())
            fun n(v: Double?) = v?.let { "%.2f".format(Locale.ROOT, it) }.orEmpty().let { if (comma) it.replace('.', ',') else it }
            append(
                listOf(
                    day.format(Date(r.ts)), r.platform.label, quote(r.product), r.outcome.name.lowercase(), n(r.fare), n(r.finalFare), n(r.tip), r.currency,
                    n(r.pickupKm), r.pickupMin ?: "", n(r.tripKm), r.tripMin ?: "", n(m.perKm), n(m.perHour), n(m.profit), r.rideMin ?: "", quote(r.pickup), quote(r.dest),
                ).joinToString(sep)
            ).append('\n')
        }
    }

    /** One line per finished shift, for the accountant. What was not noted stays empty. */
    fun tripLog(c: Context, shifts: List<Shift>, offers: List<OfferRow>, s: Settings): String = buildString {
        val comma = java.text.DecimalFormatSymbols.getInstance(Format.locale).decimalSeparator == ','
        val sep = if (comma) ";" else ","
        fun n(v: Double?) = v?.let { "%.2f".format(Locale.ROOT, it) }.orEmpty().let { if (comma) it.replace('.', ',') else it }
        // Only a car that burns nothing but fuel has one consumption to multiply with.
        val norm = s.costs.litresPer100?.takeIf { s.costs.engine == Engine.FUEL }
        append('\uFEFF')
        append(listOf(R.string.log_date, R.string.log_from, R.string.log_to, R.string.log_odo_from, R.string.log_odo_to, R.string.log_km, R.string.log_rides, R.string.log_places,
            R.string.log_purpose, R.string.log_car, R.string.log_driver, R.string.log_norm, R.string.log_fuel).joinToString(sep) { quote(c.getString(it)) }).append('\n')
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT); val hour = SimpleDateFormat("HH:mm", Locale.ROOT)
        for (x in shifts.filter { it.end != null }.sortedBy { it.start }) {
            val rides = offers.filter { it.outcome == Outcome.ACCEPTED && it.ts >= x.start && it.ts < x.end!! }
            val km = x.work(x.end!!).odoKm
            val towns = rides.sortedBy { it.ts }.flatMap { listOfNotNull(it.pickup, it.dest) }.mapNotNull(Places::town).distinctBy(Places::key)
            append(listOf(day.format(Date(x.start)), hour.format(Date(x.start)), hour.format(Date(x.end)), x.odoStart ?: "", x.odoEnd ?: "", km ?: "", rides.size, quote(towns.joinToString(", ")),
                quote(s.tripLog.purpose), quote(s.tripLog.car), quote(s.tripLog.driver), n(norm), n(if (norm != null && km != null) km * norm / 100 else null)).joinToString(sep)).append('\n')
        }
    }

    /** Text comes from another app's screen: quoted, and never left to run as a spreadsheet formula. */
    private fun quote(s: String?): String {
        val t = s.orEmpty().let { if (it.firstOrNull() in listOf('=', '+', '-', '@')) "'$it" else it }
        return "\"" + t.replace("\"", "\"\"") + "\""
    }
}
