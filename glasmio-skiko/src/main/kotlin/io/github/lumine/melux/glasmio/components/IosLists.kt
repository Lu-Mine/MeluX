/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * iOS inset-grouped list cards and standard rows, ported from upstream Glasmio IosLists.kt.
 */

package io.github.lumine.melux.glasmio.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.LocalGlassContentColor
import io.github.lumine.melux.glasmio.core.MeluXIconResolver

/** True inside a framed group so only boundary rows suppress their top separator. */
private val LocalGroupedListIndex = compositionLocalOf<Int?> { null }
private val LocalGroupedListCount = staticCompositionLocalOf { 0 }
private val LocalMergedGlassCards = staticCompositionLocalOf { false }

/** Figma-style grouped-list container: one `26.dp` continuous card holding ordinary rows. */
@Composable
fun GlasmioGroupedList(
    modifier: Modifier = Modifier,
    framed: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = GlasmioTheme.colors
    val shape = ContinuousRoundedRectangle(26.dp)
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (framed) {
                    Modifier
                        .clip(shape)
                        .background(colors.elevatedBackground.copy(alpha = 0.96f), shape)
                } else {
                    Modifier
                },
            ),
    ) {
        CompositionLocalProvider(
            LocalMergedGlassCards provides true,
            LocalGlassContentColor provides colors.content,
            LocalContentColor provides colors.content,
        ) {
            content()
        }
    }
}

/**
 * Apple's 52dp regular row and 68dp title/subtitle row.
 * Separators stay inside the row's own bounds so virtualized lists can reuse it.
 */
@Composable
fun GlasmioListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    detail: String? = null,
    systemName: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    showDisclosure: Boolean = onClick != null && trailing == null,
    titleColor: Color = Color.Unspecified,
) {
    val colors = GlasmioTheme.colors
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier
            .fillMaxWidth()
            .height(if (subtitle == null) 52.dp else 68.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = null,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            Box(Modifier) { it() }
            Spacer(Modifier.width(12.dp))
        }
        systemName?.let {
            Icon(
                imageVector = MeluXIconResolver.resolve(it),
                contentDescription = null,
                tint = colors.accent.copy(alpha = alpha),
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
        }
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .drawBehind {
                    if (!showTopSeparator) return@drawBehind
                    drawLine(
                        color = colors.separator,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = 1f,
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = IosTypography.body,
                    color = if (titleColor == Color.Unspecified) colors.content.copy(alpha = alpha) else titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(
                        text = it,
                        style = IosTypography.subheadline,
                        color = colors.secondaryContent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                detail?.let {
                    Text(
                        text = it,
                        style = IosTypography.body,
                        color = colors.secondaryContent,
                        maxLines = 1,
                    )
                }
                trailing?.invoke()
                if (showDisclosure) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("chevron.forward"),
                        contentDescription = null,
                        tint = colors.tertiaryContent,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/** A standalone iOS card, used by settings groups where rows are custom composables. */
@Composable
fun GlasmioCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = GlasmioTheme.colors
    val shape = ContinuousRoundedRectangle(26.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.elevatedBackground.copy(alpha = 0.96f), shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = null, indication = null, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        content = content,
    )
}

/** Section caption above a grouped card, matching iOS Inset Grouped spacing. */
@Composable
fun GlasmioGroupedListHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = IosTypography.subheadline,
        color = GlasmioTheme.colors.secondaryContent,
        modifier = modifier.padding(start = 16.dp, top = 4.dp, bottom = 6.dp),
    )
}

/** Footer caption below a grouped card. */
@Composable
fun GlasmioGroupedListFooter(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = IosTypography.footnote,
        color = GlasmioTheme.colors.tertiaryContent,
        modifier = modifier.padding(start = 16.dp, top = 6.dp),
    )
}
