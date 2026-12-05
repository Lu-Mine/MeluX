package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.windows.data.AccountLookup
import io.github.lumine.melux.glasmio.components.LiquidGlassSidebar
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.nav.Destination
import io.github.lumine.melux.windows.nav.Navigator
import io.github.lumine.melux.windows.ui.components.IconAction

private data class NavItem(val destination: Destination, val label: String, val icon: ImageVector)

private val navItems = listOf(
    NavItem(Destination.Home, "首页", WindowsIcons.home),
    NavItem(Destination.Search, "搜索", WindowsIcons.search),
    NavItem(Destination.Playlists, "歌单", MeluXIconResolver.resolve("rectangle.stack")),
    NavItem(Destination.Settings, "设置", MeluXIconResolver.resolve("slider.horizontal.3")),
)

@Composable
fun Sidebar(
    backdrop: LayerBackdrop,
    collapsed: Boolean,
    current: Destination,
    navigator: Navigator,
    installed: List<ScriptMusicProvider>,
    activeSource: ScriptMusicProvider?,
    account: SourceAccount?,
    accountLookup: AccountLookup,
    loginSupported: Boolean,
    onToggleCollapse: () -> Unit,
    onSelectSource: (String) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val overlay = LocalGlasmioOverlayController.current
    var switcherBounds by remember { mutableStateOf<Rect?>(null) }

    LiquidGlassSidebar(backdrop = backdrop, modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().height(36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.SpaceBetween,
        ) {
            if (!collapsed) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(start = 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(ContinuousRoundedRectangle(8.dp))
                            .background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("music.note"),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text("MeluX", style = GlasmioTheme.typography.titleMedium, color = colors.content)
                }
            }
            IconAction(
                icon = MeluXIconResolver.resolve("sidebar.left"),
                contentDescription = if (collapsed) "展开侧边栏" else "收起侧边栏",
                onClick = onToggleCollapse,
                tint = colors.secondaryContent,
            )
        }

        Spacer(Modifier.height(14.dp))

        navItems.forEach { item ->
            NavRow(
                label = item.label,
                icon = item.icon,
                selected = item.destination == current,
                collapsed = collapsed,
                onClick = { navigator.root(item.destination) },
            )
            Spacer(Modifier.height(2.dp))
        }

        Spacer(Modifier.weight(1f))

        if (installed.size > 1) {
            SourceSwitcher(
                collapsed = collapsed,
                active = activeSource,
                onBounds = { switcherBounds = it },
                onClick = {
                    val anchor = switcherBounds ?: return@SourceSwitcher
                    overlay.showLiquidDropdown(
                        anchorBoundsInRoot = anchor,
                        items = installed.map { provider ->
                            LiquidMenuItem(
                                title = provider.displayName,
                                subtitle = provider.version,
                                selected = provider.id == activeSource?.id,
                                onClick = { onSelectSource(provider.id) },
                            )
                        },
                    )
                },
            )
            Spacer(Modifier.height(6.dp))
        }

        if (loginSupported) {
            AccountRow(
                collapsed = collapsed,
                account = account,
                lookup = accountLookup,
                onClick = onOpenLogin,
            )
        }
    }
}

@Composable
private fun NavRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = if (collapsed) 0.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) colors.accent else colors.secondaryContent,
            modifier = Modifier.size(17.dp),
        )
        if (!collapsed) {
            Text(
                text = label,
                style = GlasmioTheme.typography.bodyMedium,
                color = if (selected) colors.content else colors.secondaryContent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SourceSwitcher(
    collapsed: Boolean,
    active: ScriptMusicProvider?,
    onBounds: (Rect) -> Unit,
    onClick: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .background(colors.content.copy(alpha = 0.08f))
            .onGloballyPositioned { if (it.isAttached) onBounds(it.boundsInRoot()) }
            .clickable(onClick = onClick)
            .padding(horizontal = if (collapsed) 0.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve("waveform"),
            contentDescription = "切换音源",
            tint = colors.secondaryContent,
            modifier = Modifier.size(16.dp),
        )
        if (!collapsed) {
            Text(
                text = active?.displayName ?: "选择音源",
                style = GlasmioTheme.typography.bodyMedium,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = MeluXIconResolver.resolve("chevron.down"),
                contentDescription = null,
                tint = colors.tertiaryContent,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun AccountRow(
    collapsed: Boolean,
    account: SourceAccount?,
    lookup: AccountLookup,
    onClick: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .clickable(
                enabled = lookup !is AccountLookup.Loading,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = if (collapsed) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(10.dp),
    ) {
        if (account != null) {
            ArtworkImage(url = account.avatarUrl, size = 28.dp, corner = 14.dp,
                modifier = Modifier.semantics { contentDescription = "账号头像：${account.displayName}" })
        } else {
            Icon(
                imageVector = WindowsIcons.person,
                contentDescription = when (lookup) {
                    AccountLookup.Loading -> "正在检查账号状态"
                    is AccountLookup.Failed -> "账号状态获取失败，点击重试"
                    is AccountLookup.Loaded -> "登录"
                },
                tint = colors.secondaryContent,
                modifier = Modifier.size(18.dp),
            )
        }
        if (!collapsed) {
            Text(
                text = account?.displayName ?: when (lookup) {
                    AccountLookup.Loading -> "正在检查账号"
                    is AccountLookup.Failed -> "账号状态获取失败 · 点击重试"
                    is AccountLookup.Loaded -> "登录"
                },
                style = GlasmioTheme.typography.bodyMedium,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
