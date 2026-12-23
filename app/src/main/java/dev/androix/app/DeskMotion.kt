package dev.androix.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.roundToInt

internal val LocalDeskMotion = staticCompositionLocalOf { true }

@Composable
internal fun Modifier.pressFeedback(source: MutableInteractionSource): Modifier {
    if (!LocalDeskMotion.current) return this
    val down by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (down) .966f else 1f,
        spring(dampingRatio = .72f, stiffness = 650f), label = "Press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

private fun Float.phase(start: Float, end: Float) =
    FastOutSlowInEasing.transform(((this - start) / (end - start)).coerceIn(0f, 1f))

/** A single clock drives the mark and wordmark. No delay in initializing the workspace. */
@Composable
internal fun LaunchReveal(done: () -> Unit) {
    val timeline = remember { Animatable(0f) }
    val finish by rememberUpdatedState(done)
    LaunchedEffect(Unit) {
        timeline.animateTo(1f, tween(820, easing = LinearEasing))
        finish()
    }
    val scheme = MaterialTheme.colorScheme
    val light = scheme.background.luminance() > .5f
    val accent = if (light) scheme.primary else scheme.secondary
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = 1f - timeline.value.phase(.67f, 1f)
    }.background(scheme.background).clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
        onClickLabel = "Skip introduction", onClick = done
    ), contentAlignment = Alignment.Center) {
        Box(Modifier.size(340.dp).graphicsLayer {
            val bloom = timeline.value.phase(.02f, .73f)
            scaleX = .55f + bloom * .55f
            scaleY = scaleX
            alpha = bloom
        }.background(Brush.radialGradient(listOf(accent.copy(alpha = .2f), Color.Transparent))))
        Image(painterResource(R.drawable.debian_swirl), null, Modifier.size(152.dp).graphicsLayer {
            val p = timeline.value.phase(0f, .52f)
            rotationZ = (p - 1f) * 48f
            scaleX = lerp(.74f, 1f, p)
            scaleY = scaleX
            translationY = -28.dp.toPx() * timeline.value.phase(.1f, .5f)
        }, colorFilter = ColorFilter.tint(accent))
        Text("DroidDesk", color = scheme.onBackground, fontWeight = FontWeight.Bold,
            fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-1).sp,
            modifier = Modifier.graphicsLayer {
                val p = timeline.value.phase(.15f, .55f)
                alpha = p
                translationY = (54.dp.toPx() + 14.dp.toPx() * (1f - p))
            })
    }
}

private val tabs = listOf(Page.HOME, Page.DESKTOP, Page.SHELL, Page.SETTINGS)

@Composable
internal fun DeskTabs(active: Page, compact: Boolean, glass: Boolean, select: (Page) -> Unit) {
    val motion = LocalDeskMotion.current
    val selection = tabs.indexOf(active).coerceAtLeast(0).toFloat()
    val position = animateFloatAsState(selection, if (motion) spring(.84f, 440f) else snap(), label = "Tab position")
    val scheme = MaterialTheme.colorScheme
    val tint = if (glass) Ice else scheme.onSecondaryContainer
    val thumb = if (glass) Ice.copy(alpha = .16f) else scheme.secondaryContainer
    val radius = RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth().padding(if (compact) 4.dp else 6.dp)) {
        // Move one continuous highlight. Offset is relative so RTL follows tab order.
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(1f / tabs.size)
                .layout { measurable, constraints ->
                    val child = measurable.measure(constraints)
                    layout(child.width, child.height) {
                        child.placeRelative((position.value * child.width).roundToInt(), 0)
                    }
                }
                .graphicsLayer {
                    val stretch = abs(selection - position.value).coerceAtMost(1f)
                    scaleX = 1f + .11f * stretch
                    scaleY = 1f - .05f * stretch
                }.clip(radius).background(thumb)
                .then(if (!glass) Modifier else Modifier.border(.8.dp,
                    Brush.verticalGradient(listOf(Color.White.copy(.23f), Color.Transparent)), radius)))
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { item ->
                val chosen = item == active
                val interaction = remember { MutableInteractionSource() }
                val color by animateColorAsState(if (chosen) tint else if (glass) Color(0xFFB8BBC6) else scheme.onSurfaceVariant,
                    if (motion) tween(175) else snap(), label = "Tab tint")
                val scale = animateFloatAsState(if (chosen) 1.09f else 1f,
                    if (motion) spring(.58f, 520f) else snap(), label = "Tab icon")
                Column(Modifier.weight(1f).pressFeedback(interaction).clip(radius).selectable(
                    selected = chosen, role = Role.Tab, interactionSource = interaction, indication = null,
                    onClick = { select(item) }).heightIn(min = 48.dp)
                    .padding(vertical = if (compact) 0.dp else 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                    Icon(item.icon, if (compact) item.title else null, tint = color,
                        modifier = Modifier.size(22.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value })
                    if (!compact) Text(item.title, maxLines = 1, fontSize = 11.sp, lineHeight = 15.sp,
                        color = color, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}
