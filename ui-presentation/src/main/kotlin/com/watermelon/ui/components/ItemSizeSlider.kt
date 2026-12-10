package com.watermelon.ui.components

import com.watermelon.ui.R
import androidx.compose.ui.res.stringResource
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonShapes

/**
 * Compact five-step size control for library/folder browsing.
 * The endpoints communicate the scale visually; there are deliberately no S/M/L labels.
 */
@Composable
fun ItemSizeSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    @DrawableRes leadingIcon: Int = WatermelonIcons.VideoLibrary,
    @DrawableRes trailingIcon: Int = WatermelonIcons.VideoLibrary,
    valueDescription: String? = null,
    modifier: Modifier = Modifier
) {
    var dragValue by remember { mutableFloatStateOf(value.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value, dragging) {
        if (!dragging) dragValue = value.toFloat()
    }
    Row(
        modifier = modifier
            .clip(WatermelonShapes.control)
            .background(WatermelonGlass.controlSurface())
            .border(1.dp, WatermelonGlass.borderColor(), WatermelonShapes.control)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = androidx.compose.ui.res.painterResource(leadingIcon),
            contentDescription = stringResource(R.string.cd_smaller_items),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        val itemSizeDescription = valueDescription?.let {
            stringResource(R.string.cd_item_size, it)
        }
        Slider(
            value = dragValue.coerceIn(0f, 4f),
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                onValueChange(dragValue.roundToInt().coerceIn(0, 4))
                dragging = false
            },
            valueRange = 0f..4f,
            steps = 0,
            modifier = Modifier
                .weight(1f)
                .then(
                    itemSizeDescription?.let { description ->
                        Modifier.semantics { contentDescription = description }
                    } ?: Modifier
                )
        )
        Icon(
            painter = androidx.compose.ui.res.painterResource(trailingIcon),
            contentDescription = stringResource(R.string.cd_larger_items),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(26.dp)
        )
    }
}
