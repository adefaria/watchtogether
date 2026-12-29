package com.watchtogether.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watchtogether.tv.BuildConfig
import com.watchtogether.tv.data.AppSettings
import com.watchtogether.tv.media.BackendType
import com.watchtogether.tv.media.buildOrderedTabs
import com.watchtogether.tv.ui.UiState
import com.watchtogether.tv.ui.theme.TvButton
import com.watchtogether.tv.ui.theme.TvOutlinedButton

private enum class EditingField(val label: String, val isSecret: Boolean = false) {
    ROOM_SERVER("Room Server URL"),
    PARTICIPANT_NAME("TV / Participant Name"),
    JELLYFIN_URL("Jellyfin Server URL"),
    JELLYFIN_USER("Jellyfin Username"),
    JELLYFIN_PASS("Jellyfin Password", isSecret = true)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    state: UiState,
    onSave: (AppSettings) -> Unit,
    onTestConnections: (AppSettings) -> Unit,
    onRefreshRooms: () -> Unit,
    onCreateRoom: (String) -> Unit,
    onPlexPinLogin: (AppSettings) -> Unit,
    onPlexDiscover: (AppSettings) -> Unit,
    onJellyfinLogin: (String, String, String) -> Unit,
    onBack: () -> Unit
) {
    var roomServerUrl by remember(state.settings) { mutableStateOf(state.settings.roomServerUrl) }
    var participantName by remember(state.settings) { mutableStateOf(state.settings.participantName) }
    var backendType by remember(state.settings) { mutableStateOf(state.settings.backendType) }
    var plexUrl by remember(state.settings) { mutableStateOf(state.settings.plexUrl) }
    var plexToken by remember(state.settings) { mutableStateOf(state.settings.plexToken) }
    var plexServerName by remember(state.settings) { mutableStateOf(state.settings.plexServerName) }
    var jellyfinUrl by remember(state.settings) { mutableStateOf(state.settings.jellyfinUrl) }
    var jellyfinToken by remember(state.settings) { mutableStateOf(state.settings.jellyfinToken) }
    var jellyfinUserId by remember(state.settings) { mutableStateOf(state.settings.jellyfinUserId) }
    var jellyfinUser by remember { mutableStateOf("") }
    var jellyfinPass by remember { mutableStateOf("") }
    var preferHls by remember(state.settings) { mutableStateOf(state.settings.preferHlsTranscode) }
    var hiddenTabIds by remember(state.settings) { mutableStateOf(state.settings.hiddenTabIds) }
    var tabOrder by remember(state.settings, state.libraries) {
        mutableStateOf(buildOrderedTabs(state.libraries, state.settings.tabOrder).map { it.id })
    }

    var activeEditField by remember { mutableStateOf<EditingField?>(null) }
    var editBuffer by remember { mutableStateOf("") }
    var showCreateRoomDialog by remember { mutableStateOf(false) }
    var newRoomName by remember { mutableStateOf("") }
    var pendingFocusMove by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val moveFocusRequesters = remember { mutableMapOf<Pair<String, Boolean>, FocusRequester>() }
    val rowBringIntoView = remember { mutableMapOf<String, BringIntoViewRequester>() }

    fun currentDraft() = AppSettings(
        roomServerUrl = roomServerUrl,
        participantName = participantName,
        backendType = backendType,
        plexUrl = plexUrl,
        plexToken = plexToken,
        plexServerName = plexServerName,
        jellyfinUrl = jellyfinUrl,
        jellyfinToken = jellyfinToken,
        jellyfinUserId = jellyfinUserId,
        preferHlsTranscode = preferHls,
        hiddenTabIds = hiddenTabIds,
        tabOrder = tabOrder
    )

    fun openEditor(field: EditingField, initialValue: String) {
        editBuffer = initialValue
        activeEditField = field
    }

    fun toggleTabVisibility(id: String) {
        hiddenTabIds = if (id in hiddenTabIds) hiddenTabIds - id else hiddenTabIds + id
    }

    fun moveTab(id: String, delta: Int) {
        val list = tabOrder.toMutableList()
        val idx = list.indexOf(id)
        if (idx < 0) return
        val target = idx + delta
        if (target !in list.indices) return
        val item = list.removeAt(idx)
        list.add(target, item)
        pendingFocusMove = id to (delta < 0)
        tabOrder = list
    }

    BackHandler {
        onSave(currentDraft())
    }

    LaunchedEffect(tabOrder, pendingFocusMove) {
        val pending = pendingFocusMove ?: return@LaunchedEffect
        rowBringIntoView[pending.first]?.let { biv ->
            runCatching { biv.bringIntoView() }
        }
        val req = moveFocusRequesters[pending]
            ?: moveFocusRequesters[pending.first to !pending.second]
        if (req != null) {
            runCatching { req.requestFocus() }
        }
        pendingFocusMove = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Settings • v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvOutlinedButton(onClick = onRefreshRooms) {
                    Text("Refresh", maxLines = 1)
                }
                TvOutlinedButton(onClick = { showCreateRoomDialog = true }) {
                    Text("+ New Room", maxLines = 1)
                }
                TvOutlinedButton(onClick = { onTestConnections(currentDraft()) }) {
                    Text("Test", maxLines = 1)
                }
                TvButton(onClick = { onSave(currentDraft()) }) {
                    Text("Save", maxLines = 1)
                }
            }
        }

        if (state.infoMessage != null) {
            Text(state.infoMessage, color = MaterialTheme.colorScheme.primary)
        }
        if (state.errorMessage != null) {
            Text(state.errorMessage, color = MaterialTheme.colorScheme.error)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingValueCard(
                label = "Room Server URL",
                value = roomServerUrl.ifBlank { "(not set)" },
                onClick = { openEditor(EditingField.ROOM_SERVER, roomServerUrl) },
                modifier = Modifier.weight(1f)
            )
            SettingValueCard(
                label = "TV / Participant Name",
                value = participantName.ifBlank { "(not set)" },
                onClick = { openEditor(EditingField.PARTICIPANT_NAME, participantName) },
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Media Backend:", style = MaterialTheme.typography.titleMedium)
            BackendType.entries.forEach { type ->
                val selected = backendType == type
                TvButton(
                    onClick = { backendType = type },
                    colors = if (selected) {
                        ButtonDefaults.buttonColors()
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    }
                ) {
                    Text(type.displayName)
                }
            }
        }

        if (backendType == BackendType.PLEX) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvButton(onClick = { onPlexPinLogin(currentDraft()) }) {
                    Text("Get Plex Token")
                }
                TvOutlinedButton(onClick = { onPlexDiscover(currentDraft()) }) {
                    Text("Find Plex Server")
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val plexConnected = plexUrl.isNotBlank() &&
                    plexToken.isNotBlank() &&
                    !plexUrl.contains("192.168.1.100")
                val statusLabel = when {
                    plexConnected && plexServerName.isNotBlank() -> "Connected ($plexServerName)"
                    plexConnected -> "Connected"
                    else -> "Not connected (click Find Plex Server)"
                }
                SettingValueCard(
                    label = "Plex Server",
                    value = statusLabel,
                    onClick = { onPlexDiscover(currentDraft()) },
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            val jellyfinSignedIn = jellyfinUrl.isNotBlank() &&
                jellyfinToken.isNotBlank() &&
                !jellyfinUrl.contains("192.168.1.100")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SettingValueCard(
                    label = "Jellyfin Server URL",
                    value = jellyfinUrl.ifBlank { "(not set)" },
                    onClick = { openEditor(EditingField.JELLYFIN_URL, jellyfinUrl) },
                    modifier = Modifier.weight(1f)
                )
                SettingValueCard(
                    label = "Jellyfin Status",
                    value = if (jellyfinSignedIn) "Connected" else "Not signed in",
                    onClick = { onTestConnections(currentDraft()) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (jellyfinSignedIn) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvOutlinedButton(onClick = {
                        jellyfinToken = ""
                        jellyfinUserId = ""
                        jellyfinUser = ""
                        jellyfinPass = ""
                        onSave(
                            currentDraft().copy(
                                jellyfinToken = "",
                                jellyfinUserId = ""
                            )
                        )
                    }) {
                        Text("Sign Out")
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingValueCard(
                        label = "Username",
                        value = jellyfinUser.ifBlank { "(enter username)" },
                        onClick = { openEditor(EditingField.JELLYFIN_USER, jellyfinUser) },
                        modifier = Modifier.weight(1f)
                    )
                    SettingValueCard(
                        label = "Password",
                        value = if (jellyfinPass.isNotBlank()) "••••••••" else "(enter password)",
                        onClick = { openEditor(EditingField.JELLYFIN_PASS, jellyfinPass) },
                        modifier = Modifier.weight(1f)
                    )
                    TvButton(onClick = { onJellyfinLogin(jellyfinUrl, jellyfinUser, jellyfinPass) }) {
                        Text("Sign In")
                    }
                }
            }
        }

        SettingToggleCard(
            label = "Prefer HLS transcode over Direct Play",
            checked = preferHls,
            onToggle = { preferHls = !preferHls }
        )

        Text(
            text = "Categories & Libraries (Visibility & Order)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        val orderedTabs = buildOrderedTabs(state.libraries, tabOrder)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            orderedTabs.forEachIndexed { index, tab ->
                key(tab.id) {
                    val upReq = moveFocusRequesters.getOrPut(tab.id to true) { FocusRequester() }
                    val downReq = moveFocusRequesters.getOrPut(tab.id to false) { FocusRequester() }
                    val bivReq = rowBringIntoView.getOrPut(tab.id) { BringIntoViewRequester() }
                    CategoryOrderRow(
                        label = tab.title,
                        checked = tab.id !in hiddenTabIds,
                        canMoveUp = index > 0,
                        canMoveDown = index < orderedTabs.lastIndex,
                        rowModifier = Modifier.bringIntoViewRequester(bivReq),
                        upModifier = Modifier.focusRequester(upReq),
                        downModifier = Modifier.focusRequester(downReq),
                        onToggle = { toggleTabVisibility(tab.id) },
                        onMoveUp = { moveTab(tab.id, -1) },
                        onMoveDown = { moveTab(tab.id, 1) }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showCreateRoomDialog) {
        AlertDialog(
            onDismissRequest = { showCreateRoomDialog = false },
            title = { Text("Create Permanent Room") },
            text = {
                OutlinedTextField(
                    value = newRoomName,
                    onValueChange = { newRoomName = it },
                    label = { Text("Room Name (e.g. Andrew & Silvia)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        onCreateRoom(newRoomName)
                        newRoomName = ""
                        showCreateRoomDialog = false
                    })
                )
            },
            confirmButton = {
                TvButton(onClick = {
                    onCreateRoom(newRoomName)
                    newRoomName = ""
                    showCreateRoomDialog = false
                }) {
                    Text("Create")
                }
            },
            dismissButton = {
                TvOutlinedButton(onClick = { showCreateRoomDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val editing = activeEditField
    if (editing != null) {
        var showPassword by remember(editing) { mutableStateOf(false) }

        fun commitEdit() {
            val trimmed = editBuffer.trim()
            when (editing) {
                EditingField.ROOM_SERVER -> roomServerUrl = trimmed
                EditingField.PARTICIPANT_NAME -> participantName = trimmed
                EditingField.JELLYFIN_URL -> jellyfinUrl = trimmed
                EditingField.JELLYFIN_USER -> jellyfinUser = trimmed
                EditingField.JELLYFIN_PASS -> jellyfinPass = editBuffer
            }
            activeEditField = null
        }

        AlertDialog(
            onDismissRequest = { activeEditField = null },
            title = { Text("Edit ${editing.label}") },
            text = {
                val kbOptions = when (editing) {
                    EditingField.ROOM_SERVER, EditingField.JELLYFIN_URL ->
                        KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrect = false,
                            imeAction = ImeAction.Done
                        )
                    EditingField.PARTICIPANT_NAME ->
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done
                        )
                    EditingField.JELLYFIN_PASS ->
                        KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrect = false,
                            imeAction = ImeAction.Done
                        )
                    else ->
                        KeyboardOptions(autoCorrect = false, imeAction = ImeAction.Done)
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editBuffer,
                        onValueChange = { editBuffer = it },
                        label = { Text(editing.label) },
                        singleLine = true,
                        keyboardOptions = kbOptions,
                        keyboardActions = KeyboardActions(onDone = { commitEdit() }),
                        visualTransformation = if (editing.isSecret && !showPassword) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (editing.isSecret) {
                        TvOutlinedButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "Hide Password" else "Show Password")
                        }
                    }
                }
            },
            confirmButton = {
                TvButton(onClick = { commitEdit() }) {
                    Text("Done")
                }
            },
            dismissButton = {
                TvOutlinedButton(onClick = { activeEditField = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CategoryOrderRow(
    label: String,
    checked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    rowModifier: Modifier = Modifier,
    upModifier: Modifier = Modifier,
    downModifier: Modifier = Modifier,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Row(
        modifier = rowModifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        var focused by remember { mutableStateOf(false) }
        Card(
            onClick = onToggle,
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused },
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (focused) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
            ),
            border = if (focused) {
                BorderStroke(2.dp, Color.White)
            } else {
                BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(text = label, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (canMoveUp) {
            TvOutlinedButton(onClick = onMoveUp, modifier = upModifier) {
                Text("▲")
            }
        }
        if (canMoveDown) {
            TvOutlinedButton(onClick = onMoveDown, modifier = downModifier) {
                Text("▼")
            }
        }
    }
}

@Composable
private fun SettingValueCard(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (focused) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
        ),
        border = if (focused) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        }
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingToggleCard(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    Card(
        onClick = onToggle,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (focused) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
        ),
        border = if (focused) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
