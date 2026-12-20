/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Pinned page chrome: a collapsing large title that hands over to a glass toolbar, a progressive
 * backdrop blur under it, the circular back button, and the page's trailing actions.
 */

package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.glasmio.components.GlasmioIconButton
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.progressiveBlurBackdrop
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.lumine.melux.source.script.ScriptMusicProvider

/** Height used by every pinned page toolbar. */
val PinnedToolbarHeight = 64.dp

/**
 * Hosts a page under the collapsing large title. [scrollOffsetPx] is how far the page's own list has
 * scrolled: the large title fades away while the compact toolbar title fades in.
 */
@Composable
fun MeluXPinnedPage(
    title: String,
    backdrop: LayerBackdrop,
    scrollOffsetPx: () -> Float,
    modifier: Modifier = Modifier,
    canGoBack: Boolean = false,
    onBack: () -> Unit = {},
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    background: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.(contentInsets: ContentInsets) -> Unit,
) {
    val colors = GlasmioTheme.colors
    val collapseDistance = with(LocalDensity.current) { 48.dp.toPx() }
    val collapse = (scrollOffsetPx() / collapseDistance).coerceIn(0f, 1f)
    val insets = LocalContentInsets.current

    Box(modifier.fillMaxSize()) {
        val backgroundContent = background
        if (backgroundContent != null) {
            Box(Modifier.fillMaxSize()) { backgroundContent() }
        }

        content(insets.copy(top = insets.top + PinnedToolbarHeight))

        // The captured layer holds page material only, so blurring it here is safe; the rolling
        // content above fades out through the gradient underneath.
        Box(
            Modifier
                .fillMaxWidth()
                .height(PinnedToolbarHeight + 26.dp)
                .align(Alignment.TopCenter)
                .progressiveBlurBackdrop(
                    backdrop = backdrop,
                    topBlurHeight = PinnedToolbarHeight + 20.dp,
                    maxRadius = 9.dp,
                ) { collapse },
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(PinnedToolbarHeight + 26.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        0f to colors.groupedBackground.copy(alpha = 0.88f + 0.10f * collapse),
                        0.70f to colors.groupedBackground.copy(alpha = 0.52f * collapse),
                        1f to Color.Transparent,
                    ),
                ),
        )

        Row(
            Modifier
                .fillMaxWidth()
                .height(PinnedToolbarHeight)
                .padding(start = 16.dp, end = 12.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canGoBack) {
                GlasmioIconButton(backdrop = backdrop, onClick = onBack, size = 40.dp) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("chevron.backward"),
                        contentDescription = "返回",
                        tint = colors.content,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            val leadingContent = leading
            if (leadingContent != null) {
                leadingContent()
                Spacer(Modifier.width(10.dp))
            }

            Text(
                text = title,
                style = IosTypography.headline,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .alpha(collapse)
                    .graphicsLayer {
                        val s = 0.94f + 0.06f * collapse
                        scaleX = s
                        scaleY = s
                    },
            )

            // Window caption buttons live at the trailing edge, so page actions stop short of them.
            Row(
                modifier = Modifier.padding(end = 132.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                trailing?.invoke()
            }
        }
    }
}

/** Large title block a page places at the top of its own scrollable content. */
@Composable
fun LargePageTitle(
    title: String,
    scrollOffsetPx: () -> Float,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val collapse = (scrollOffsetPx() / 320f).coerceIn(0f, 1f)
    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = 1f - collapse * 1.6f
                translationY = -collapse * 10.dp.toPx()
                val s = 1f - 0.05f * collapse
                scaleX = s
                scaleY = s
            },
    ) {
        Text(
            text = title,
            style = IosTypography.largeTitle,
            color = GlasmioTheme.colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = IosTypography.subheadline,
                color = GlasmioTheme.colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Trailing toolbar action: a liquid dropdown over the installed sources. */
@Composable
fun SourceToolbarButton(
    backdrop: LayerBackdrop,
    sources: List<ScriptMusicProvider>,
    activeId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sources.size <= 1) return
    val overlay = LocalGlasmioOverlayController.current
    val anchor = remember { mutableStateOf(Rect.Zero) }
    GlasmioIconButton(
        backdrop = backdrop,
        onClick = {
            overlay.showLiquidDropdown(
                anchorBoundsInRoot = anchor.value,
                width = 238.dp,
                items = sources.map { source ->
                    LiquidMenuItem(
                        title = source.displayName,
                        subtitle = source.version,
                        symbolName = "waveform",
                        selected = source.id == activeId,
                        onClick = { onSelect(source.id) },
                    )
                },
            )
        },
        size = 40.dp,
        modifier = modifier.onGloballyPositioned {
            if (it.isAttached) anchor.value = it.boundsInRoot()
        },
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve("music.note.list"),
            contentDescription = "切换音源",
            tint = GlasmioTheme.colors.content,
            modifier = Modifier.size(17.dp),
        )
    }
}

/** Circular account button: avatar when signed in, person glyph otherwise. */
@Composable
fun ProfileToolbarButton(
    backdrop: LayerBackdrop,
    account: SourceAccount?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlasmioIconButton(backdrop = backdrop, onClick = onClick, size = 40.dp, modifier = modifier) {
        if (account?.avatarUrl.isNullOrBlank()) {
            Icon(
                imageVector = MeluXIconResolver.resolve("person.crop.circle"),
                contentDescription = account?.displayName ?: "登录",
                tint = GlasmioTheme.colors.content,
                modifier = Modifier.size(20.dp),
            )
        } else {
            ArtworkImage(url = account.avatarUrl, size = 32.dp, corner = 16.dp)
        }
    }
}
