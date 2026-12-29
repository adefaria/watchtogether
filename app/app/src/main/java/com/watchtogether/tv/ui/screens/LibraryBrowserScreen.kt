package com.watchtogether.tv.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.watchtogether.tv.media.MediaItem
import com.watchtogether.tv.media.buildOrderedTabs
import com.watchtogether.tv.ui.UiState
import com.watchtogether.tv.ui.theme.TvButton
import com.watchtogether.tv.ui.theme.TvOutlinedButton

@Composable
fun LibraryBrowserScreen(
    state: UiState,
    onSelectLibrary: (String) -> Unit,
    onSearch: (String) -> Unit,
    onItemClick: (MediaItem) -> Unit,
    onNavigateBackLevel: () -> Unit,
    onLeaveRoom: () -> Unit
) {
    var searchText by remember(state.searchQuery) { mutableStateOf(state.searchQuery) }
    var showMoreDialog by remember { mutableStateOf(false) }
    var pendingFocusFirstResult by remember { mutableStateOf(false) }
    val firstTabFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(state.isLoading, state.mediaItems, pendingFocusFirstResult) {
        if (pendingFocusFirstResult && !state.isLoading) {
            if (state.mediaItems.isNotEmpty()) {
                runCatching { firstResultFocus.requestFocus() }
            }
            pendingFocusFirstResult = false
        }
    }
    val hidden = state.settings.hiddenTabIds
    val orderedTabs = remember(state.libraries, state.settings.tabOrder) {
        buildOrderedTabs(state.libraries, state.settings.tabOrder)
    }
    val visibleTabs = remember(orderedTabs, hidden) {
        orderedTabs.filter { it.id !in hidden }
    }
    val hiddenTabs = remember(orderedTabs, hidden) {
        orderedTabs.filter { it.id in hidden }
    }

    LaunchedEffect(visibleTabs.firstOrNull()?.id) {
        if (state.navigationStack.isEmpty() && visibleTabs.isNotEmpty() && state.searchQuery.isBlank()) {
            runCatching { firstTabFocus.requestFocus() }
        }
    }

    val showBackdropUrl = state.navigationStack.firstOrNull { !it.backdropUrl.isNullOrBlank() }?.backdropUrl

    Box(modifier = Modifier.fillMaxSize()) {
        if (!showBackdropUrl.isNullOrBlank()) {
            AsyncImage(
                model = showBackdropUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF060911).copy(alpha = 0.68f))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp, vertical = 24.dp)
        ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                val roomName = state.activeRoom?.name ?: "Room"
                val participants = state.activeRoom?.participants?.joinToString(", ") { it.name }.orEmpty()
                Text(
                    text = roomName,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (participants.isNotBlank()) "Connected: $participants" else "Pick something to watch",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    label = { Text("Search") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        pendingFocusFirstResult = true
                        onSearch(searchText)
                    }),
                    modifier = Modifier.width(240.dp)
                )
                if (searchText.isNotEmpty()) {
                    TvOutlinedButton(onClick = {
                        searchText = ""
                        keyboardController?.hide()
                        onSearch("")
                    }) {
                        Text("✕")
                    }
                }
                if (state.navigationStack.isNotEmpty()) {
                    TvOutlinedButton(onClick = onNavigateBackLevel) {
                        Text("← Up")
                    }
                }
                TvOutlinedButton(onClick = onLeaveRoom) {
                    Text("Leave Room")
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(visibleTabs, key = { _, tab -> tab.id }) { index, tab ->
                LibraryTabButton(
                    title = tab.title,
                    selected = state.selectedLibraryId == tab.id && state.navigationStack.isEmpty(),
                    modifier = if (index == 0) Modifier.focusRequester(firstTabFocus) else Modifier,
                    onClick = { onSelectLibrary(tab.id) }
                )
            }
            if (hiddenTabs.isNotEmpty()) {
                item(key = "__MORE__") {
                    LibraryTabButton(
                        title = "More ▾",
                        selected = hiddenTabs.any { it.id == state.selectedLibraryId } && state.navigationStack.isEmpty(),
                        onClick = { showMoreDialog = true }
                    )
                }
            }
        }

        if (state.navigationStack.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = state.navigationStack.joinToString(" › ") { it.title },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.secondary
            )
        }

        if (state.errorMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(state.errorMessage, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(16.dp))

        if (state.isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.mediaItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No items found.",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 165.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(state.mediaItems, key = { _, item -> item.id }) { index, item ->
                    MediaPosterCard(
                        item = item,
                        cardModifier = if (index == 0) Modifier.focusRequester(firstResultFocus) else Modifier,
                        onClick = { onItemClick(item) }
                    )
                }
            }
        }
        }
    }

    if (showMoreDialog) {
        AlertDialog(
            onDismissRequest = { showMoreDialog = false },
            title = { Text("More Libraries & Categories") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    hiddenTabs.forEach { tab ->
                        TvOutlinedButton(
                            onClick = {
                                showMoreDialog = false
                                onSelectLibrary(tab.id)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tab.title)
                        }
                    }
                }
            },
            confirmButton = {
                TvOutlinedButton(onClick = { showMoreDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun LibraryTabButton(
    title: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    TvButton(
        onClick = onClick,
        modifier = modifier,
        colors = if (selected) ButtonDefaults.buttonColors() else ButtonDefaults.outlinedButtonColors()
    ) {
        Text(title)
    }
}

@Composable
private fun MediaPosterCard(
    item: MediaItem,
    cardModifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        modifier = cardModifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (focused) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
        ),
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (!item.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.posterUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = item.title.take(2).uppercase(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White.copy(alpha = 0.5f)
                    )
                }
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!item.subtitle.isNullOrBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
