package com.csqtt.client

import com.csqtt.client.ui.utils.parseCsqttLink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuhtaPeopleTest {
    @Test
    fun codeRoundTrip() {
        for (days in listOf(1, 7, 30, 365, 3650)) {
            val code = BuhtaActivation.generate(days)
            assertEquals(29, code.length) // 24 знака + 5 дефисов
            val p = BuhtaActivation.parse(code)
            assertNotNull(code, p)
            assertEquals(days, p!!.days)
            // без дефисов, строчными и с пробелами — тоже принимается
            assertEquals(days, BuhtaActivation.parse(" " + code.lowercase().replace("-", " ") + " ")!!.days)
        }
    }

    @Test
    fun slotTravelsInCode() {
        for (slot in listOf(2, 37, 249)) {
            val p = BuhtaActivation.parse(BuhtaActivation.generate(30, slot = slot))!!
            assertEquals(slot, p.serial and 0xFF)
        }
    }

    @Test
    fun tamperedCodeRejected() {
        val code = BuhtaActivation.generate(30)
        val raw = code.replace("-", "")
        for (i in raw.indices) {
            val c = raw[i]
            val other = if (c == 'A') 'B' else 'A'
            val bad = raw.substring(0, i) + other + raw.substring(i + 1)
            if (bad != raw) assertNull("позиция $i", BuhtaActivation.parse(bad))
        }
        assertNull(BuhtaActivation.parse("1234"))
        assertNull(BuhtaActivation.parse(""))
    }

    @Test
    fun differentCodesEachTime() {
        val codes = (1..50).map { BuhtaActivation.generate(30) }.toSet()
        assertTrue(codes.size >= 49)
    }

    @Test
    fun linkWithRooms() {
        val link = com.csqtt.client.PanelApi.buildLink(
            host = "93.123.84.180", peerPort = 1, password = "buhta", note = "без рекламы", country = "DE",
            rooms = listOf("01a1a7f6-2bd2-7d7f-b921-15125aebf1c1", "68608f27-3fac-4962-80c5-0c877a208104"),
        )
        val parsed = parseCsqttLink(link)!!
        assertEquals("93.123.84.180", parsed.host)
        assertEquals(2, parsed.rooms.size)
        assertEquals("01a1a7f6-2bd2-7d7f-b921-15125aebf1c1", parsed.rooms[0])
        assertEquals("без рекламы", parsed.note)
        assertEquals("DE", parsed.country)
        // старая ссылка без комнат
        assertTrue(parseCsqttLink("csqtt://connect?v=2&host=1.2.3.4&peer=443&password=x")!!.rooms.isEmpty())
    }

    @Test
    fun defaultServersHaveOwnRooms() {
        val p = BuhtaPeople.DEFAULT_LINKS.map { parseCsqttLink(it)!! }
        assertEquals(listOf("194.87.30.212", "45.80.231.185"), p.map { it.host })
        assertEquals(listOf("01a1a7f6-2bd2-7d7f-b921-15125aebf1c1"), p[0].rooms)
        assertEquals(listOf("68608f27-3fac-4962-80c5-0c877a208104"), p[1].rooms)
    }

    private fun ipChecksumOk(p: ByteArray): Boolean {
        var sum = 0
        for (i in 0 until 20 step 2) sum += ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum == 0xFFFF
    }

    @Test
    fun activationPacket() {
        val src = byteArrayOf(10, 77, 0, 2)
        val pkt = BuhtaActPacket.build(src, "BACT1 5 abc".toByteArray())
        assertEquals(0x45, pkt[0].toInt())
        assertEquals(17, pkt[9].toInt())
        assertTrue(ipChecksumOk(pkt))
        assertArrayEquals(src, pkt.copyOfRange(12, 16))
        assertArrayEquals(byteArrayOf(10, 77, 0, 1), pkt.copyOfRange(16, 20))
        assertEquals(pkt.size, ((pkt[2].toInt() and 0xFF) shl 8) or (pkt[3].toInt() and 0xFF))
        // наш исходящий пакет не принимается за ответ
        assertFalse(BuhtaActPacket.consume(pkt, pkt.size))
        // ответ сервера: меняем местами адреса и порты
        val reply = BuhtaActPacket.build(byteArrayOf(10, 77, 0, 1), "OK 5".toByteArray())
        System.arraycopy(byteArrayOf(10, 77, 0, 1), 0, reply, 12, 4)
        System.arraycopy(src, 0, reply, 16, 4)
        val sp = byteArrayOf(reply[22], reply[23]); val dp = byteArrayOf(reply[20], reply[21])
        reply[20] = sp[0]; reply[21] = sp[1]; reply[22] = dp[0]; reply[23] = dp[1]
        assertTrue(BuhtaActPacket.consume(reply, reply.size))
        // обычный трафик не трогается
        val other = reply.copyOf(); other[21] = 53
        assertFalse(BuhtaActPacket.consume(other, other.size))
    }
}
