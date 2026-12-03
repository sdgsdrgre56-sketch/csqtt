// SPDX-FileCopyrightText: 2026 amurcanov
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.csqtt.client.ui

import android.content.Intent
import android.net.VpnService
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.csqtt.client.ConnectionSource
import com.csqtt.client.ConnectionStartBlocker
import com.csqtt.client.ConnectionStartPolicy
import com.csqtt.client.CsqttConstants
import com.csqtt.client.MayakConfig
import com.csqtt.client.MayakLinks
import androidx.compose.ui.draw.alpha
import com.csqtt.client.ui.components.CsqttSegmentedControl
import com.csqtt.client.WorkerCountPolicy
import kotlinx.coroutines.flow.map
import com.csqtt.client.R
import com.csqtt.client.SettingsStore
import com.csqtt.client.StoredSecretState
import com.csqtt.client.TunnelAuthSnapshot
import com.csqtt.client.TunnelManager
import com.csqtt.client.TunnelService
import com.csqtt.client.VkHashValidationCodec
import com.csqtt.client.newTunnelSessionId
import com.csqtt.client.resolveConnectionSource
import com.csqtt.client.showRaisedToast
import com.csqtt.client.ui.components.CsqttScreen
import com.csqtt.client.ui.design.CsqttShapes
import com.csqtt.client.ui.utils.parseCsqttLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun ConnectionTab(
    settingsStore: SettingsStore,
    tunnelAuthSettings: TunnelAuthSnapshot,
    onInvalidConfiguration: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val connectionPassword = tunnelAuthSettings.connectionPassword
    val tunnelRunning by TunnelManager.running.collectAsStateWithLifecycle()
    val tunnelStarting by TunnelManager.starting.collectAsStateWithLifecycle()
    val tunnelStopping by TunnelManager.stopping.collectAsStateWithLifecycle()
    val autoPausedForWifi by TunnelManager.autoPausedForWifi.collectAsStateWithLifecycle()
    val cooldownActive by TunnelManager.cooldownActive.collectAsStateWithLifecycle()

    val csqttLinkMode by settingsStore.csqttLinkMode.collectAsStateWithLifecycle(initialValue = false)
    val csqttLink by settingsStore.csqttLink.collectAsStateWithLifecycle(initialValue = "")
    val loadedCsqttLink by remember(settingsStore) { settingsStore.csqttLink.map<String, String?> { it } }
        .collectAsStateWithLifecycle(initialValue = null)
    val storedLinks by settingsStore.csqttLinks.collectAsStateWithLifecycle(initialValue = emptyList())
    val storedLinkIndex by settingsStore.csqttLinkIndex.collectAsStateWithLifecycle(initialValue = 0)
    val peer by settingsStore.peer.collectAsStateWithLifecycle(initialValue = "")
    val vkHashes by settingsStore.vkHashes.collectAsStateWithLifecycle(initialValue = "")
    val vkHashCheckResultsJson by settingsStore.vkHashCheckResults.collectAsStateWithLifecycle(initialValue = "{}")
    val workersPerHash by settingsStore.workersPerHash.collectAsStateWithLifecycle(initialValue = 18)
    val sni by settingsStore.sni.collectAsStateWithLifecycle(initialValue = "")
    val obfsMode by settingsStore.obfsMode.collectAsStateWithLifecycle(initialValue = CsqttConstants.Tunnel.DEFAULT_OBFS_MODE)
    val turnTransport by settingsStore.turnTransport.collectAsStateWithLifecycle(initialValue = CsqttConstants.Tunnel.DEFAULT_TURN_TRANSPORT)
    val manualPortsEnabled by settingsStore.manualPortsEnabled.collectAsStateWithLifecycle(initialValue = false)
    val serverPeerPort by settingsStore.serverPeerPort.collectAsStateWithLifecycle(
        initialValue = CsqttConstants.Network.DEFAULT_SERVER_PEER_PORT,
    )
    val vkAuthMode by settingsStore.vkAuthMode.collectAsStateWithLifecycle(initialValue = CsqttConstants.VkAuth.MODE_CALLS)
    val captchaMode by settingsStore.captchaMode.collectAsStateWithLifecycle(initialValue = "auto")
    val captchaSolveMethod by settingsStore.captchaSolveMethod.collectAsStateWithLifecycle(initialValue = "auto")
    val activeFingerprint by settingsStore.selectedFingerprint.collectAsStateWithLifecycle(initialValue = CsqttConstants.Tunnel.DEFAULT_FINGERPRINT)
    val activeClientIds by settingsStore.activeClientIds.collectAsStateWithLifecycle(initialValue = CsqttConstants.Tunnel.DEFAULT_CLIENT_IDS)
    val savedHashMode by settingsStore.vkHashMode.collectAsStateWithLifecycle(initialValue = SettingsStore.cachedVkHashMode)
    val savedVkAccessToken by settingsStore.vkAccessToken.collectAsStateWithLifecycle(initialValue = SettingsStore.cachedVkAccessToken)

    var pendingStartAfterVpnPermission by remember { mutableStateOf(false) }

    val parsedLink = remember(csqttLink) { parseCsqttLink(csqttLink) }
    val linkHashes = parsedLink?.hashes.orEmpty()
    val manualHashes = remember(vkHashes, vkHashCheckResultsJson) {
        VkHashValidationCodec.active(
            vkHashes.split(Regex("[,\\s\\n]+")),
            VkHashValidationCodec.decode(vkHashCheckResultsJson),
        )
    }
    val accountAutoJsMode = vkAuthMode == CsqttConstants.VkAuth.MODE_AUTO_JS
    val hashSettingsLoaded = savedHashMode != null && savedVkAccessToken != null
    val autoHashMode = accountAutoJsMode || (
        savedHashMode != null && savedHashMode != CsqttConstants.VkAutoHash.MODE_MANUAL
    )
    val vkTokenActive = savedVkAccessToken?.isNotBlank() == true
    // Бухта: «хэш» — это комната Saby или ключ buhta://.
    // Маяк людям: комнаты выбранного сервера из списка админки.
    val roomSource = if (MayakConfig.SIMPLE_UI) parsedLink?.rooms.orEmpty().joinToString("\n") else vkHashes
    val roomReady = com.csqtt.client.BuhtaRoom.parseAll(roomSource).isNotEmpty()
    val hashesReady = roomReady
    val peerPortValid = !manualPortsEnabled || serverPeerPort in 1..65535
    val startBlocker = ConnectionStartPolicy.blocker(
        linkMode = csqttLinkMode,
        linkValid = parsedLink != null,
        peerValid = true,
        peerPortValid = peerPortValid,
        connectionPasswordSet = true,
        connectionPasswordReadable = tunnelAuthSettings.connectionPasswordState != StoredSecretState.Unreadable,
        hashesReady = hashesReady,
    )
    val isValid = startBlocker == null
    // What is wrong with the VK hash in words a person can act on; null when it is fine.
    val hashNotice: String? = when {
        MayakConfig.SIMPLE_UI && roomReady -> null
        MayakConfig.SIMPLE_UI -> "У этого сервера нет комнат. Выберите другой сервер или дождитесь обновления списка"
        !hashSettingsLoaded -> null
        roomReady -> null
        vkHashes.isNotBlank() -> "Не похоже на ссылку комнаты Saby или ключ buhta://"
        else -> "Нужна ссылка на комнату Saby или ключ. Добавьте её на вкладке «Туннель»"
    }
    val roomTargets = com.csqtt.client.BuhtaRoom.parseAll(roomSource)
    val hashStatus = if (roomTargets.isEmpty()) "Нет" else roomTargets.size.toString()
    val encryptionStatus = if (roomTargets.any { it.key.isNotEmpty() }) "Ключ" else "Без ключа"

    fun startIntent(source: ConnectionSource, generationId: Long, salt: String, workersOverride: Int? = null): Intent =
        Intent(context, TunnelService::class.java).apply {
            action = "START"
            putExtra("peer", source.peer)
            putExtra("vk_hashes", source.hashes)
            putExtra("vk_hashes_from_link", source.hashesFromLink)
            putExtra("secondary_vk_hash", "")
            putExtra(
                "workers_per_hash",
                workersOverride
                    ?: if (MayakConfig.SIMPLE_UI) workersPerHash.coerceAtMost(MayakConfig.MAX_WORKERS) else workersPerHash,
            )
            putExtra("port", 0)
            putExtra("sni", sni)
            putExtra("connection_password", source.password)
            putExtra("vk_auth_mode", vkAuthMode)
            putExtra("captcha_mode", captchaMode)
            putExtra("captcha_solve_method", captchaSolveMethod)
            putExtra("fingerprint", activeFingerprint)
            putExtra("client_ids", activeClientIds)
            putExtra("obfs_mode", obfsMode)
            putExtra("turn_transport", turnTransport)
            putExtra("generation_id", generationId)
            putExtra("session_salt", salt)
        }

    fun startTunnelService(workersOverride: Int? = null) {
        scope.launch {
            val source = resolveConnectionSource(settingsStore) ?: run {
                context.showRaisedToast("Заполните настройки подключения", Toast.LENGTH_SHORT)
                return@launch
            }
            TunnelManager.isLoggingEnabled = settingsStore.loggingEnabled.first()
            val nextGen = System.currentTimeMillis() / 1000L
            val salt = newTunnelSessionId()
            val intent = startIntent(source, nextGen, salt, workersOverride)
            runCatching { context.startForegroundService(intent) }
                .onFailure { error ->
                    TunnelManager.updateLog(
                        "foreground_request_error",
                        "Android заблокировал запуск VPN: ${error.message ?: error.javaClass.simpleName}",
                        99,
                        true,
                    )
                    Toast.makeText(
                        context,
                        "Android заблокировал запуск VPN. Проверьте ограничения батареи приложения.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingStartAfterVpnPermission) {
            pendingStartAfterVpnPermission = false
            if (VpnService.prepare(context) == null) {
                startTunnelService()
            } else {
                context.showRaisedToast("VPN-разрешение не выдано", Toast.LENGTH_SHORT)
            }
        }
    }

    fun toggleTunnel() {
        if (tunnelRunning || tunnelStarting || autoPausedForWifi) {
            context.startService(Intent(context, TunnelService::class.java).apply { action = "STOP" })
            return
        }
        if (!isValid) {
            val blocker = requireNotNull(startBlocker)
            TunnelManager.updateLog(
                "connection_configuration_${blocker.name}",
                "[ПОДКЛЮЧЕНИЕ] Запуск не начат: ${blocker.message}",
                99,
                true,
            )
            if (blocker == ConnectionStartBlocker.StoredSecret) {
                scope.launch {
                    val reset = settingsStore.resetUnreadableConnectionPassword()
                    if (reset) {
                        context.showRaisedToast(
                            "Сохранённый пароль сброшен. Введите его заново в разделе «Авторизация».",
                            Toast.LENGTH_LONG,
                        )
                    }
                    onInvalidConfiguration()
                }
                return
            }
            onInvalidConfiguration()
            return
        }
        val vpnIntent = VpnService.prepare(context)
        if (vpnIntent != null) {
            pendingStartAfterVpnPermission = true
            vpnPermissionLauncher.launch(vpnIntent)
        } else {
            startTunnelService()
        }
    }

    /** Saves every csqtt:// link found in pasted or scanned text; false when there is none. */
    fun applyLinksText(text: String): Boolean {
        val links = MayakLinks.fromUserText(text)
        if (links.isEmpty()) return false
        // Mayak: saved outside the screen, so a result from the QR camera is never lost.
        MayakLinks.saveInBackground(settingsStore, links)
        context.showRaisedToast(
            if (links.size > 1) "Добавлено серверов: ${links.size}" else "Ссылка вставлена",
            Toast.LENGTH_SHORT,
        )
        return true
    }

    fun pasteLinkFromClipboard() {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager
        val clip = clipboard?.primaryClip
        val pasted = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        } else {
            ""
        }
        if (!applyLinksText(pasted)) {
            context.showRaisedToast("В буфере обмена нет ссылки csqtt://", Toast.LENGTH_SHORT)
        }
    }

    val qrScanLauncher = rememberLauncherForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ) { result ->
        val contents = result.contents
        if (contents != null && !applyLinksText(contents)) {
            context.showRaisedToast("В этом QR-коде нет ссылки csqtt://", Toast.LENGTH_SHORT)
        }
    }

    fun scanLinkQr() {
        qrScanLauncher.launch(
            com.journeyapps.barcodescanner.ScanOptions()
                .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                .setPrompt("Наведите камеру на QR-код")
                .setBeepEnabled(false)
                .setOrientationLocked(true)
        )
    }

    // Mayak: «Первый рабочий». Tries the person's servers one by one — those that answered the admin
    // at the last mailout first, then unknown ones, the silent ones last — through the same start as a
    // tap on the lighthouse, until one really passes traffic. Nobody has to guess which server works.
    val serverStatus by com.csqtt.client.MayakSync.serverStatus.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { com.csqtt.client.MayakSync.loadServerStatus(context) }
    var firstWorkingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var firstWorkingText by remember { mutableStateOf("") }
    LaunchedEffect(tunnelRunning) {
        if (tunnelRunning && firstWorkingJob == null) firstWorkingText = ""
    }

    fun stopTunnelNow() {
        context.startService(Intent(context, TunnelService::class.java).apply { action = "STOP" })
    }

    fun cancelFirstWorking() {
        firstWorkingJob?.cancel()
        firstWorkingJob = null
        firstWorkingText = ""
        if (TunnelManager.running.value || TunnelManager.starting.value) stopTunnelNow()
    }

    fun startFirstWorking() {
        if (firstWorkingJob != null) {
            cancelFirstWorking()
            return
        }
        if (tunnelRunning || tunnelStarting || tunnelStopping || autoPausedForWifi) return
        // A broken setup or a missing VPN permission goes the usual way of a tap on the lighthouse
        // (the person sees the same message or the system dialog).
        if (!isValid || VpnService.prepare(context) != null) {
            toggleTunnel()
            return
        }
        val links = storedLinks
        if (links.isEmpty()) return
        val hosts = links.map { parseCsqttLink(it)?.host.orEmpty() }
        val order = links.indices.sortedBy { index ->
            when (serverStatus[hosts[index]]) {
                true -> 0
                null -> 1
                false -> 2
            }
        }
        firstWorkingJob = scope.launch {
            // «Первый рабочий» always goes for 9 connections: they get through where 18+ are cut
            // (hoster limits on UDP flows), and the speed setting shows 9 so later starts match.
            settingsStore.saveWorkersPerHash(FIRST_WORKING_WORKERS)
            try {
                // Goes round all servers again and again until one really gives internet;
                // the person stops it with the button or by tapping the lighthouse.
                var round = 1
                while (true) {
                for ((tried, index) in order.withIndex()) {
                    firstWorkingText = if (round == 1) {
                        "Пробую сервер ${index + 1} · ${tried + 1} из ${order.size}"
                    } else {
                        "Круг $round · сервер ${index + 1} · ${tried + 1} из ${order.size}"
                    }
                    // The previous try must be fully off (and past its cooldown) before the next start.
                    kotlinx.coroutines.withTimeoutOrNull(15_000) {
                        kotlinx.coroutines.flow.combine(
                            TunnelManager.running,
                            TunnelManager.starting,
                            TunnelManager.stopping,
                            TunnelManager.cooldownActive,
                        ) { running, starting, stopping, cooldown -> !running && !starting && !stopping && !cooldown }
                            .first { it }
                    }
                    settingsStore.selectCsqttLink(index)
                    startTunnelService(workersOverride = FIRST_WORKING_WORKERS)
                    // Wait for the start to register…
                    val began = kotlinx.coroutines.withTimeoutOrNull(8_000) {
                        kotlinx.coroutines.flow.combine(TunnelManager.running, TunnelManager.starting) { running, starting ->
                            running || starting
                        }.first { it }
                    } != null
                    if (!began) continue
                    // …then for the tunnel to come up (connections + VPN ready), or to give up by itself.
                    val up = kotlinx.coroutines.withTimeoutOrNull(FIRST_WORKING_WAIT_MS) {
                        kotlinx.coroutines.flow.combine(
                            TunnelManager.activeWorkers,
                            TunnelManager.vpnReady,
                            TunnelManager.running,
                            TunnelManager.starting,
                        ) { workers, vpnReady, running, starting ->
                            when {
                                workers > 0 && vpnReady -> true
                                !running && !starting -> false
                                else -> null
                            }
                        }.first { it != null }
                    } == true
                    // Up is not enough: a server whose connections drop right away (hoster limits)
                    // looked "working" and the search stuck on it. It must stay up for a while.
                    val works = up && run {
                        firstWorkingText = "Сервер ${index + 1} подключился · проверяю, что интернет держится"
                        val dropped = kotlinx.coroutines.withTimeoutOrNull(FIRST_WORKING_STABLE_MS) {
                            kotlinx.coroutines.flow.combine(
                                TunnelManager.activeWorkers,
                                TunnelManager.running,
                            ) { workers, running -> workers == 0 || !running }
                                .first { it }
                        } != null
                        !dropped
                    }
                    if (works) {
                        firstWorkingText = ""
                        return@launch
                    }
                    if (TunnelManager.running.value || TunnelManager.starting.value) stopTunnelNow()
                }
                round += 1
                firstWorkingText = "Ни один сервер пока не дал интернет · ищу снова (круг $round)"
                kotlinx.coroutines.delay(3_000)
                }
            } finally {
                firstWorkingJob = null
            }
        }
    }

    if (MayakConfig.SIMPLE_UI) {
        CsqttScreen {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                MayakHome(
                    linkReady = loadedCsqttLink?.let { parseCsqttLink(it) != null },
                    tunnelRunning = tunnelRunning,
                    tunnelStarting = tunnelStarting,
                    tunnelStopping = tunnelStopping,
                    autoPausedForWifi = autoPausedForWifi,
                    cooldownActive = cooldownActive,
                    configurationValid = isValid,
                    workers = workersPerHash,
                    maxWorkers = WorkerCountPolicy.maximumForHashes(
                        if (linkHashes.isNotEmpty()) linkHashes.size else manualHashes.size,
                    ).coerceAtMost(MayakConfig.MAX_WORKERS),
                    // A tap on the lighthouse during «Первый рабочий» stops the search.
                    onToggleTunnel = { if (firstWorkingJob != null) cancelFirstWorking() else toggleTunnel() },
                    onWorkersChange = { value ->
                        scope.launch { settingsStore.saveWorkersPerHash(value) }
                    },
                    serverPosition = if (storedLinks.size > 1) storedLinkIndex + 1 else 0,
                    serverCount = storedLinks.size,
                    hashNotice = hashNotice,
                    hashesKnown = hashSettingsLoaded,
                    onPasteLink = { pasteLinkFromClipboard() },
                    onScanQr = { scanLinkQr() },
                    onEnterManually = onInvalidConfiguration,
                    accessUntil = loadedCsqttLink?.let { parseCsqttLink(it)?.expiresAt } ?: 0L,
                    serverNote = loadedCsqttLink?.let { parseCsqttLink(it)?.note }.orEmpty(),
                    serverHost = loadedCsqttLink?.let { parseCsqttLink(it)?.host }.orEmpty(),
                    serverCountry = loadedCsqttLink?.let { parseCsqttLink(it)?.country }.orEmpty(),
                    onFirstWorking = { startFirstWorking() },
                    firstWorkingActive = firstWorkingJob != null,
                    firstWorkingText = firstWorkingText,
                )
            }
        }
        return
    }

    if (MayakConfig.ADMIN) {
        // Ping to every server: once when the app opens and ~10 s after each connection, nothing else.
        LaunchedEffect(Unit) {
            com.csqtt.client.ui.components.ServerPings.onAppOpened(settingsStore, MayakConfig.ADMIN_SERVERS)
        }
        // "Connected" means streams are really up, not just that the start was pressed.
        val streamsUp = TunnelManager.activeWorkers.collectAsStateWithLifecycle().value > 0
        LaunchedEffect(streamsUp) {
            com.csqtt.client.ui.components.ServerPings.onTunnelState(settingsStore, MayakConfig.ADMIN_SERVERS, streamsUp)
        }
    }
    val adminServerFlags = if (MayakConfig.ADMIN) {
        com.csqtt.client.ui.components.rememberServerFlags(settingsStore, MayakConfig.ADMIN_SERVERS)
    } else {
        emptyMap()
    }
    CsqttScreen {
        if (MayakConfig.ADMIN) {
            // Mayak: ten servers do not fit one row on a phone, so the numbers go in rows of five.
            com.csqtt.client.ui.components.ServerNumberPicker(
                count = MayakConfig.ADMIN_SERVERS,
                flags = adminServerFlags,
                tvServers = com.csqtt.client.ui.components.rememberTvServers(settingsStore, MayakConfig.ADMIN_SERVERS),
                // Ping from this phone to each server, under its flag.
                pings = com.csqtt.client.ui.components.ServerPings.pings.toMap(),
                // Green number when the server answers, red when it does not.
                numberColors = com.csqtt.client.ui.components.ServerPings.pings.toMap()
                    .mapNotNull { (index, status) -> com.csqtt.client.ui.components.serverStatusColor(status)?.let { index to it } }
                    .toMap(),
                selected = tunnelAuthSettings.profile,
                onSelected = { profile ->
                    scope.launch { settingsStore.saveActiveProfile(profile) }
                },
                enabled = !(tunnelRunning || tunnelStarting || tunnelStopping || autoPausedForWifi),
            )
            // City, country and hosting company of the selected server.
            com.csqtt.client.ui.components.ServerDetailsLine(settingsStore, tunnelAuthSettings.profile)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = 16.dp)
                .offset(y = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            TunnelConnectionPanel(
                tunnelRunning = tunnelRunning,
                tunnelStarting = tunnelStarting,
                tunnelStopping = tunnelStopping,
                autoPausedForWifi = autoPausedForWifi,
                cooldownActive = cooldownActive,
                configurationValid = isValid,
                obfsMode = obfsMode,
                hashStatus = hashStatus,
                workMode = encryptionStatus,
                settingsStore = settingsStore,
                hashNotice = hashNotice,
                hashesKnown = hashSettingsLoaded,
                onToggleTunnel = { toggleTunnel() },
                serverFlag = adminServerFlags[tunnelAuthSettings.profile].orEmpty(),
            )
        }
    }
}

@Composable
private fun TunnelConnectionPanel(
    tunnelRunning: Boolean,
    tunnelStarting: Boolean,
    tunnelStopping: Boolean,
    autoPausedForWifi: Boolean,
    cooldownActive: Boolean,
    configurationValid: Boolean,
    obfsMode: String,
    hashStatus: String,
    workMode: String,
    settingsStore: SettingsStore,
    hashNotice: String?,
    hashesKnown: Boolean,
    onToggleTunnel: () -> Unit,
    // Mayak Admin: flag of the server in use, shown with the number of live streams inside the circle.
    serverFlag: String = "",
) {
    val activeStreams by TunnelManager.activeWorkers.collectAsStateWithLifecycle()
    val isStarting = tunnelStarting && !tunnelRunning && !tunnelStopping
    val canToggle = !tunnelStopping && (tunnelRunning || isStarting || autoPausedForWifi || !cooldownActive || !configurationValid)
    val activeVisual = tunnelRunning || isStarting || autoPausedForWifi || tunnelStopping
    val logoScale = if (activeVisual) 1.06f else 0.96f
    val statusColor = when {
        autoPausedForWifi -> MaterialTheme.colorScheme.tertiary
        tunnelStopping -> MaterialTheme.colorScheme.tertiary
        tunnelRunning -> MaterialTheme.colorScheme.primary
        isStarting -> MaterialTheme.colorScheme.primary
        cooldownActive -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when {
        autoPausedForWifi -> "Ожидание. Автопауза при Wi-Fi"
        tunnelStopping -> "Ожидание"
        tunnelRunning -> "Подключено"
        isStarting -> "Подключение"
        cooldownActive -> "Ожидание"
        else -> "Отключено"
    }

    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.BottomCenter) {
                if (com.csqtt.client.MayakConfig.ADMIN) {
                    com.csqtt.client.ui.components.ChristmasTree(
                        active = activeVisual,
                        modifier = Modifier
                            .size(172.dp)
                            .clip(CsqttShapes.Pill)
                            .clickable(enabled = canToggle, onClick = onToggleTunnel)
                            .scale(logoScale)
                            .alpha(
                                when {
                                    activeVisual -> 1f
                                    canToggle -> 0.66f
                                    else -> 0.34f
                                }
                            ),
                    )
                } else {
                    Image(
                        painter = painterResource(id = R.drawable.ic_c_logo),
                        contentDescription = when {
                            tunnelStopping -> "Ожидание отключения VPN"
                            tunnelRunning || autoPausedForWifi -> "Остановить VPN"
                            else -> "Включить VPN"
                        },
                        modifier = Modifier
                            .size(172.dp)
                            .clip(CsqttShapes.Pill)
                            .clickable(
                                enabled = canToggle,
                                onClick = onToggleTunnel,
                            )
                            .scale(logoScale),
                        colorFilter = if (activeVisual) {
                            null
                        } else {
                            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                        },
                        alpha = when {
                            activeVisual -> 1f
                            canToggle -> 0.66f
                            else -> 0.34f
                        },
                    )

                }
                // Mayak Admin: country of the server in use and how many streams are live right now.
                if (MayakConfig.ADMIN && tunnelRunning) {
                    Text(
                        text = listOf(serverFlag, activeStreams.toString()).filter { it.isNotEmpty() }.joinToString(" "),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        // Inside the dark circle, in the gap between the lighthouse base and the circle edge.
                        modifier = Modifier.padding(bottom = 9.dp),
                    )
                }
            }

            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = statusColor,
                textAlign = TextAlign.Center,
            )

            TunnelUptimeText(tunnelRunning = tunnelRunning || autoPausedForWifi || tunnelStopping)

            if (MayakConfig.ADMIN) {
                Row(horizontalArrangement = Arrangement.Center) {
                    if (tunnelRunning) {
                        MayakSpeedCheckButton()
                    }
                    MayakConnectionCheckButton(
                        settingsStore = settingsStore,
                        hashNotice = hashNotice,
                        hashesKnown = hashesKnown,
                    )
                }
                if (hashNotice != null && !tunnelRunning) {
                    Text(
                        text = hashNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (!MayakConfig.SIMPLE_UI) {
                TunnelConnectionStatusPanel(
                    obfs = obfsDisplayName(obfsMode),
                    hashStatus = hashStatus,
                    workMode = workMode,
                )
            }
        }
    }
}

@Composable
private fun TunnelUptimeText(tunnelRunning: Boolean) {
    val uptimeSeconds by TunnelManager.uptimeSeconds.collectAsStateWithLifecycle()
    Text(
        text = formatTunnelUptime(uptimeSeconds),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = if (tunnelRunning) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f)
        },
    )
}

@Composable
private fun TunnelConnectionStatusPanel(
    obfs: String,
    hashStatus: String,
    workMode: String,
) {
    Surface(
        shape = CsqttShapes.Control,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ConnectionStatusItem(
                title = "Связь",
                value = "Бухта",
                modifier = Modifier.weight(1f).padding(horizontal = 5.dp, vertical = 8.dp),
            )
            ConnectionStatusDivider()
            ConnectionStatusItem(
                title = "Комнат",
                value = hashStatus,
                modifier = Modifier.weight(1f).padding(horizontal = 5.dp, vertical = 8.dp),
            )
            ConnectionStatusDivider()
            ConnectionStatusItem(
                title = "Шифрование",
                value = workMode,
                modifier = Modifier.weight(1f).padding(horizontal = 5.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ConnectionStatusItem(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ConnectionStatusDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    )
}

private fun obfsDisplayName(mode: String): String = when (mode) {
    "audio" -> "Простая"
    "video" -> "Средняя"
    else -> mode.ifBlank { "Средняя" }
}

private fun workModeDisplayName(mode: String): String = when (mode) {
    CsqttConstants.VkAuth.MODE_CAPTCHA -> "Капча"
    CsqttConstants.VkAuth.MODE_AUTO_JS -> "Авто ВК"
    else -> "Авто"
}

private fun formatTunnelUptime(seconds: Long?): String {
    val totalSeconds = seconds?.coerceAtLeast(0L) ?: 0L
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val sec = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, sec)
}

private fun formatMillis(value: Double): String = when {
    value < 0.05 -> "wall 0 мс"
    value < 10.0 -> String.format(Locale.US, "wall %.1f мс", value)
    else -> String.format(Locale.US, "wall %.0f мс", value)
}

private fun formatRate(value: Double): String = when {
    value < 0.05 -> "0/с"
    value < 10.0 -> String.format(Locale.US, "%.1f/с", value)
    else -> String.format(Locale.US, "%.0f/с", value)
}

/** «Первый рабочий»: how long one server may take to pass traffic before the next one is tried. */
private const val FIRST_WORKING_WAIT_MS = 20_000L

/** «Первый рабочий»: how long a server must keep its connections before it counts as working. */
private const val FIRST_WORKING_STABLE_MS = 15_000L

/** «Первый рабочий»: connections used while searching, the most reliable speed step. */
private const val FIRST_WORKING_WORKERS = 9
