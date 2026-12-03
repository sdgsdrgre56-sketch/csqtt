// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Маяк людям на Бухте: общий список серверов от админки и привязка кода активации к телефону.

package com.csqtt.client

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.util.Log
import com.csqtt.client.ui.utils.parseCsqttLink
import kotlinx.coroutines.flow.first
import java.security.MessageDigest

internal object BuhtaPeople {
    private const val LOG_TAG = "Buhta"

    /** Файл со списком серверов в репозитории синхронизации и на Яндекс Диске. */
    const val LIST_PATH = "b/servers.txt"
    const val LIST_YANDEX = "buhta-servers.txt"
    const val MAX_SERVERS = 15

    /**
     * Серверы по умолчанию, пока админка не прислала список: у каждого своя комната Saby.
     */
    val DEFAULT_LINKS: List<String> = listOf(
        PanelApi.buildLink(
            host = "194.87.30.212",
            peerPort = 1,
            password = "buhta",
            rooms = listOf("01a1a7f6-2bd2-7d7f-b921-15125aebf1c1"),
        ),
        PanelApi.buildLink(
            host = "45.80.231.185",
            peerPort = 1,
            password = "buhta",
            rooms = listOf("68608f27-3fac-4962-80c5-0c877a208104"),
        ),
    )

    /** Ключ шифрования списка: из общего секрета сборки, людям знать ничего не нужно. */
    fun listPassword(): String = "buhta-servers:v1:" + BuildConfig.BUHTA_ACT_SECRET

    /** При первом запуске у человека сразу есть сервер, без ссылки. */
    suspend fun seedDefaults(store: SettingsStore) {
        if (!MayakConfig.SIMPLE_UI) return
        val links = store.csqttLinks.first()
        if (links.none { parseCsqttLink(it)?.rooms?.isNotEmpty() == true }) {
            store.saveCsqttLinks(DEFAULT_LINKS)
        }
    }

    /** Применяет присланный админкой список; true — список сменился. */
    suspend fun applyList(context: Context, store: SettingsStore, text: String): Boolean {
        val list = MayakSync.decrypt(text, listPassword())?.let(MayakSync::decodeList) ?: return false
        val prefs = context.getSharedPreferences("buhta_people", Context.MODE_PRIVATE)
        if (list.updated <= prefs.getLong("list_updated", 0L)) return false
        val fresh = list.links
            .filter { parseCsqttLink(it)?.rooms?.isNotEmpty() == true }
            .take(MAX_SERVERS)
        if (fresh.isEmpty()) return false
        store.replaceCsqttLinksKeepingServer(fresh)
        prefs.edit().putLong("list_updated", list.updated).apply()
        Log.i(LOG_TAG, "Список серверов обновлён: ${fresh.size}")
        return true
    }

    // ---- код активации: один код — один телефон ------------------------------------------------

    @SuppressLint("HardwareIds")
    fun deviceId(context: Context): String {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        val digest = MessageDigest.getInstance("SHA-256").digest("buhta-device:$raw".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * После подключения сообщает серверу номер кода (через туннель, см. BuhtaActPacket). Сервер
     * запоминает телефон и отказывает другим. Старый сервер не отвечает — тогда код работает как есть.
     * Возвращает false, только если сервер сказал, что код уже занят другим телефоном.
     */
    suspend fun confirmOnServer(context: Context, tunnelIp: String): Boolean {
        val serial = BuhtaActivation.pendingSerial(context) ?: return true
        val ip = runCatching { java.net.InetAddress.getByName(tunnelIp).address }.getOrNull()
            ?.takeIf { it.size == 4 } ?: return true
        repeat(3) {
            val reply = BuhtaActPacket.ask(ip, "BACT1 $serial ${deviceId(context)}") ?: return@repeat
            when {
                reply == "OK $serial" -> {
                    BuhtaActivation.markConfirmed(context, serial)
                    return true
                }
                reply == "USED $serial" -> {
                    BuhtaActivation.revoke(context, serial)
                    return false
                }
            }
        }
        return true
    }
}
