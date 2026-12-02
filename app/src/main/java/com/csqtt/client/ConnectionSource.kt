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
    val room = store.vkHashes.first().trim()
    if (BuhtaRoom.parse(room) == null) return null
    return ConnectionSource(
        peer = store.peer.first().ifBlank { "buhta" },
        password = "buhta",
        hashes = room,
        hashesFromLink = false,
    )
}
