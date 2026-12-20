/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * UIKit / Glasmio navigation chrome for desktop: circular glass icon buttons, capsule buttons,
 * the navigation search bar, the iPad-style top tab capsule, and the docked planar sidebar with
 * its rows, section headers and inline search field.
 */

package io.github.lumine.melux.glasmio.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.glasmio.core.CapsuleShape
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.core.segmentedControlBackground
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.NavigationGlassMaterial
import io.github.lumine.melux.glasmio.render.sidebarGlassBackdrop

/**
 * UIKit's sidebar-to-tabs toggle. The tray outline and its top capsule are drawn from the exact
 * contour geometry rather than an approximate stroke, so the icon reads the same at every scale.
 */
@Composable
fun GlasmioSidebarToggleIcon(
    modifier: Modifier = Modifier,
    tint: Color = GlasmioTheme.colors.content,
) {
    val width = 25.26f
    val height = 19.78f
    Box(modifier.size(width.dp, height.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val scale = minOf(size.width / width, size.height / height)
            val dx = (size.width - width * scale) / 2f
            val dy = (size.height - height * scale) / 2f
            fun x(v: Float) = dx + v * scale
            fun y(v: Float) = dy + v * scale
            val bodyW = (23.43f - 1.82f) * scale
            val bodyH = (17.95f - 1.83f) * scale
            val corner = 4.2f * scale
            // Tray outline
            drawRoundRect(
                color = tint,
                topLeft = Offset(x(1.82f), y(1.83f)),
                size = androidx.compose.ui.geometry.Size(bodyW, bodyH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.55f * scale),
            )
            // Top capsule bar that reads as the collapsed sidebar
            drawRoundRect(
                color = tint,
                topLeft = Offset(x(7.28f), y(3.79f)),
                size = androidx.compose.ui.geometry.Size((17.98f - 7.28f) * scale, 1.34f * scale),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.67f * scale, 0.67f * scale),
            )
        }
    }
}

/** UIKit bar-button: a circular Liquid Glass surface that lifts under the pointer. */
@Composable
fun GlasmioIconButton(
    backdrop: LayerBackdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 44.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val lift by animateFloatAsState(
        targetValue = when {
            pressed -> 0.90f
            hovered -> 1.04f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
    )
    GlassSurface(
        backdrop = backdrop,
        shape = CircleShape,
        style = defaultLiquidGlassStyle(isDark = colors.isDark, material = NavigationGlassMaterial.RegularMedium),
        contentColor = colors.content,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = lift
                scaleY = lift
                alpha = if (enabled) 1f else 0.42f
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center, content = content)
    }
}

/** UIKit filled/plain capsule button used by "Play All", "Shuffle" and sheet confirmations. */
@Composable
fun GlasmioButton(
    backdrop: LayerBackdrop,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbolName: String? = null,
    prominent: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 48.dp,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
    )
    val foreground = if (prominent) Color.White else colors.content
    val surface =
        if (prominent) colors.accent.copy(alpha = if (colors.isDark) 0.86f else 0.92f)
        else colors.content.copy(alpha = 0.09f)

    Row(
        modifier = modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CapsuleShape())
            .background(surface)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        if (symbolName != null) {
            Icon(
                imageVector = MeluXIconResolver.resolve(symbolName),
                contentDescription = null,
                tint = if (enabled) foreground else foreground.copy(alpha = 0.5f),
                modifier = Modifier.size(17.dp),
            )
        }
        Text(
            text = text,
            style = IosTypography.headline,
            color = if (enabled) foreground else foreground.copy(alpha = 0.5f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * iOS navigation search control: a flat segmented track that becomes navigation glass on focus and
 * yields width to a trailing close button instead of jumping between two fixed layouts.
 */
@Composable
fun GlasmioSearchBar(
    backdrop: LayerBackdrop,
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String = "搜索",
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onActiveChange: (Boolean) -> Unit = {},
    onSearch: (String) -> Unit = {},
    onClear: () -> Unit = { onQueryChange("") },
    enabled: Boolean = true,
) {
    val colors = GlasmioTheme.colors
    val focusManager = LocalFocusManager.current

    Row(
        modifier = modifier.height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(48.dp)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CapsuleShape())
                    .background(colors.segmentedControlBackground),
            )
            if (active) {
                GlassSurface(
                    backdrop = backdrop,
                    shape = CapsuleShape(),
                    style = defaultLiquidGlassStyle(isDark = colors.isDark, material = NavigationGlassMaterial.RegularMedium),
                    modifier = Modifier.fillMaxSize(),
                ) {}
            }
            Row(
                Modifier.fillMaxSize().padding(start = 12.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("magnifyingglass"),
                    contentDescription = null,
                    tint = colors.content.copy(alpha = if (enabled) 0.9f else 0.4f),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = IosTypography.body,
                            color = colors.tertiaryContent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            onQueryChange(it)
                            if (it.isNotEmpty()) onActiveChange(true)
                        },
                        singleLine = true,
                        enabled = enabled,
                        textStyle = IosTypography.body.copy(color = colors.content),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { if (it.isFocused) onActiveChange(true) }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (event.key == Key.Enter) {
                                    onSearch(query)
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClear,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("xmark.circle.fill"),
                            contentDescription = "清空",
                            tint = colors.tertiaryContent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        if (active) {
            Spacer(Modifier.width(10.dp))
            GlasmioIconButton(
                backdrop = backdrop,
                onClick = {
                    focusManager.clearFocus()
                    onActiveChange(false)
                },
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("xmark"),
                    contentDescription = "取消",
                    tint = colors.content,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** One tab in the adaptive top tab capsule. */
data class GlasmioTabItem<T>(
    val key: T,
    val label: String,
    val symbolName: String,
)

/**
 * iPad-style content-sized top tab bar: navigation glass capsule, optional sidebar toggle on the
 * leading edge, capsule selection indicator, and a trailing search action.
 */
@Composable
fun <T> GlasmioTabBar(
    backdrop: LayerBackdrop,
    items: List<GlasmioTabItem<T>>,
    selectedKey: T,
    onSelected: (T) -> Unit,
    onSearchClick: () -> Unit,
    searchSelected: Boolean = false,
    searchLabel: String = "搜索",
    onSidebarToggle: (() -> Unit)? = null,
    sidebarToggleLabel: String = "展开侧边栏",
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val selectedIndex = items.indexOfFirst { it.key == selectedKey }
    val indicatorIndex by animateFloatAsState(
        targetValue = if (selectedIndex < 0) items.size.toFloat() else selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
    )

    GlassSurface(
        backdrop = backdrop,
        shape = CapsuleShape(),
        style = defaultLiquidGlassStyle(isDark = colors.isDark, material = NavigationGlassMaterial.RegularLarge),
        modifier = modifier.height(44.dp),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onSidebarToggle != null) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onSidebarToggle,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    GlasmioSidebarToggleIcon(
                        modifier = Modifier.size(20.dp),
                        tint = colors.content,
                    )
                }
                Spacer(Modifier.width(2.dp))
            }

            BoxWithConstraintsCompat { widthDp ->
                val cellCount = items.size
                val cellWidth = widthDp / cellCount
                Box(Modifier.fillMaxHeight().width(widthDp).padding(vertical = 4.dp)) {
                    Box(
                        Modifier
                            .width(cellWidth)
                            .fillMaxHeight()
                            .graphicsLayer { translationX = indicatorIndex * cellWidth.toPx() }
                            .clip(CapsuleShape())
                            .background(colors.content.copy(alpha = if (colors.isDark) 0.16f else 0.10f)),
                    )
                    Row(Modifier.fillMaxSize()) {
                        items.forEach { item ->
                            val selected = item.key == selectedKey
                            Row(
                                Modifier
                                    .width(cellWidth)
                                    .fillMaxHeight()
                                    .clip(CapsuleShape())
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { onSelected(item.key) },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            ) {
                                Icon(
                                    imageVector = MeluXIconResolver.resolve(item.symbolName),
                                    contentDescription = null,
                                    tint = if (selected) colors.content else colors.secondaryContent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = item.label,
                                    style = IosTypography.subheadline.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (selected) colors.content else colors.secondaryContent,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Box(
                Modifier
                    .size(36.dp)
                    .clip(CapsuleShape())
                    .background(
                        if (searchSelected) colors.content.copy(alpha = if (colors.isDark) 0.16f else 0.10f)
                        else Color.Transparent,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onSearchClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("magnifyingglass"),
                    contentDescription = searchLabel,
                    tint = if (searchSelected) colors.content else colors.secondaryContent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Small intrinsic-width helper so tab cells can be sized from the bar's own measure pass. */
@Composable
private fun BoxWithConstraintsCompat(content: @Composable (widthDp: Dp) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints {
        content(maxWidth)
    }
}

/**
 * Docked UIKit sidebar: a full-height planar frosted column whose only optical flourish is the
 * mirrored, progressively blurred extension of the content it sits beside.
 */
@Composable
fun GlasmioSidebar(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    mirrorEdgeEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = GlasmioTheme.colors.isDark
    Column(
        modifier = modifier
            .sidebarGlassBackdrop(
                backdrop = backdrop,
                shape = RectangleShape,
                isDark = isDark,
                mirrorEdgeEnabled = mirrorEdgeEnabled,
                isLeftSidebar = true,
                planar = true,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        content = content,
    )
}

@Composable
fun GlasmioSidebarToolbar(
    modifier: Modifier = Modifier,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(62.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, content = leading)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = trailing,
        )
    }
}

/**
 * A sidebar destination row. Selected fill is a content-tinted capsule, while the symbol keeps the
 * accent colour in both states — the unmistakable UIKit sidebar signature.
 */
@Composable
fun GlasmioSidebarRow(
    title: String,
    symbolName: String,
    selected: Boolean = false,
    detail: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val background = when {
        selected -> colors.content.copy(alpha = 0.10f)
        hovered -> colors.content.copy(alpha = 0.05f)
        else -> Color.Transparent
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(CapsuleShape())
            .background(background)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
            Icon(
                imageVector = MeluXIconResolver.resolve(symbolName),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = IosTypography.body,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = IosTypography.body,
                color = colors.secondaryContent,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
fun GlasmioSidebarSectionHeader(
    title: String,
    expanded: Boolean = true,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    detail: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .then(
                if (onExpandedChange != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onExpandedChange(!expanded) }
                } else {
                    Modifier
                },
            )
            .padding(start = 10.dp, end = 14.dp, top = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = IosTypography.subheadline.copy(fontWeight = FontWeight.SemiBold),
            color = colors.secondaryContent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = IosTypography.subheadline,
                color = colors.secondaryContent,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (onExpandedChange != null) {
            Icon(
                imageVector = MeluXIconResolver.resolve(if (expanded) "chevron.down" else "chevron.forward"),
                contentDescription = null,
                tint = colors.secondaryContent,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** Compact inline search field pinned under the sidebar toolbar. */
@Composable
fun GlasmioSidebarSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (() -> Unit)? = null,
    placeholder: String = "搜索",
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 12.dp)
            .heightIn(min = 38.dp)
            .clip(CapsuleShape())
            .background(colors.segmentedControlBackground)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve("magnifyingglass"),
            contentDescription = null,
            tint = colors.secondaryContent,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    style = IosTypography.subheadline,
                    color = colors.tertiaryContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = IosTypography.subheadline.copy(color = colors.content),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onFocus?.invoke() }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (event.key == Key.Enter) {
                            onSearch?.invoke()
                            true
                        } else {
                            false
                        }
                    },
            )
        }
    }
}
