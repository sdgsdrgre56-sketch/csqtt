// SPDX-FileCopyrightText: 2026 amurcanov
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.csqtt.client

import kotlinx.coroutines.flow.first

data class ConnectionSource(
    val peer: String,
    val password: String,
    val hashes: String,
    val hashesFromLink: Boolean,
)

suspend fun resolveConnectionSource(store: SettingsStore): ConnectionSource? {
    // Бухта: сервер находится через комнату Saby (или ключ buhta://), адрес и пароль не нужны.
    // Маяк людям: комнаты выбранного сервера из списка, который прислала админка.
    val room = if (MayakConfig.SIMPLE_UI) {
        com.csqtt.client.ui.utils.parseCsqttLink(store.csqttLink.first())?.rooms.orEmpty().joinToString("\n")
    } else {
        store.vkHashes.first().trim()
    }
    if (BuhtaRoom.parseAll(room).isEmpty()) return null
    return ConnectionSource(
        peer = store.peer.first().ifBlank { "buhta" },
        password = "buhta",
        hashes = room,
        hashesFromLink = false,
    )
}
