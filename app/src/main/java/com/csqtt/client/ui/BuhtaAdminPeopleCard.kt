// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Маяк Админ: коды активации и список серверов для «Маяка людям».

package com.csqtt.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.csqtt.client.BuhtaActivation
import com.csqtt.client.MayakSyncAdmin
import com.csqtt.client.SettingsStore

import kotlinx.coroutines.launch

private fun copy(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
internal fun BuhtaAdminPeopleCard(settingsStore: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var days by remember { mutableStateOf("30") }
    var code by remember { mutableStateOf("") }
    var sendReport by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var limitsOpen by remember { mutableStateOf(false) }
    var limitsLoading by remember { mutableStateOf(false) }
    var limitRows by remember { mutableStateOf(listOf<LimitRow>()) }
    var updateLines by remember { mutableStateOf(listOf<String>()) }

    AppSectionCard(
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Люди: коды и серверы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Код на нужное число дней: человек вводит его на главном экране. Один код — один телефон " +
                "(сервер запомнит первый телефон).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = days,
                onValueChange = { v -> days = v.filter(Char::isDigit).take(4) },
                label = { Text("Дней") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(110.dp),
            )
            Button(
                enabled = (days.toIntOrNull() ?: 0) in 1..3650,
                onClick = {
                    code = BuhtaActivation.generate(days.toInt(), slot = BuhtaActivation.nextSlot(context))
                    copy(context, "Код активации", code)
                },
            ) { Text("Создать код", fontWeight = FontWeight.Bold) }
        }
        if (code.isNotEmpty()) {
            SelectionContainer {
                Text(code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            }
            Text("Скопирован. Срок: ${days} дн. с момента ввода", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Код для Маяка: $code")
                    }
                    context.startActivity(Intent.createChooser(send, "Отправить код").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Отправить код") }
        }
        Text(
            "Серверы людям: первые 15 серверов, у которых заданы адрес и комната Saby (вкладка «Туннель»).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            enabled = !sending,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                sending = true
                com.csqtt.client.MayakSyncAdmin.lastAutoReport.value = null
                scope.launch {
                    sendReport = try {
                        val (links, report) = MayakSyncAdmin.publishBuhtaServers(context, settingsStore)
                        copy(context, "Серверы Маяка", links)
                        report
                    } catch (e: Exception) {
                        "Не отправлено: ${e.message}"
                    }
                    sending = false
                }
            },
        ) { Text(if (sending) "Отправляю…" else "Отправить серверы людям", fontWeight = FontWeight.Bold) }
        val autoReport by com.csqtt.client.MayakSyncAdmin.lastAutoReport.collectAsState()
        (autoReport?.let { "Автоотправка: $it" } ?: sendReport)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        Text(
            "Обновить все серверы: по очереди ставит последнюю версию сервера Бухты на каждый " +
                "сохранённый сервер. Комнаты, клиенты и пароли не меняются.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            enabled = !updating,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                updating = true
                updateLines = emptyList()
                scope.launch {
                    for (profile in 0 until com.csqtt.client.MayakConfig.ADMIN_SERVERS) {
                        val s = settingsStore.deploySnapshotFor(profile)
                        if (s.ip.isBlank() || s.sshLogin.isBlank()) continue
                        if (s.sshPassword.isBlank() && s.sshPrivateKey.isBlank()) {
                            updateLines = updateLines + "Сервер ${profile + 1} (${s.ip}): нет пароля SSH — пропущен"
                            continue
                        }
                        updateLines = updateLines + "Сервер ${profile + 1} (${s.ip}): обновляю…"
                        val (ok, msg) = com.csqtt.client.ui.performUpdateServer(
                            context,
                            s.ip, s.sshLogin, s.sshPassword, s.sshPort.toIntOrNull() ?: 22,
                            privateKey = if (s.sshKeysMode) s.sshPrivateKey else "",
                            keyPassphrase = if (s.sshKeysMode) s.sshKeyPassphrase else "",
                        )
                        updateLines = updateLines.dropLast(1) +
                            "Сервер ${profile + 1} (${s.ip}): ${if (ok) "✓ " else "✗ "}$msg"
                    }
                    if (updateLines.isEmpty()) updateLines = listOf("Нет сохранённых серверов с SSH")
                    updating = false
                }
            },
        ) { Text(if (updating) "Обновляю серверы…" else "Обновить все серверы", fontWeight = FontWeight.Bold) }
        updateLines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }

        // «Скорость людям»: свой предел на каждого человека на каждом сервере (ставится по SSH).
        Text(
            "Скорость людям: предел на каждого человека, отдельно для каждого сервера. " +
                "Меньше — меньше чужого трафика и расхода батареи у соседей по комнате. Людям ничего делать не нужно.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            enabled = !limitsLoading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                limitsOpen = true
                limitsLoading = true
                limitRows = emptyList()
                scope.launch {
                    val rows = mutableListOf<LimitRow>()
                    for (profile in 0 until com.csqtt.client.MayakConfig.ADMIN_SERVERS) {
                        val s = settingsStore.deploySnapshotFor(profile)
                        if (s.ip.isBlank() || s.sshLogin.isBlank()) continue
                        if (s.sshPassword.isBlank() && s.sshPrivateKey.isBlank()) continue
                        rows += LimitRow(profile, s.ip, status = "проверяю…")
                        limitRows = rows.toList()
                        val res = performPeopleLimit(
                            context, s.ip, s.sshLogin, s.sshPassword, s.sshPort.toIntOrNull() ?: 22,
                            privateKey = if (s.sshKeysMode) s.sshPrivateKey else "",
                            keyPassphrase = if (s.sshKeysMode) s.sshKeyPassphrase else "",
                        )
                        res.getOrNull()?.let { settingsStore.savePeopleLimit(profile, it) }
                        rows[rows.lastIndex] = rows.last().copy(
                            current = res.getOrNull(),
                            status = res.exceptionOrNull()?.let { "✗ ${it.message}" } ?: "",
                        )
                        limitRows = rows.toList()
                    }
                    if (rows.isEmpty()) limitRows = listOf(LimitRow(-1, "", status = "Нет сохранённых серверов с SSH"))
                    else com.csqtt.client.MayakSyncAdmin.autoPublishBuhtaServers(context, settingsStore)
                    limitsLoading = false
                }
            },
        ) { Text(if (limitsLoading) "Проверяю серверы…" else "Скорость людям по серверам", fontWeight = FontWeight.Bold) }
        if (limitsOpen) {
            limitRows.forEach { row ->
                if (row.profile < 0) {
                    Text(row.status, style = MaterialTheme.typography.bodySmall)
                    return@forEach
                }
                Text(
                    "Сервер ${row.profile + 1} (${row.ip}): " + when {
                        row.status.isNotEmpty() -> row.status
                        row.current == null -> "—"
                        row.current == 0 -> "максимум"
                        else -> "${row.current} Мбит/с"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (row.current != null || row.status.startsWith("✗") || row.status.startsWith("ставлю")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(3, 5, 7, 10, 0).forEach { v ->
                            androidx.compose.material3.FilterChip(
                                selected = row.current == v,
                                enabled = !row.status.startsWith("ставлю"),
                                onClick = {
                                    limitRows = limitRows.map { if (it.profile == row.profile) it.copy(status = "ставлю…") else it }
                                    scope.launch {
                                        val s = settingsStore.deploySnapshotFor(row.profile)
                                        val res = performPeopleLimit(
                                            context, s.ip, s.sshLogin, s.sshPassword, s.sshPort.toIntOrNull() ?: 22,
                                            privateKey = if (s.sshKeysMode) s.sshPrivateKey else "",
                                            keyPassphrase = if (s.sshKeysMode) s.sshKeyPassphrase else "",
                                            mbps = v,
                                        )
                                        res.getOrNull()?.let {
                                            settingsStore.savePeopleLimit(row.profile, it)
                                            com.csqtt.client.MayakSyncAdmin.autoPublishBuhtaServers(context, settingsStore)
                                        }
                                        limitRows = limitRows.map {
                                            if (it.profile != row.profile) it else it.copy(
                                                current = res.getOrNull() ?: it.current,
                                                status = res.exceptionOrNull()?.let { e -> "✗ ${e.message}" } ?: "",
                                            )
                                        }
                                    }
                                },
                                label = { Text(if (v == 0) "Макс" else "$v") },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Строка «Скорость людям»: сервер и его предел (Мбит/с, 0 — максимум, null — неизвестно). */
private data class LimitRow(val profile: Int, val ip: String, val current: Int? = null, val status: String = "")
