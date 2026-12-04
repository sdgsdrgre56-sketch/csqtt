package com.csqtt.client.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.csqtt.client.BuhtaRoom
import com.csqtt.client.SettingsStore
import com.csqtt.client.ui.components.CsqttScreen
import kotlinx.coroutines.delay

/** Бухта: вместо хэшей ВК — ссылка на комнату Saby Meet или ключ buhta:// из панели сервера. */
@Composable
internal fun BuhtaSettingsTab(settingsStore: SettingsStore) {
    val saved by settingsStore.vkHashes.collectAsStateWithLifecycle(initialValue = "")
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var edited by remember { mutableStateOf(false) }
    var takenBy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(saved) { if (!edited) text = saved }
    LaunchedEffect(text, edited) {
        if (!edited) return@LaunchedEffect
        delay(450)
        takenBy = settingsStore.roomTakenBy(text)
        if (takenBy != null) return@LaunchedEffect // одинаковую комнату не сохраняем
        settingsStore.saveParticipantTunnelSettings(text.trim(), 1)
        com.csqtt.client.MayakSyncAdmin.autoPublishBuhtaServers(ctx, settingsStore)
    }
    val parsedCount = BuhtaRoom.parseAll(text).size
    var dns by remember { mutableStateOf(BuhtaRoom.dns(ctx)) }
    CsqttScreen(title = "Туннель", subtitle = "Комната вместо хэшей") {
        Column2(text, parsedCount, takenBy, { text = it; edited = true })
        Spacer(Modifier.height(12.dp))
        val opts = BuhtaRoom.DNS_OPTIONS.let { o -> if (o.any { it.first == dns }) o else o + (dns to dns) }
        CompactDropdownSetting(
            title = "DNS",
            selectedKey = dns,
            options = opts,
            enabled = true,
            onSelected = { v ->
                dns = v
                BuhtaRoom.setDns(ctx, v)
                android.widget.Toast.makeText(ctx, "DNS сохранён — переподключите туннель", android.widget.Toast.LENGTH_SHORT).show()
            },
        )
        Spacer(Modifier.height(12.dp))
        var video by remember { mutableStateOf(BuhtaRoom.videoLane(ctx)) }
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("Видеополоса (эксперимент)", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Часть трафика идёт через видео звонка. Нужен обновлённый сервер. Если мост видео не пропускает — всё само остаётся на аудио.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = video,
                onCheckedChange = { on ->
                    video = on
                    BuhtaRoom.setVideoLane(ctx, on)
                    android.widget.Toast.makeText(ctx, "Сохранено — переподключите туннель", android.widget.Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

@Composable
private fun Column2(text: String, parsedCount: Int, takenBy: String?, onChange: (String) -> Unit) {
    val ok = parsedCount > 0
    androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Ссылки на комнаты Saby (по одной в строке) или ключ buhta://") },
            isError = (text.isNotBlank() && !ok) || takenBy != null,
            minLines = 3,
            supportingText = {
                Text(
                    when {
                        takenBy != null -> "Эта комната уже стоит у: $takenBy. Одна комната — один сервер: создайте в Saby новую встречу. Не сохранено."
                        text.isBlank() -> "Вставьте ссылку на комнату Saby Meet. Несколько ссылок (по одной в строке) — это потоки, их скорость складывается."
                        parsedCount > 1 -> "Комнат распознано: $parsedCount ✓ (потоки)"
                        ok -> if (text.trim().startsWith("buhta://")) "Ключ распознан ✓" else "Комната распознана ✓ (без ключа)"
                        else -> "Не похоже на ссылку комнаты или ключ"
                    }
                )
            },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Сервер и ключ создаются во вкладке «Сервер»: введите SSH-данные, придумайте логин и пароль панели, затем вставьте ссылку на комнату.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
