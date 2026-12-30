/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.typing
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors

/**
 * The search field: a 52dp capsule with a magnifier that never moves. It has no border at rest;
 * the edge appears while the caret is in it.
 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Songs, artists, albums",
    onClear: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    loading: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val source = rememberInteraction()
    val focused by source.collectIsFocusedAsState()
    val edge by animateColorAsState(
        targetValue = if (focused) ValenColors.Primary.copy(alpha = 0.62f) else ValenColors.GlassEdge.copy(alpha = 0f),
        animationSpec = Motion.standard(),
        label = "searchEdge",
    )
    val fill by animateColorAsState(
        targetValue = if (focused) ValenColors.Surface2 else ValenColors.Fill,
        animationSpec = Motion.press(),
        label = "searchFill",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) ValenColors.Primary else ValenColors.Text2,
        animationSpec = Motion.standard(),
        label = "searchIconTint",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (focused && !reduced) Motion.SearchFocusIconScale else 1f,
        animationSpec = if (reduced) Motion.fade() else Motion.squish(),
        label = "searchIconScale",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .typing()
            .clip(Radii.pillShape)
            .background(fill)
            .border(1.dp, edge, Radii.pillShape)
            .padding(start = Space.step5, end = Space.step1, top = Space.step1, bottom = Space.step1),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
        )
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ValenColors.Text3,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = ValenColors.Text),
                cursorBrush = SolidColor(ValenColors.Text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboard?.hide()
                        focusManager.clearFocus()
                    },
                ),
                interactionSource = source,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            )
        }
        AnimatedVisibility(
            visible = loading,
            enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.press()) + scaleIn(Motion.squish(), initialScale = 0.6f),
            exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.6f),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(32.dp),
            ) {
                LiquidWait(modifier = Modifier.size(18.dp))
            }
        }
        AnimatedVisibility(
            visible = value.isNotEmpty() && onClear != null,
            enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.press()) + scaleIn(Motion.squish(), initialScale = 0.6f),
            exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.6f),
        ) {
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Clear search",
                onClick = { onClear?.invoke() },
                iconSize = 20.dp,
            )
        }
    }
}
