// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Маяк людям: срок доступа и ввод кода активации на главном экране.

package com.csqtt.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.csqtt.client.BuhtaActivation
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BuhtaActivationCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val status by BuhtaActivation.status.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            BuhtaActivation.refresh(context)
            now = BuhtaActivation.now(context)
            delay(5_000)
        }
    }
    var editing by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }

    val active = status.active(now)
    val daysLeft = if (active) ((status.activeUntil - now + 86_399_999L) / 86_400_000L).toInt() else 0
    val showInput = !active || editing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            active -> Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Доступ до " + SimpleDateFormat("d MMMM", Locale("ru")).format(Date(status.activeUntil)),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "$daysLeft " + daysWordRu(daysLeft),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (daysLeft <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (!showInput) {
                    TextButton(onClick = { editing = true }) {
                        Text("Ввести код", fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFFFD166))
                    }
                }
            }
            status.inGrace(now) -> Text(
                text = "Пробный доступ: ещё " + ((status.graceUntil - now) / 60_000L + 1) +
                    " мин. Введите код, который вам прислали",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            else -> Text(
                text = if (status.activeUntil > 0L) "Срок доступа закончился. Введите новый код" else
                    "Нужен код активации. Без кода Маяк работает 5 минут",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (showInput) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(40); message = null },
                singleLine = true,
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX-XXXX-XXXX") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = code.isNotBlank(),
                    onClick = {
                        when (val r = BuhtaActivation.activate(context, code)) {
                            is BuhtaActivation.Result.Ok -> {
                                message = "Код принят: +${r.days} дн."
                                error = false
                                code = ""
                                editing = false
                            }
                            is BuhtaActivation.Result.Error -> {
                                message = r.message
                                error = true
                            }
                        }
                    },
                ) { Text("Активировать", fontWeight = FontWeight.Bold) }
                if (active) {
                    TextButton(onClick = { editing = false; code = "" }) { Text("Отмена") }
                }
            }
        }
        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun daysWordRu(n: Int): String = when {
    n % 100 in 11..14 -> "дней"
    n % 10 == 1 -> "день"
    n % 10 in 2..4 -> "дня"
    else -> "дней"
}
