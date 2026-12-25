package com.forgegrid.cliptag.ui.motion

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.ui.theme.ClipTagTokens
import kotlinx.coroutines.delay

/**
 * Root composition local controlling whether motion effects are reduced/instant.
 * Automatically honors Android's ANIMATOR_DURATION_SCALE == 0f AND the in-app Reduce Motion toggle.
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

object ClipTagMotion {
    const val SCREEN_TRANSITION_MS = 240
    const val STAGGER_STEP_MS = 35L
    const val MAX_STAGGER_ITEMS = 10
    const val CHECKMARK_DRAW_MS = 500
    const val PROGRESS_RING_MS = 280

    val EaseOutCubic = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

    fun bounceSpring() = spring<Float>(
        dampingRatio = 0.65f,
        stiffness = 500f
    )

    fun liftSpring() = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = 460f
    )
}

@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Purely visual staggered cascade entrance (fade-in + 16.dp slide-up, 35ms stagger).
 * Capped strictly to the first 10 visible items per screen visit so scrolling 3,000+ rows stays 60 FPS!
 * Uses ONLY `graphicsLayer` properties (`alpha`, `translationY`).
 */
fun Modifier.staggeredEntrance(
    index: Int,
    itemKey: String,
    animatedKeys: MutableSet<String>
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val shouldAnimate = !reduceMotion && index in 0 until ClipTagMotion.MAX_STAGGER_ITEMS && !animatedKeys.contains(itemKey)
    val slidePx = with(LocalDensity.current) { 16.dp.toPx() }

    val alphaAnim = remember(itemKey) { Animatable(if (shouldAnimate) 0f else 1f) }
    val offsetAnim = remember(itemKey) { Animatable(if (shouldAnimate) slidePx else 0f) }

    LaunchedEffect(itemKey, reduceMotion) {
        if (reduceMotion) {
            alphaAnim.snapTo(1f)
            offsetAnim.snapTo(0f)
            animatedKeys.add(itemKey)
        } else if (shouldAnimate) {
            animatedKeys.add(itemKey)
            val delayMs = (index * ClipTagMotion.STAGGER_STEP_MS).coerceAtMost(350L)
            if (delayMs > 0L) delay(delayMs)
            alphaAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = ClipTagMotion.EaseOutCubic)
            )
        }
    }

    LaunchedEffect(itemKey, shouldAnimate) {
        if (shouldAnimate && !reduceMotion) {
            val delayMs = (index * ClipTagMotion.STAGGER_STEP_MS).coerceAtMost(350L)
            if (delayMs > 0L) delay(delayMs)
            offsetAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 260, easing = ClipTagMotion.EaseOutCubic)
            )
        }
    }

    this.graphicsLayer {
        alpha = alphaAnim.value
        translationY = offsetAnim.value
    }
}

/**
 * Purely visual press-bounce modifier (`spring(0.65f, 500f)` scaling to `0.96f`–`0.97f` on press).
 * ZERO haptics / ZERO vibration.
 */
fun Modifier.springBounceClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
    onClick: () -> Unit
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !reduceMotion) pressedScale else 1f,
        animationSpec = ClipTagMotion.bounceSpring(),
        label = "spring_bounce_scale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = androidx.compose.material3.ripple(),
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * Purely visual press scale modifier for Material Buttons / Surfaces that manage their own click handler.
 */
@Composable
fun rememberVisualBounceScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.965f
): Float {
    val reduceMotion = LocalReduceMotion.current
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) pressedScale else 1f,
        animationSpec = ClipTagMotion.bounceSpring(),
        label = "visual_bounce_scale"
    )
    return scale
}

/**
 * Smooth vertical slide + fade rolling counter text for dynamic numbers and selection summaries.
 */
@Composable
fun RollingCounterText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val reduceMotion = LocalReduceMotion.current
    if (reduceMotion) {
        Text(
            text = text,
            modifier = modifier,
            style = style,
            color = color,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow
        )
    } else {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (slideInVertically(tween(200, easing = ClipTagMotion.EaseOutCubic)) { it / 2 } +
                    fadeIn(tween(180))) togetherWith
                    (slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { -it / 2 } +
                        fadeOut(tween(130)))
            },
            modifier = modifier,
            label = "rolling_counter"
        ) { target ->
            Text(
                text = target,
                style = style,
                color = color,
                textAlign = textAlign,
                maxLines = maxLines,
                overflow = overflow
            )
        }
    }
}

/**
 * Cross-fades and gently flashes preview target filenames when naming parameters change.
 */
@Composable
fun MorphPreviewText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    normalColor: Color = MaterialTheme.colorScheme.primary,
    flashColor: Color = ClipTagTokens.colors.amber
) {
    val reduceMotion = LocalReduceMotion.current
    var flashing by remember { mutableStateOf(false) }

    LaunchedEffect(text, reduceMotion) {
        if (!reduceMotion) {
            flashing = true
            delay(180)
            flashing = false
        }
    }

    val color by animateColorAsState(
        targetValue = if (flashing && !reduceMotion) flashColor else normalColor,
        animationSpec = tween(durationMillis = 220),
        label = "morph_preview_color"
    )

    if (reduceMotion) {
        Text(
            text = text,
            style = style,
            color = normalColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier
        )
    } else {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                fadeIn(tween(170, easing = ClipTagMotion.EaseOutCubic)) togetherWith
                    fadeOut(tween(120))
            },
            modifier = modifier,
            label = "morph_preview_text"
        ) { value ->
            Text(
                text = value,
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Single shared shimmer translation value (no per-card infinite timers, zero blur).
 */
@Composable
fun rememberSharedShimmerProgress(): Float {
    val reduceMotion = LocalReduceMotion.current
    if (reduceMotion) return 0f
    val transition = rememberInfiniteTransition(label = "shared_shimmer")
    val progress by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_progress"
    )
    return progress
}

@Composable
fun ShimmerBox(
    shimmerProgress: Float,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp
) {
    val reduceMotion = LocalReduceMotion.current
    val baseColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val highlightColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)

    val bgModifier = if (reduceMotion) {
        Modifier.background(baseColor)
    } else {
        val brush = Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(x = shimmerProgress * 600f - 220f, y = 0f),
            end = Offset(x = shimmerProgress * 600f + 220f, y = 120f)
        )
        Modifier.background(brush)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .then(bgModifier)
    )
}

@Composable
fun ShimmerFolderScanSkeleton(
    modifier: Modifier = Modifier,
    rowCount: Int = 8
) {
    val progress = rememberSharedShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        repeat(rowCount) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, ClipTagTokens.colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShimmerBox(
                        shimmerProgress = progress,
                        cornerRadius = 10.dp,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ShimmerBox(
                            shimmerProgress = progress,
                            cornerRadius = 6.dp,
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .height(14.dp)
                        )
                        ShimmerBox(
                            shimmerProgress = progress,
                            cornerRadius = 6.dp,
                            modifier = Modifier
                                .fillMaxWidth(0.32f)
                                .height(10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    ShimmerBox(
                        shimmerProgress = progress,
                        cornerRadius = 6.dp,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * Animated #0CB576 circle + PathMeasure white checkmark stroke-draw (`500ms`) for FinishedScreen.
 */
@Composable
fun AnimatedCheckmarkCircle(
    size: Dp = 116.dp,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    var started by remember { mutableStateOf(reduceMotion) }
    val circleScale by animateFloatAsState(
        targetValue = if (started) 1f else 0.55f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
        label = "done_circle_scale"
    )
    val checkProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        started = true
        if (reduceMotion) {
            checkProgress.snapTo(1f)
        } else {
            delay(110)
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = ClipTagMotion.CHECKMARK_DRAW_MS,
                    easing = ClipTagMotion.EaseOutCubic
                )
            )
        }
    }

    val circleColor = ClipTagTokens.colors.success

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = circleScale
                scaleY = circleScale
            }
            .clip(CircleShape)
            .background(circleColor),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.56f)) {
            val fullPath = Path().apply {
                moveTo(this@Canvas.size.width * 0.16f, this@Canvas.size.height * 0.52f)
                lineTo(this@Canvas.size.width * 0.41f, this@Canvas.size.height * 0.76f)
                lineTo(this@Canvas.size.width * 0.85f, this@Canvas.size.height * 0.28f)
            }
            val drawPath = Path()
            PathMeasure().apply {
                setPath(fullPath, false)
                getSegment(0f, length * checkProgress.value, drawPath, true)
            }
            drawPath(
                path = drawPath,
                color = Color.White,
                style = Stroke(
                    width = 9.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

/**
 * Compact floating progress pill shown above BottomNavBar when a batch runs in the background.
 * Tap returns smoothly to the Processing screen.
 */
@Composable
fun MiniFloatingProgressPill(
    doneCount: Int,
    totalCount: Int,
    progressFraction: Float,
    speedEtaLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val percent = (progressFraction.coerceIn(0f, 1f) * 100f).toInt()
    val speedPart = speedEtaLabel.substringBefore(" •").takeIf { it.isNotBlank() }
    val statusText = if (speedPart != null) {
        "$percent% • $speedPart"
    } else {
        "$doneCount / $totalCount • $percent%"
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
        modifier = modifier
            .height(48.dp)
            .springBounceClick(pressedScale = 0.96f, onClick = onClick)
            .testTag("mini_progress_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                progress = { progressFraction.coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = ClipTagTokens.colors.progressTrack,
                strokeWidth = 3.dp,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "Processing",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            RollingCounterText(
                text = statusText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
