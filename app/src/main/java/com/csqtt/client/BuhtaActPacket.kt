// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Бухта: служебный UDP-пакет «код активации» к серверу 10.77.0.1:8789 прямо через туннель.

package com.csqtt.client

import kotlinx.coroutines.CompletableDeferred

/**
 * Приложение само в VPN не ходит (оно исключено, чтобы движок не зациклился), поэтому пакет к
 * серверу собирается вручную и подмешивается в поток TUN → движок, а ответ сервера вынимается
 * из встречного потока до записи в TUN.
 */
internal object BuhtaActPacket {
    const val SERVER_PORT = 8789
    private const val LOCAL_PORT = 48789
    private val SERVER_IP = byteArrayOf(10, 77, 0, 1)

    /** Ставит насос TUN (TunVpnService): отправляет готовый IP-пакет в движок. */
    @Volatile var injector: ((ByteArray) -> Unit)? = null

    @Volatile private var waiting: CompletableDeferred<String>? = null

    fun build(srcIp: ByteArray, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[8] = 64 // TTL
        p[9] = 17 // UDP
        System.arraycopy(srcIp, 0, p, 12, 4)
        System.arraycopy(SERVER_IP, 0, p, 16, 4)
        var sum = 0
        for (i in 0 until 20 step 2) sum += ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        val cs = sum.inv() and 0xFFFF
        p[10] = (cs shr 8).toByte(); p[11] = cs.toByte()
        p[20] = (LOCAL_PORT shr 8).toByte(); p[21] = LOCAL_PORT.toByte()
        p[22] = (SERVER_PORT shr 8).toByte(); p[23] = SERVER_PORT.toByte()
        val ulen = 8 + payload.size
        p[24] = (ulen shr 8).toByte(); p[25] = ulen.toByte()
        // контрольная сумма UDP = 0 (для IPv4 допустимо)
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    /** Вызывается насосом для каждого пакета от сервера; true — это наш ответ, в TUN не пишем. */
    fun consume(buf: ByteArray, len: Int): Boolean {
        if (len < 28 || buf[9].toInt() != 17 || (buf[0].toInt() and 0xF0) != 0x40) return false
        if (buf[12] != SERVER_IP[0] || buf[13] != SERVER_IP[1] || buf[14] != SERVER_IP[2] || buf[15] != SERVER_IP[3]) return false
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (len < ihl + 8) return false
        val sport = ((buf[ihl].toInt() and 0xFF) shl 8) or (buf[ihl + 1].toInt() and 0xFF)
        val dport = ((buf[ihl + 2].toInt() and 0xFF) shl 8) or (buf[ihl + 3].toInt() and 0xFF)
        if (sport != SERVER_PORT || dport != LOCAL_PORT) return false
        waiting?.complete(String(buf, ihl + 8, len - ihl - 8, Charsets.UTF_8))
        return true
    }

    /** Отправляет запрос и ждёт ответ; null — сервер не ответил (старый сервер или нет связи). */
    suspend fun ask(srcIp: ByteArray, text: String, timeoutMs: Long = 6_000): String? {
        val send = injector ?: return null
        val d = CompletableDeferred<String>()
        waiting = d
        return try {
            send(build(srcIp, text.toByteArray(Charsets.UTF_8)))
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { d.await() }
        } finally {
            if (waiting === d) waiting = null
        }
    }
}
