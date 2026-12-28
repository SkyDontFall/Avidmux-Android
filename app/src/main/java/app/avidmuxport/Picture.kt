// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import app.avidmuxport.engine.Crop
import app.avidmuxport.engine.Drawing
import app.avidmuxport.engine.Layer
import java.util.Locale

/**
 * The video or the still picture. Two fingers or two quick taps enlarge it, one finger moves it then. [zoomed] is not
 * just a value, as several touches can come before the screen is drawn again.
 */
@Composable
fun Picture(state: EditorState, player: Player, zoomed: MutableState<PictureZoom>, modifier: Modifier, onTap: (() -> Unit)?, onFullScreen: (() -> Unit)?, onPart: (Crop) -> Unit, onDrawn: (Drawing) -> Unit, onCompare: () -> Unit = {}, onLayer: (Layer, Layer) -> Unit = { _, _ -> }, onSplit: (Split) -> Unit = {}, snap: () -> Boolean = { true }) {
    // Playing shows the effects too, so the picture has the shape of the output.
    val shown = if (state.playing) state.draft?.run { timeline.sourceFrame(frame, state.output) } else state.pictureFrame
    val aspect = shown?.aspect?.toFloat()
    Box(
        modifier.background(Color.Black).clipToBounds()
            .then(if (state.playing) Modifier.keepScreenOn() else Modifier).zoomable(aspect, zoomed, onTap),
        Alignment.Center,
    ) {
        // For a moment, the player's view can still have the shape of another picture.
        if (aspect != null) Box(Modifier.aspectRatio(aspect).enlarged(zoomed).clipToBounds()) {
            AndroidView(
                factory = { TextureView(it).also(player::setVideoTextureView) },
                onRelease = player::clearVideoTextureView,
                modifier = Modifier.fillMaxSize(),
            )
            val picture = state.picture
            if (!state.playing && picture != null) Image(
                picture.asImageBitmap(), "Current frame", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            )
            if (!state.playing && picture != null) AdjustFrame(state, onPart, onDrawn)
            if (!state.playing && (state.arranging || state.pointing)) LayerFrame(state, onLayer, onSplit, snap)
        }
        if (state.playing) state.playingNote?.let { note -> Text(
            note, Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp),
            Color.White, style = MaterialTheme.typography.bodySmall,
        ) }
        // Black, as the player's view may still hold the last frame it played.
        if (!state.playing) state.pictureProblem?.let {
            Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
                Text(it, Modifier.padding(16.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
        }
        ZoomEnd(zoomed)
        if (!state.playing && state.adjusting == null && (state.canCompare || state.showsBefore)) FilledTonalButton(onCompare, Modifier.align(Alignment.TopStart).padding(4.dp)) {
            Text(if (state.showsBefore) "Before: show after" else "Show before")
        }
        if (onFullScreen != null && state.adjusting == null) IconButton(onFullScreen, Modifier.align(Alignment.BottomEnd)) {
            Icon(
                painterResource(R.drawable.ic_full_screen), "Full screen",
                Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(6.dp), Color.White,
            )
        }
    }
}

/** Lets fingers enlarge and move what is in this view and has this shape, to [zoomed]. */
@Composable
fun Modifier.zoomable(aspect: Float?, zoomed: MutableState<PictureZoom>, onTap: (() -> Unit)? = null): Modifier {
    var zoom by zoomed
    val tap by rememberUpdatedState(onTap)
    if (aspect == null) return this
    return pointerInput(aspect) {
        detectTransformGestures { center, pan, by, _ ->
            val view = size.toSize()
            zoom = zoom.after(center - Offset(view.width / 2, view.height / 2), pan, by, PictureZoom.fit(aspect, view), view)
        }
    }.pointerInput(aspect) {
        detectTapGestures(
            onDoubleTap = { at ->
                val view = size.toSize()
                zoom = if (zoom.isZoomed) PictureZoom()
                    else zoom.after(at - Offset(view.width / 2, view.height / 2), Offset.Zero, PictureZoom.TAPPED, PictureZoom.fit(aspect, view), view)
            },
        ) { tap?.invoke() }
    }
}

/** Draws a picture as [zoomed] says. */
fun Modifier.enlarged(zoomed: State<PictureZoom>): Modifier = graphicsLayer {
    val zoom = zoomed.value
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.x * size.width
    translationY = zoom.y * size.height
}

/** Says how much the picture is enlarged, and ends it. */
@Composable
fun BoxScope.ZoomEnd(zoomed: MutableState<PictureZoom>) {
    if (zoomed.value.isZoomed) FilledTonalButton(
        { zoomed.value = PictureZoom() }, Modifier.align(Alignment.TopStart).padding(8.dp).semantics { contentDescription = "Show the whole picture" },
    ) { Text(String.format(Locale.ROOT, "%.1f×  ✕", zoomed.value.scale)) }
}
