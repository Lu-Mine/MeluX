/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Docked UIKit sidebar: toolbar, inline search field, primary destinations, and the collapsible
 * library section. Symbols keep the accent colour in every state, like upstream Glasmio.
 */

package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.glasmio.components.GlasmioIconButton
import io.github.lumine.melux.glasmio.components.GlasmioSidebar
import io.github.lumine.melux.glasmio.components.GlasmioSidebarRow
import io.github.lumine.melux.glasmio.components.GlasmioSidebarSearchField
import io.github.lumine.melux.glasmio.components.GlasmioSidebarSectionHeader
import io.github.lumine.melux.glasmio.components.GlasmioSidebarToggleIcon
import io.github.lumine.melux.glasmio.components.GlasmioSidebarToolbar
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.windows.data.AccountLookup
import io.github.lumine.melux.windows.nav.Destination
import io.github.lumine.melux.windows.nav.LibraryCategory

private data class PrimaryItem(val destination: Destination, val label: String, val symbol: String)

private val primaryItems = listOf(
    PrimaryItem(Destination.Home, "首页", "house"),
    PrimaryItem(Destination.Discover, "浏览", "safari"),
    PrimaryItem(Destination.Library(), "资料库", "music.note.list"),
    PrimaryItem(Destination.Settings, "设置", "gearshape"),
)

/**
 * The docked sidebar. It occupies a real column of the window (never floating) so the page's own
 * backdrop can extend underneath it and feed the mirrored extension blur.
 */
@Composable
fun Sidebar(
    backdrop: LayerBackdrop,
    current: Destination,
    installedSources: Int,
    account: SourceAccount?,
    accountLookup: AccountLookup,
    onToggleCollapse: () -> Unit,
    onNavigate: (Destination) -> Unit,
    onSearch: (String) -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    var query by rememberSaveable { mutableStateOf("") }
    var libraryExpanded by rememberSaveable { mutableStateOf(true) }

    GlasmioSidebar(backdrop = backdrop, modifier = modifier.fillMaxSize()) {
        GlasmioSidebarToolbar(
            leading = {
                Text(
                    text = "MeluX",
                    style = IosTypography.headline,
                    color = colors.content,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            },
            trailing = {
                GlasmioIconButton(backdrop = backdrop, onClick = onToggleCollapse, size = 36.dp) {
                    GlasmioSidebarToggleIcon(tint = colors.content, modifier = Modifier.size(20.dp))
                }
            },
        )

        GlasmioSidebarSearchField(
            query = query,
            onQueryChange = { value ->
                query = value
                if (value.isNotBlank()) onSearch(value)
            },
            onSearch = { if (query.isNotBlank()) onSearch(query) },
            placeholder = "搜索歌曲、专辑或歌单",
            onFocus = { onSearch(query) },
        )

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            primaryItems.forEach { item ->
                val selected = when {
                    item.destination is Destination.Library ->
                        current is Destination.Library || current is Destination.Playlist
                    else -> current == item.destination
                }
                GlasmioSidebarRow(
                    title = item.label,
                    symbolName = item.symbol,
                    selected = selected,
                    onClick = { onNavigate(item.destination) },
                )
            }

            GlasmioSidebarSectionHeader(
                title = "资料库",
                expanded = libraryExpanded,
                onExpandedChange = { libraryExpanded = it },
            )
            if (libraryExpanded) {
                LibraryCategory.entries.forEach { category ->
                    val selected = (current as? Destination.Library)?.category == category
                    GlasmioSidebarRow(
                        title = category.label,
                        symbolName = category.symbol,
                        selected = selected,
                        onClick = { onNavigate(Destination.Library(category)) },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }

        GlasmioSidebarRow(
            title = when (accountLookup) {
                AccountLookup.Loading -> "正在检查账号"
                is AccountLookup.Failed -> "账号状态获取失败"
                is AccountLookup.Loaded -> account?.displayName ?: "登录"
            },
            symbolName = "person.crop.circle",
            onClick = onOpenAccount,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (installedSources > 1) {
            Text(
                text = "$installedSources 个音源已安装",
                style = IosTypography.footnote,
                color = colors.tertiaryContent,
                modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 8.dp),
            )
        }
    }
}
