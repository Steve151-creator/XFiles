package app.local1st.files.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import app.local1st.files.R
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.topBarsStable
import app.local1st.files.ui.theme.DarkSystemBars
import app.local1st.files.core.fs.XEntry
import app.local1st.files.di.Graph
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 6f
private const val DOUBLE_TAP_SCALE = 2.5f
/** Two taps closer together than this count as a double tap. */
private const val DOUBLE_TAP_MS = 900L
/** Once a pinch brings the picture this close to fit, it snaps back to fit. */
private const val SNAP_TO_FIT = 1.15f

/** Upper bound for buffering an archive-embedded image fully into memory. */
private const val MAX_IMAGE_BYTES = 64L * 1024 * 1024

/**
 * X-plore style full-screen image browser: swipe between sibling images,
 * pinch/double-tap to zoom, tap to toggle the overlay bar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImageViewer(
    items: List<XEntry>,
    startIndex: Int,
    onClose: () -> Unit,
    onOpenWith: (XEntry) -> Unit,
) {
    // Light status-bar icons in either theme: the top bar's dark gradient sits behind them.
    DarkSystemBars()
    val checkerboard = rememberTransparencyCheckerboard()
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(checkerboard.brush), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.nothing_to_show), color = checkerboard.contentColor)
        }
        return
    }
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, items.size - 1),
    ) { items.size }
    var barsVisible by remember { mutableStateOf(true) }
    val zoomedPages = remember { mutableStateMapOf<Int, Boolean>() }
    val currentZoomed = zoomedPages[pagerState.currentPage] == true

    // The overlay bar and the system bars are one piece of chrome: hiding one and leaving the other
    // would give the picture the whole screen except a strip it still cannot use.
    SystemBarsHidden(hidden = !barsVisible)

    // A checkerboard, not black, so a dark picture's edges and transparent pixels show.
    Box(Modifier.fillMaxSize().background(checkerboard.brush)) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !currentZoomed,
            beyondViewportPageCount = 1,
            key = { items[it].id },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            ZoomableImagePage(
                entry = items[page],
                contentColor = checkerboard.contentColor,
                isSettled = pagerState.settledPage == page,
                onToggleBars = { barsVisible = !barsVisible },
                onZoomChanged = { zoomedPages[page] = it },
            )
        }

        AnimatedVisibility(
            visible = barsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent),
                        ),
                    )
                    // IgnoringVisibility: the status bar is gone while the bar is hidden, and the
                    // row would otherwise fade back in at the wrong height and then jump.
                    .windowInsetsPadding(
                        WindowInsets.topBarsStable.union(
                            WindowInsets.displayCutout.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                            ),
                        ),
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                    tooltip = { PlainTooltip { Text(stringResource(R.string.close)) } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                    }
                }
                val current = items[pagerState.currentPage.coerceIn(0, items.size - 1)]
                Text(
                    current.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${pagerState.currentPage + 1}/${items.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    TooltipIconButton(
                        stringResource(R.string.open_with),
                        Icons.AutoMirrored.Outlined.OpenInNew,
                    ) { onOpenWith(current) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableImagePage(
    entry: XEntry,
    contentColor: Color,
    isSettled: Boolean,
    onToggleBars: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(MIN_SCALE) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var pendingTap by remember { mutableStateOf(0L) }

    // A single tap shows or hides the bars, but only once it is clear no second tap follows.
    LaunchedEffect(pendingTap) {
        if (pendingTap == 0L) return@LaunchedEffect
        delay(DOUBLE_TAP_MS)
        onToggleBars()
        pendingTap = 0L
    }

    LaunchedEffect(isSettled) {
        if (!isSettled && scale != MIN_SCALE) {
            scale = MIN_SCALE
            offset = Offset.Zero
            onZoomChanged(false)
        }
    }

    fun applyTransform(newScaleRaw: Float, centroid: Offset, pan: Offset, containerSize: IntSize) {
        val clamped = newScaleRaw.coerceIn(MIN_SCALE, MAX_SCALE)
        // Just above fit is neither readable nor swipeable, and the pager stays locked
        // until the scale is exactly fit, so anything near it snaps back to fit.
        val newScale = if (clamped < SNAP_TO_FIT) MIN_SCALE else clamped
        // graphicsLayer scales around the center; keep the content point under the
        // gesture centroid fixed while scaling, then clamp panning to the content edges.
        val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
        val d = centroid - center
        val ratio = newScale / scale
        val unclamped = d + pan - (d - offset) * ratio
        val maxX = containerSize.width * (newScale - 1f) / 2f
        val maxY = containerSize.height * (newScale - 1f) / 2f
        scale = newScale
        offset = Offset(unclamped.x.coerceIn(-maxX, maxX), unclamped.y.coerceIn(-maxY, maxY))
        onZoomChanged(newScale > MIN_SCALE)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // One handler for taps, double taps, pinching and panning, so that none of
                // them can cancel another. Nothing is consumed while the picture is at fit
                // and still, which is what lets the pager swipe and the taps land.
                var lastTapUp = 0L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var drag = Offset.Zero
                    var moved = false
                    var pointers = 1
                    var upTime = down.uptimeMillis
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) {
                            upTime = event.changes.firstOrNull()?.uptimeMillis ?: upTime
                            break
                        }
                        pointers = maxOf(pointers, pressed)
                        val zoomChange = event.calculateZoom()
                        val pan = event.calculatePan()
                        drag += pan
                        if (zoomChange != 1f || drag.getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                        }
                        if (zoomChange != 1f || (scale > MIN_SCALE && moved)) {
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (centroid.isSpecified) {
                                applyTransform(scale * zoomChange, centroid, pan, size)
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    }
                    val isTap = !moved && pointers == 1 && upTime - down.uptimeMillis < 250L
                    if (isTap) {
                        if (lastTapUp != 0L && down.uptimeMillis - lastTapUp < DOUBLE_TAP_MS) {
                            lastTapUp = 0L
                            pendingTap = 0L
                            if (scale > MIN_SCALE) {
                                scale = MIN_SCALE
                                offset = Offset.Zero
                                onZoomChanged(false)
                            } else {
                                applyTransform(DOUBLE_TAP_SCALE, down.position, Offset.Zero, size)
                            }
                        } else {
                            lastTapUp = upTime
                            pendingTap = upTime
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val imageModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
        val localPath = entry.localPath
        val contentUri = entry.id.takeIf { entry.scheme == "content" }?.toUri()
        if (localPath != null || contentUri != null) {
            AsyncImage(
                model = localPath?.let(::File) ?: contentUri,
                contentDescription = entry.name,
                contentScale = ContentScale.Fit,
                modifier = imageModifier,
            )
        } else {
            val loaded by produceState<Result<ByteArray>?>(initialValue = null, entry.id) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        // Cap in-memory decode: an archive member has no localPath, so it is
                        // buffered whole. Refuse absurd sizes instead of OOM-crashing.
                        if (entry.size > MAX_IMAGE_BYTES) throw IOException("Image too large to preview")
                        Graph.fsRegistry.forId(entry.id).openIn(entry).use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(chunk)
                                if (n < 0) break
                                total += n
                                if (total > MAX_IMAGE_BYTES) throw IOException("Image too large to preview")
                                out.write(chunk, 0, n)
                            }
                            out.toByteArray()
                        }
                    }
                }
            }
            when (val result = loaded) {
                null -> LoadingIndicator(color = contentColor)
                else -> result.fold(
                    onSuccess = { bytes ->
                        AsyncImage(
                            model = bytes,
                            contentDescription = entry.name,
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier,
                        )
                    },
                    onFailure = { e ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Outlined.BrokenImage,
                                contentDescription = null,
                                tint = contentColor.copy(alpha = 0.7f),
                            )
                            Text(
                                e.message ?: stringResource(R.string.cannot_load, entry.name),
                                color = contentColor.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}
