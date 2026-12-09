package com.moneflect.app.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.moneflect.app.ui.theme.MoneflectThemeTokens
import kotlin.math.roundToInt

private const val SLIDE_DURATION_MS = 220
private const val SHRINK_DURATION_MS = 85
private const val EXPAND_DURATION_MS = 135
private const val SHRINK_TARGET_SCALE = 0.94f

@Composable
fun AnimatedPillBar(
    destinations: List<PrimaryDestination>,
    selectedDestination: PrimaryDestination,
    onSelect: (PrimaryDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (destinations.isEmpty()) return

    val extendedColors = MoneflectThemeTokens.extendedColors
    val reducedMotion = MoneflectThemeTokens.isReducedMotion
    val selectedIndex = destinations.indexOf(selectedDestination).coerceAtLeast(0)

    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else SLIDE_DURATION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "pillIndicatorIndex",
    )

    val pillScale = remember { Animatable(1f) }
    var previousIndex by remember { mutableIntStateOf(selectedIndex) }

    LaunchedEffect(selectedIndex, reducedMotion) {
        if (reducedMotion) {
            pillScale.snapTo(1f)
            previousIndex = selectedIndex
            return@LaunchedEffect
        }
        if (previousIndex != selectedIndex) {
            previousIndex = selectedIndex
            pillScale.animateTo(
                targetValue = SHRINK_TARGET_SCALE,
                animationSpec = tween(
                    durationMillis = SHRINK_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
            pillScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = EXPAND_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = extendedColors.pillBarContainer,
            shape = CircleShape,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val tabWidth = maxWidth / destinations.size

                // Sliding white active pill with subtle shrink-then-expand (no overshoot)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (animatedIndex * tabWidth.toPx()).roundToInt(),
                                y = 0,
                            )
                        }
                        .width(tabWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val scale = if (reducedMotion) 1f else pillScale.value
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(CircleShape)
                        .background(extendedColors.pillActiveIndicator),
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    destinations.forEach { destination ->
                        val isSelected = destination == selectedDestination
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                extendedColors.pillActiveContent
                            } else {
                                extendedColors.pillInactiveContent
                            },
                            animationSpec = tween(
                                durationMillis = if (reducedMotion) 0 else SLIDE_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                            label = "pillTabColor_${destination.route}",
                        )
                        val interactionSource = remember { MutableInteractionSource() }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .semantics { selected = isSelected }
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelect(destination) },
                                )
                                .graphicsLayer {
                                    if (isSelected && !reducedMotion) {
                                        scaleX = pillScale.value
                                        scaleY = pillScale.value
                                    }
                                },
                        ) {
                            Icon(
                                imageVector = if (isSelected) {
                                    destination.selectedIcon
                                } else {
                                    destination.unselectedIcon
                                },
                                contentDescription = destination.label,
                                tint = contentColor,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = destination.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
