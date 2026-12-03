// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Бухта (Маяк людям): коды активации на N дней и 5 бесплатных минут без кода.

package com.csqtt.client

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Код активации — 15 байт в Base32 (24 знака, по 4 через дефис):
 *  - 8 байт данных: версия, день выпуска, число дней, случайный номер;
 *  - 7 байт подписи HMAC-SHA256 общим секретом (BuildConfig.BUHTA_ACT_SECRET, задаётся CI).
 * Создаёт код только админка; люди его только проверяют. Срок считается с момента ввода.
 */
internal object BuhtaActivation {
    private const val PREFS = "buhta_activation"
    private const val K_UNTIL = "until"
    private const val K_USED = "used_serials"
    private const val K_GRACE_START = "grace_start"
    private const val K_MAX_SEEN = "max_seen"
    private const val K_PENDING = "pending_serial"
    private const val K_PREV_UNTIL = "prev_until"
    private const val K_SLOT = "slot"
    private const val K_ADMIN_SLOT = "admin_next_slot"
    const val SLOT_MIN = 2
    const val SLOT_MAX = 249
    const val ADMIN_IP = "10.77.0.254"

    /** Админка: следующий номер человека для нового кода (2..249 по кругу). */
    fun nextSlot(context: Context): Int {
        val p = prefs(context)
        val cur = p.getInt(K_ADMIN_SLOT, SLOT_MIN).let { if (it in SLOT_MIN..SLOT_MAX) it else SLOT_MIN }
        p.edit().putInt(K_ADMIN_SLOT, if (cur >= SLOT_MAX) SLOT_MIN else cur + 1).apply()
        return cur
    }

    /** Адрес телефона в туннеле: из кода (номер человека), иначе — по метке телефона. */
    fun tunnelIp(context: Context): String {
        val slot = prefs(context).getInt(K_SLOT, 0).takeIf { it in SLOT_MIN..SLOT_MAX }
            ?: (SLOT_MIN + (BuhtaPeople.deviceId(context).take(8).toLong(16) % (SLOT_MAX - SLOT_MIN + 1)).toInt())
        return "10.77.0.$slot"
    }

    const val GRACE_MS = 5L * 60 * 1000
    const val GRACE_EVERY_MS = 6L * 60 * 60 * 1000
    private const val DAY_MS = 24L * 60 * 60 * 1000
    // День 0 = 1 января 2026 (UTC).
    private const val EPOCH_MS = 1_767_225_600_000L
    // Невведённый код живёт 90 дней с выпуска.
    private const val CODE_SHELF_DAYS = 90
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    data class Status(
        val activeUntil: Long,
        val graceUntil: Long,
        val graceAvailable: Boolean,
    ) {
        fun active(now: Long) = activeUntil > now
        fun inGrace(now: Long) = graceUntil > now
    }

    private val state = MutableStateFlow(Status(0L, 0L, true))
    val status: StateFlow<Status> = state

    private fun secret(): ByteArray = BuildConfig.BUHTA_ACT_SECRET.toByteArray(Charsets.UTF_8)

    private fun tag(payload: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret(), "HmacSHA256"))
        return mac.doFinal(payload).copyOf(7)
    }

    // ---- Base32 (Crockford) ------------------------------------------------------------------

    private fun encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    private fun decode(text: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in text) {
            val c = when (ch) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> ch
            }
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xFF)
                bits -= 8
            }
        }
        return out.toByteArray()
    }

    private fun normalize(code: String): String =
        code.uppercase().filter { it.isLetterOrDigit() }

    fun format(code: String): String = normalize(code).chunked(4).joinToString("-")

    // ---- админка: создать код ----------------------------------------------------------------

    /**
     * [slot] — номер человека 2..249: из него телефон берёт свой адрес в туннеле 10.77.0.slot,
     * чтобы люди не мешали друг другу (без ключей сервер различает их только по адресу).
     */
    fun generate(days: Int, nowMs: Long = System.currentTimeMillis(), slot: Int = 0): String {
        require(days in 1..3650) { "Срок от 1 до 3650 дней" }
        val day = ((nowMs - EPOCH_MS) / DAY_MS).toInt().coerceIn(0, 0xFFFF)
        val serial = (SecureRandom().nextInt(1 shl 16) shl 8) or (slot and 0xFF)
        val p = ByteArray(8)
        p[0] = 1
        p[1] = (day shr 8).toByte(); p[2] = day.toByte()
        p[3] = (days shr 8).toByte(); p[4] = days.toByte()
        p[5] = (serial shr 16).toByte(); p[6] = (serial shr 8).toByte(); p[7] = serial.toByte()
        return format(encode(p + tag(p)))
    }

    // ---- люди: проверить и применить ---------------------------------------------------------

    sealed class Result {
        data class Ok(val days: Int, val until: Long) : Result()
        data class Error(val message: String) : Result()
    }

    internal data class Parsed(val issuedDay: Int, val days: Int, val serial: Int)

    internal fun parse(code: String): Parsed? {
        val raw = normalize(code)
        if (raw.length != 24) return null
        val bytes = decode(raw) ?: return null
        if (bytes.size < 15) return null
        val p = bytes.copyOf(8)
        val t = bytes.copyOfRange(8, 15)
        if (!java.security.MessageDigest.isEqual(tag(p), t)) return null
        if (p[0].toInt() != 1) return null
        fun u(i: Int) = p[i].toInt() and 0xFF
        return Parsed(
            issuedDay = (u(1) shl 8) or u(2),
            days = (u(3) shl 8) or u(4),
            serial = (u(5) shl 16) or (u(6) shl 8) or u(7),
        )
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Время, которое нельзя откатить переводом часов назад. */
    fun now(context: Context): Long {
        val p = prefs(context)
        val wall = System.currentTimeMillis()
        val seen = p.getLong(K_MAX_SEEN, 0L)
        val now = maxOf(wall, seen)
        if (now > seen + 60_000L) p.edit().putLong(K_MAX_SEEN, now).apply()
        return now
    }

    fun refresh(context: Context) {
        val p = prefs(context)
        val now = now(context)
        val graceStart = p.getLong(K_GRACE_START, 0L)
        state.value = Status(
            activeUntil = p.getLong(K_UNTIL, 0L),
            graceUntil = if (graceStart > 0) graceStart + GRACE_MS else 0L,
            graceAvailable = graceStart == 0L || now - graceStart >= GRACE_EVERY_MS,
        )
    }

    fun activate(context: Context, code: String): Result {
        val parsed = parse(code) ?: return Result.Error("Код не подходит. Проверьте, что он введён полностью")
        val p = prefs(context)
        val now = now(context)
        val today = ((now - EPOCH_MS) / DAY_MS).toInt()
        if (today - parsed.issuedDay > CODE_SHELF_DAYS) return Result.Error("Код устарел. Попросите новый")
        val used = p.getStringSet(K_USED, emptySet()).orEmpty()
        if (parsed.serial.toString() in used) return Result.Error("Этот код уже был использован")
        val from = maxOf(now, p.getLong(K_UNTIL, 0L))
        val until = from + parsed.days * DAY_MS
        p.edit()
            .putLong(K_PREV_UNTIL, p.getLong(K_UNTIL, 0L))
            .putLong(K_UNTIL, until)
            .putInt(K_PENDING, parsed.serial)
            .apply {
                val slot = parsed.serial and 0xFF
                if (slot in SLOT_MIN..SLOT_MAX) putInt(K_SLOT, slot)
            }
            .putStringSet(K_USED, used + parsed.serial.toString())
            .apply()
        refresh(context)
        return Result.Ok(parsed.days, until)
    }

    /** Номер введённого кода, ещё не подтверждённого сервером, или null. */
    fun pendingSerial(context: Context): Int? =
        prefs(context).getInt(K_PENDING, -1).takeIf { it >= 0 }

    fun markConfirmed(context: Context, serial: Int) {
        val p = prefs(context)
        if (p.getInt(K_PENDING, -1) == serial) p.edit().remove(K_PENDING).apply()
    }

    /** Сервер сказал, что код уже на другом телефоне: срок от этого кода отменяется. */
    fun revoke(context: Context, serial: Int) {
        val p = prefs(context)
        if (p.getInt(K_PENDING, -1) != serial) return
        p.edit()
            .putLong(K_UNTIL, p.getLong(K_PREV_UNTIL, 0L))
            .remove(K_PENDING)
            .apply()
        refresh(context)
    }

    /** Можно ли сейчас включить туннель; при необходимости запускает 5 бесплатных минут. */
    fun allowStart(context: Context): Boolean {
        refresh(context)
        val now = now(context)
        val s = state.value
        if (s.active(now) || s.inGrace(now)) return true
        if (!s.graceAvailable) return false
        prefs(context).edit().putLong(K_GRACE_START, now).apply()
        refresh(context)
        return true
    }

    /** Туннель должен работать: есть код или идут бесплатные минуты. */
    fun mayRun(context: Context): Boolean {
        val now = now(context)
        refresh(context)
        val s = state.value
        return s.active(now) || s.inGrace(now)
    }
}
