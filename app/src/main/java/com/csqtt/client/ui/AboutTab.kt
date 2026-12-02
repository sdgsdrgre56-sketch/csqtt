// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Mayak: a simplified noncommercial build based on CSQTT (Copyright 2026 amurcanov).

package com.csqtt.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.csqtt.client.SettingsStore
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.material3.Button
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.csqtt.client.BuildConfig
import com.csqtt.client.AppReleaseInfo
import com.csqtt.client.MayakConfig
import com.csqtt.client.buildNumberOf
import com.csqtt.client.checkMayakUpdate
import com.csqtt.client.isMayakUpdate
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.csqtt.client.ui.components.CsqttScreen

private val RequiredNotices = listOf(
    "Required Notice: Copyright 2026 amurcanov.",
    "Required Notice: Commercial use of CSQTT requires a separate written license from the licensor.",
    "Required Notice: Redistributions and derivative works must retain attribution to the original CSQTT project and these notices.",
)

@Composable
internal fun AboutTab(settingsStore: SettingsStore? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showDnsDialog by remember { mutableStateOf(false) }
    if (showDnsDialog && settingsStore != null) {
        AdminDnsDialog(settingsStore = settingsStore, onDismiss = { showDnsDialog = false })
    }
    var showChannelDialog by remember { mutableStateOf(false) }
    if (showChannelDialog && settingsStore != null) {
        AdminChannelDialog(settingsStore = settingsStore, onDismiss = { showChannelDialog = false })
    }
    var showPeopleDialog by remember { mutableStateOf(false) }
    if (showPeopleDialog && settingsStore != null) {
        AdminPeopleDialog(settingsStore = settingsStore, onDismiss = { showPeopleDialog = false })
    }
    var showBackupDialog by remember { mutableStateOf(false) }
    if (showBackupDialog && settingsStore != null) {
        AdminBackupDialog(settingsStore = settingsStore, onDismiss = { showBackupDialog = false })
    }
    var showAddPersonDialog by remember { mutableStateOf(false) }
    if (showAddPersonDialog && settingsStore != null) {
        AdminAddPersonDialog(settingsStore = settingsStore, onDismiss = { showAddPersonDialog = false })
    }

    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var checkReport by remember { mutableStateOf<String?>(null) }
    var foundRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var installing by remember { mutableStateOf<AppReleaseInfo?>(null) }
    installing?.let { release ->
        MayakUpdateProgressDialog(release = release, onClose = { installing = null })
    }

    CsqttScreen {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .fillMaxWidth()
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppSectionCard(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = MayakConfig.APP_NAME,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Версия ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        if (checking) return@OutlinedButton
                        checking = true
                        checkReport = null
                        foundRelease = null
                        scope.launch {
                            val result = runCatching { checkMayakUpdate(alwaysAskYandex = true) }.getOrNull()
                            val release = result?.release
                            foundRelease = release?.takeIf { isMayakUpdate(it) }
                            com.csqtt.client.MayakUpdateState.offer(release, force = true)
                            checkReport = when {
                                result == null -> "Не получилось проверить."
                                foundRelease != null -> "Есть версия 1.0.${buildNumberOf(release!!.versionTag)}. (${result.report})"
                                release != null -> "Стоит последняя версия. (${result.report})"
                                else -> "Не нашёл обновлений. (${result.report})"
                            }
                            checking = false
                        }
                    },
                    enabled = !checking,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(if (checking) "Проверяю… (до 20 секунд)" else "Проверить обновления")
                }
                if (!MayakConfig.ADMIN) {
                    // Mayak: people can stop update notices; turned back on, what is new shows at once.
                    val updatesMuted by com.csqtt.client.MayakUpdateState.muted.collectAsState()
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Сообщать об обновлениях",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.Switch(
                            checked = !updatesMuted,
                            onCheckedChange = { on ->
                                com.csqtt.client.MayakUpdateState.setMuted(context, !on)
                                checkReport = when {
                                    !on -> "Обновления не будут мешать. Проверить можно кнопкой выше."
                                    com.csqtt.client.MayakUpdateState.hasWaiting() -> "Есть новая версия — что нового, смотри ниже."
                                    else -> null
                                }
                                // Turned on and nothing known yet: look for a new version right away.
                                if (on && !com.csqtt.client.MayakUpdateState.hasWaiting() && !checking) {
                                    checking = true
                                    scope.launch {
                                        val result = runCatching { checkMayakUpdate(alwaysAskYandex = true) }.getOrNull()
                                        val release = result?.release
                                        foundRelease = release?.takeIf { isMayakUpdate(it) }
                                        com.csqtt.client.MayakUpdateState.offer(release)
                                        checkReport = when {
                                            result == null -> "Не получилось проверить."
                                            foundRelease != null -> "Есть новая версия — что нового, смотри ниже."
                                            else -> "Стоит последняя версия."
                                        }
                                        checking = false
                                    }
                                }
                            },
                        )
                    }
                }
                checkReport?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // New version: what is new and "Обновить" (Wi-Fi only).
            MayakUpdateCard(onUpdate = { installing = it })

            if (MayakConfig.ADMIN) {
                AppSectionCard(
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Как получить ссылку Saby для подключения",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val steps = listOf(
                        "Откройте saby.ru (или приложение Saby Meet) и зарегистрируйтесь: телефон или e-mail, подтвердите кодом. Нужен бесплатный личный кабинет.",
                        "Зайдите в Saby Meet → «Встречи» и создайте видеовстречу (видеосовещание). Название любое, участников добавлять не нужно.",
                        "Откройте созданную встречу и скопируйте ссылку на неё. Она выглядит так: https://meet.saby.ru/meet/…-…-…?video=true&meeting=…",
                        "Вставьте ссылку в приложении: вкладка «Туннель» → поле комнаты. Одна строка — одна комната.",
                        "Откройте вкладку «Сервер», введите SSH-данные и придумайте логин и пароль панели. Установка запустит сервер в этой комнате и создаст ключ подключения.",
                        "Включите туннель. В журнале появится «Сервер найден, туннель … ✓».",
                    )
                    steps.forEachIndexed { i, s ->
                        Text(
                            text = "${i + 1}. $s",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Text(
                        text = "Названия кнопок в Saby могут немного отличаться. Нужна именно ссылка встречи с адресом meet.saby.ru. " +
                            "Встреча не должна быть удалена или закрыта, иначе ссылка перестанет работать. " +
                            "Вторая комната даёт больше скорости, но нагружает сервер: на слабом VPS оставьте одну.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (MayakConfig.ADMIN && settingsStore != null) {
                AppSectionCard(
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Управление сервером",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Адрес и доступ к панели берутся из вкладки «Деплой» каждого сервера.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showAddPersonDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Добавить человека", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Заводит человека на всех серверах сразу и показывает один QR-код.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showPeopleDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("Кто подключён", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Показывает людей на всех серверах, кто сейчас подключён и сколько дней осталось.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showChannelDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("Связь с людьми", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Объявления, новый сервер всем и рассылка списков серверов без новых ссылок.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "DNS меняется на сервере, выбранном на главном экране.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Button(
                        onClick = { showDnsDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("DNS сервера", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { showBackupDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("Резервная копия настроек", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "Все серверы, доступы и списки в одном файле с паролем — на случай потери телефона.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Call-tunnel test (DION / WB Stream): a separate screen that exists only in the admin edition.
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent().setClassName(context, "com.csqtt.client.wb.WbStreamActivity"),
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("Туннель через звонки (тест)", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "DION или WB Stream, отдельно от основного Маяка.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!MayakConfig.ADMIN) {
            AppSectionCard(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Как пользоваться",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "1. Скопируйте ссылку подключения, которую вам прислали.\n" +
                        "2. Откройте вкладку «Ссылка» и нажмите «Вставить ссылку из буфера».\n" +
                        "3. Вернитесь на первую вкладку и нажмите большую кнопку.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Во вкладке «Исключ.» можно выбрать приложения, которые будут работать мимо туннеля.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            }

            // Attribution required by the PolyForm Noncommercial license of the
            // original project. Kept compact, but it must stay readable.
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                val footerStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp)
                val footerColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                Text(
                    text = "На основе ${MayakConfig.UPSTREAM_NAME} · ${MayakConfig.UPSTREAM_URL} · " +
                        "PolyForm Noncommercial 1.0.0 · ${MayakConfig.LICENSE_URL}",
                    style = footerStyle,
                    color = footerColor,
                )
                RequiredNotices.forEach { notice ->
                    Text(text = notice, style = footerStyle, color = footerColor)
                }
            }
        }
    }
}
