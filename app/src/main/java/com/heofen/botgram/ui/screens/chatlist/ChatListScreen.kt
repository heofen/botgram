package com.heofen.botgram.ui.screens.chatlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heofen.botgram.R
import com.heofen.botgram.ui.components.ChatCell
import com.heofen.botgram.ui.components.ChatListScreenBar
import com.heofen.botgram.utils.PerfProfilerState
import com.heofen.botgram.ui.theme.botgramBackdropSource
import com.heofen.botgram.ui.theme.rememberBotgramBackdrop
import com.heofen.liquidglass.rememberScrollBackdropScale
import kotlinx.coroutines.launch

/** Экран списка чатов с боковым меню и строкой поиска. */
@Composable
fun ChatListScreen(
    viewModel: ChatListViewModel,
    onChatClick: (Long) -> Unit,
    onLogOut: () -> Unit
) {
    val chats by viewModel.chatListState.collectAsState(initial = emptyList())
    val listState = rememberLazyListState()
    val backdrop = rememberBotgramBackdrop()
    val backdropScale = rememberScrollBackdropScale(
        scrollableState = listState,
        idleScale = 1f,
        scrollScale = 0.5f
    )
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val isSearchActive by viewModel.isSearchActive.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val isProfilingEnabled by PerfProfilerState.isEnabled.collectAsState()
    val isLiquidGlassEnabled by PerfProfilerState.liquidGlassEnabled.collectAsState()

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp)
                ) {
                    Text(
                        text = "Botgram",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                HorizontalDivider()

                if (com.heofen.botgram.BuildConfig.DEBUG) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { PerfProfilerState.setEnabled(!isProfilingEnabled) }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.perf_profiling_label),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Switch(
                            checked = isProfilingEnabled,
                            onCheckedChange = { PerfProfilerState.setEnabled(it) }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { PerfProfilerState.setLiquidGlassEnabled(!isLiquidGlassEnabled) }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = if (isLiquidGlassEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Text(
                                text = stringResource(R.string.perf_liquid_glass_label),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Switch(
                            checked = isLiquidGlassEnabled,
                            onCheckedChange = { PerfProfilerState.setLiquidGlassEnabled(it) }
                        )
                    }
                }

                NavigationDrawerItem(
                    label = { Text(text = "Log Out") },
                    selected = false,
                    onClick = onLogOut,
                    icon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "Log Out"
                        )
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }
    ) {
        Scaffold(
            topBar = {
                ChatListScreenBar(
                    title = "Botgram",
                    backdrop = backdrop,
                    isSearchActive = isSearchActive,
                    searchQuery = searchQuery,
                    onQueryChange = viewModel::onSearchQueryChange,
                    onSearchToggle = viewModel::toggleSearch,
                    onMenuClick = { scope.launch { drawerState.open() } }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .botgramBackdropSource(backdrop, scale = { backdropScale.value })
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize(),
                    contentPadding = innerPadding
                ) {
                    itemsIndexed(chats, key = { _, chat -> chat.chat.id }) { index, chat ->
                        ChatCell(
                            item = chat,
                            onChatSellClick = {
                                onChatClick(chat.chat.id)
                            }
                        )
                        // Разделитель не рисуется после последнего элемента списка.
                        if (index < chats.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 82.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                        }
                    }
                }
            }
        }
    }
}
