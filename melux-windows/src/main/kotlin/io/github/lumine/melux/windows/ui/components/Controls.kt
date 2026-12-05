package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme

/** Clickable items always read as icon + text; the shape stays quiet. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prominent: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = GlasmioTheme.colors
    val foreground = when {
        !enabled -> colors.tertiaryContent
        prominent -> Color.White
        destructive -> colors.destructive
        else -> colors.content
    }
    val background = when {
        !enabled -> colors.content.copy(alpha = 0.05f)
        prominent -> colors.accent.copy(alpha = 0.88f)
        destructive -> colors.destructive.copy(alpha = 0.14f)
        else -> colors.content.copy(alpha = 0.09f)
    }
    Row(
        modifier = modifier
            .height(36.dp)
            .defaultMinSize(minWidth = 36.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(16.dp))
        }
        Text(text, style = GlasmioTheme.typography.labelLarge, color = foreground, maxLines = 1)
    }
}

@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = GlasmioTheme.colors.content,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else GlasmioTheme.colors.tertiaryContent,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    secret: Boolean = false,
    singleLine: Boolean = true,
    onSubmit: (() -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(ContinuousRoundedRectangle(12.dp))
            .background(colors.content.copy(alpha = if (colors.isDark) 0.08f else 0.06f))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = colors.secondaryContent, modifier = Modifier.size(16.dp))
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, style = GlasmioTheme.typography.bodyMedium, color = colors.tertiaryContent, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = GlasmioTheme.typography.bodyMedium.copy(color = colors.content),
                cursorBrush = SolidColor(colors.accent),
                interactionSource = interactionSource,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                    imeAction = if (onSubmit != null) ImeAction.Done else ImeAction.Search,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = { onSubmit?.invoke() },
                    onSearch = { onSubmit?.invoke() },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
