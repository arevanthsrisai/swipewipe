package com.swipewipe.feature.clean

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.ui.components.ReviewMark
import com.swipewipe.core.ui.components.ReviewStamp
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val BASE_DISTANCE_FRACTION = 0.32f
private const val BASE_UP_DISTANCE_FRACTION = 0.24f
private const val BASE_VELOCITY_PX_PER_SECOND = 950f

/**
 * A swipe card with integrated pinch arbitration. Once a second pointer participates, that
 * gesture can never commit a review decision. While zoomed, one-finger movement pans the image.
 */
@Composable
fun SwipeCard(
    mediaKey: String,
    enabled: Boolean,
    canZoom: Boolean,
    sensitivity: Float,
    animationSpeed: AnimationSpeed,
    reduceMotion: Boolean,
    onDecision: (ReviewDecision) -> Unit,
    modifier: Modifier = Modifier,
    resetZoomRequest: Int = 0,
    onTap: (() -> Unit)? = null,
    onZoomChanged: (Boolean) -> Unit = {},
    content: @Composable BoxScope.(zoom: Float, zoomOffset: Offset) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val safeSensitivity = sensitivity.coerceIn(0.5f, 1.75f)
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val zoom = remember { Animatable(MIN_SCALE) }
    val zoomOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var widthPx by remember { mutableIntStateOf(1) }
    var heightPx by remember { mutableIntStateOf(1) }
    var horizontalThreshold by remember { mutableFloatStateOf(1f) }
    var upThreshold by remember { mutableFloatStateOf(1f) }
    var gestureCommitted by remember(mediaKey) { mutableStateOf(false) }

    LaunchedEffect(mediaKey, resetZoomRequest) {
        offset.snapTo(Offset.Zero)
        zoom.snapTo(MIN_SCALE)
        zoomOffset.snapTo(Offset.Zero)
        onZoomChanged(false)
    }

    // If a repository operation fails, the same item must visibly return instead of remaining
    // off-screen. If it succeeds, mediaKey changes and this reset is harmless.
    LaunchedEffect(enabled, mediaKey) {
        if (enabled) gestureCommitted = false
        if (!enabled && offset.value != Offset.Zero) {
            if (reduceMotion) offset.snapTo(Offset.Zero)
            else offset.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMedium))
        }
    }

    horizontalThreshold = widthPx * BASE_DISTANCE_FRACTION / safeSensitivity
    upThreshold = heightPx * BASE_UP_DISTANCE_FRACTION / safeSensitivity

    val deleteProgress = if (offset.value.x < 0f) {
        (-offset.value.x / horizontalThreshold.coerceAtLeast(1f)).coerceIn(0f, 1f)
    } else 0f
    val keepProgress = if (offset.value.x > 0f) {
        (offset.value.x / horizontalThreshold.coerceAtLeast(1f)).coerceIn(0f, 1f)
    } else 0f
    val favoriteProgress = if (offset.value.y < 0f && abs(offset.value.y) > abs(offset.value.x) * 0.6f) {
        (-offset.value.y / upThreshold.coerceAtLeast(1f)).coerceIn(0f, 1f)
    } else 0f
    val rotation = (offset.value.x / widthPx.coerceAtLeast(1)) * 11f

    Box(
        modifier = modifier
            .onSizeChanged {
                widthPx = it.width.coerceAtLeast(1)
                heightPx = it.height.coerceAtLeast(1)
            }
            .graphicsLayer {
                translationX = offset.value.x
                translationY = offset.value.y
                rotationZ = rotation
            }
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(mediaKey, enabled, canZoom, safeSensitivity, reduceMotion, animationSpeed) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!enabled || gestureCommitted) return@awaitEachGesture
                    var velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var activePointerId = down.id
                    var downPosition = down.position
                    var draggingCard = false
                    var panningImage = false
                    var multiTouch = false
                    var previousDistance = 0f
                    var previousCentroid = down.position
                    var gestureEnded = false

                    while (!gestureEnded) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            gestureEnded = true
                            break
                        }

                        if (pressed.size >= 2) {
                            if (!multiTouch) {
                                multiTouch = true
                                draggingCard = false
                                panningImage = false
                                previousDistance = 0f
                                velocityTracker = VelocityTracker()
                                scope.launch { offset.animateTo(Offset.Zero, spring()) }
                            }
                            val first = pressed[0]
                            val second = pressed[1]
                            val distance = (first.position - second.position).getDistance()
                            val centroid = (first.position + second.position) / 2f
                            if (canZoom && previousDistance > 0f) {
                                val factor = (distance / previousDistance).coerceIn(0.5f, 2f)
                                val newZoom = (zoom.value * factor).coerceIn(MIN_SCALE, MAX_SCALE)
                                val centroidPan = centroid - previousCentroid
                                val nextOffset = if (newZoom <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    boundedZoomOffset(
                                        zoomOffset.value + centroidPan,
                                        newZoom,
                                        widthPx.toFloat(),
                                        heightPx.toFloat(),
                                    )
                                }
                                scope.launch {
                                    zoom.snapTo(newZoom)
                                    zoomOffset.snapTo(nextOffset)
                                }
                                onZoomChanged(newZoom > 1.01f)
                            }
                            previousDistance = distance
                            previousCentroid = centroid
                            event.changes.forEach(PointerInputChange::consume)
                        } else {
                            val change = pressed.firstOrNull { it.id == activePointerId } ?: pressed.first().also {
                                activePointerId = it.id
                                downPosition = it.position
                                downPosition += it.positionChange()
                                velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(it.uptimeMillis, it.position)
                            }
                            previousDistance = 0f
                            previousCentroid = change.position

                            if (multiTouch) {
                                // Lifting from two fingers to one is still part of the pinch. No
                                // residual centroid jump may become a swipe or a tap.
                                change.consume()
                            } else {
                                change.historical.forEach {
                                    velocityTracker.addPosition(it.uptimeMillis, it.position)
                                }
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val totalDisplacement = change.position - downPosition
                                val isZoomed = canZoom && zoom.value > 1.01f
                                if (!draggingCard && !panningImage &&
                                    totalDisplacement.getDistance() > viewConfiguration.touchSlop
                                ) {
                                    if (isZoomed) panningImage = true else draggingCard = true
                                }
                                when {
                                    panningImage -> {
                                        val next = boundedZoomOffset(
                                            zoomOffset.value + change.positionChange(),
                                            zoom.value,
                                            widthPx.toFloat(),
                                            heightPx.toFloat(),
                                        )
                                        scope.launch { zoomOffset.snapTo(next) }
                                        change.consume()
                                    }
                                    draggingCard -> {
                                        val delta = change.positionChange()
                                        val next = Offset(
                                            x = offset.value.x + delta.x,
                                            y = (offset.value.y + delta.y).coerceIn(
                                                -heightPx * 1.5f,
                                                heightPx * 0.18f,
                                            ),
                                        )
                                        scope.launch { offset.snapTo(next) }
                                        change.consume()
                                    }
                                }
                            }
                        }
                    }

                    val shouldTap = !multiTouch && !draggingCard && !panningImage
                    when {
                        shouldTap -> {
                            if (canZoom && zoom.value > 1.01f) {
                                scope.launch {
                                    zoom.snapTo(MIN_SCALE)
                                    zoomOffset.snapTo(Offset.Zero)
                                }
                                onZoomChanged(false)
                            } else {
                                onTap?.invoke()
                            }
                        }
                        multiTouch || panningImage || !draggingCard -> Unit
                        else -> {
                            val velocity = velocityTracker.calculateVelocity()
                            val decision = reviewDecisionForRelease(
                                position = offset.value,
                                velocityX = velocity.x,
                                velocityY = velocity.y,
                                distanceThreshold = horizontalThreshold,
                                upDistanceThreshold = upThreshold,
                                velocityThreshold = BASE_VELOCITY_PX_PER_SECOND / safeSensitivity,
                            )
                            if (decision != null) gestureCommitted = true
                            scope.launch {
                                if (decision == null) {
                                    if (reduceMotion) {
                                        offset.snapTo(Offset.Zero)
                                    } else {
                                        offset.animateTo(
                                            Offset.Zero,
                                            spring(
                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            ),
                                        )
                                    }
                                } else {
                                    val target = when (decision) {
                                        ReviewDecision.DELETE -> Offset(
                                            -widthPx * 1.35f,
                                            offset.value.y + velocity.y * 0.12f,
                                        )
                                        ReviewDecision.KEEP -> Offset(
                                            widthPx * 1.35f,
                                            offset.value.y + velocity.y * 0.12f,
                                        )
                                        ReviewDecision.FAVORITE -> Offset(
                                            offset.value.x + velocity.x * 0.08f,
                                            -heightPx * 1.35f,
                                        )
                                        ReviewDecision.SKIP -> Offset.Zero
                                    }
                                    if (reduceMotion) {
                                        offset.snapTo(target)
                                    } else {
                                        val duration = when (animationSpeed) {
                                            AnimationSpeed.REDUCED -> 1
                                            AnimationSpeed.NORMAL -> 190
                                            AnimationSpeed.FAST -> 120
                                        }
                                        offset.animateTo(
                                            target,
                                            tween(durationMillis = duration, easing = FastOutLinearInEasing),
                                        )
                                    }
                                    onDecision(decision)
                                }
                            }
                        }
                    }
                }
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            content(zoom.value, zoomOffset.value)
        }
        if (deleteProgress > 0.02f) {
            ReviewStamp(
                ReviewMark.DELETE,
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(20.dp)
                    .graphicsLayer { alpha = deleteProgress.coerceAtLeast(0.25f) },
            )
        }
        if (keepProgress > 0.02f) {
            ReviewStamp(
                ReviewMark.KEEP,
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(20.dp)
                    .graphicsLayer { alpha = keepProgress.coerceAtLeast(0.25f) },
            )
        }
        if (favoriteProgress > 0.02f) {
            ReviewStamp(
                ReviewMark.FAVORITE,
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 76.dp)
                    .graphicsLayer { alpha = favoriteProgress.coerceAtLeast(0.25f) },
            )
        }
    }
}

internal fun reviewDecisionForRelease(
    position: Offset,
    velocityX: Float,
    velocityY: Float,
    distanceThreshold: Float,
    upDistanceThreshold: Float,
    velocityThreshold: Float,
): ReviewDecision? {
    val horizontalDistance = abs(position.x)
    val verticalDistance = abs(position.y)
    val horizontalVelocity = abs(velocityX)
    val verticalVelocity = abs(velocityY)

    val upByDistance = position.y < -upDistanceThreshold && verticalDistance > horizontalDistance * 0.65f
    val upByVelocity = velocityY < -velocityThreshold && verticalVelocity > horizontalVelocity * 0.8f
    if (upByDistance || upByVelocity) return ReviewDecision.FAVORITE

    val left = position.x < -distanceThreshold || velocityX < -velocityThreshold
    val right = position.x > distanceThreshold || velocityX > velocityThreshold
    return when {
        left && horizontalDistance >= verticalDistance * 0.35f -> ReviewDecision.DELETE
        right && horizontalDistance >= verticalDistance * 0.35f -> ReviewDecision.KEEP
        else -> null
    }
}

private fun boundedZoomOffset(offset: Offset, scale: Float, width: Float, height: Float): Offset {
    val maxX = width * (scale - 1f) * 0.5f
    val maxY = height * (scale - 1f) * 0.5f
    return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
}

