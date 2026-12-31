// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import app.reelseam.engine.Fill
import app.reelseam.engine.Footage
import app.reelseam.engine.Layer
import app.reelseam.engine.LayerContent
import app.reelseam.engine.OutputPicture
import app.reelseam.engine.Segment
import app.reelseam.engine.Timeline
import app.reelseam.engine.TransitionKind
import java.io.IOException
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the frames of an edit with the GPU, each when it is due, also where two videos are seen at once. Frames that would be late are left out.
 * All of it happens on a thread of its own, which the other functions only tell what to do.
 */
@OptIn(UnstableApi::class)
open class EditPictures(private val context: Context, private val listener: Listener, private val decoders: MediaCodecSelector = MediaCodecSelector.DEFAULT) {
    /** Called on the thread that draws. */
    interface Listener {
        /** This cannot be played at all. */
        fun onUnplayable(source: Footage)
        /** The phone cannot do this, one of the texts below, in time or at all. The rest goes on. */
        fun onNotShown(what: String)
    }

    /** What to play, with these [layers] over it, the lowest first. [uris] has all videos, but no single pictures. */
    class Scene(val timeline: Timeline, val output: OutputPicture, val uris: Map<Footage, Uri>, val layers: List<Layer> = emptyList())

    private class Clock(val us: Long, val atUs: Long, val runs: Boolean)

    private val thread = HandlerThread("pictures", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val signals = HandlerThread("pictures arrive").apply { start() }
    private val handler = Handler(thread.looper)
    private val arrivals = Handler(signals.looper)
    @Volatile private var clock = Clock(0, 0, false)

    // Only for the thread.
    private var scene: Scene? = null
    private var surface: Surface? = null
    private var window: EGLSurface? = null
    private val open = sortedMapOf<Int, PlayedPicture>()
    /** Segments whose video could not be opened beside another one. */
    private val tooMany = mutableSetOf<Int>()
    /** The pictures of the layers that are seen now or soon, by their number in the scene. */
    private val over = sortedMapOf<Int, PlayedPicture>()
    /** Layers whose video stands still, as the phone cannot play it too, and those that cannot be shown at all. */
    private val standing = mutableSetOf<Int>()
    private val broken = mutableSetOf<Int>()
    /** Whether the videos of layers may be behind, so that the rest is in time. */
    private var relaxed = false
    /** Frames that were due and left out since this was decided last. */
    private var due = 0
    private var late = 0
    private var next = 0
    /** The time of the edit that the next picture shows: the start of its frame, or later while layers move over a frame that stays. */
    private var nextUs = 0L
    private var isDrawn = false
    private var isFirst = true
    private val display by lazy { GlUtil.getDefaultEglDisplay() }
    private val gl by lazy { GlUtil.createEglContext(display).also { GlUtil.createFocusedPlaceholderEglSurface(it, display) } }
    private val program by lazy { GlProgram(VERTICES, FRAGMENTS) }
    private val layerProgram by lazy { LayerProgram() }

    /** Whether the frame at the place that was asked for is on the screen, or nothing can be. */
    @Volatile var isReady = false
        private set
    @Volatile var hasEnded = false
        private set
    /** How many frames were shown and left out since the start. */
    @Volatile var shown = 0
        private set
    @Volatile var leftOut = 0
        private set

    /** Where the edit is now. A measurement can make this as fast as frames come: [next] is due next. */
    protected open fun nowUs(next: Long): Long = clock.run { if (runs) us + SystemClock.elapsedRealtimeNanos() / 1000 - atUs else us }

    fun show(scene: Scene?) { handler.post { closeAll(); tooMany.clear(); standing.clear(); broken.clear(); relaxed = false; this.scene = scene; goTo(0); isFirst = true; isDrawn = false } }

    /** The next picture is the one of this time. */
    private fun goTo(us: Long) {
        val scene = scene ?: return
        // The player counts whole milliseconds.
        next = scene.timeline.frameAt(us + 999)
        nextUs = scene.timeline.startUs(next).let { if (scene.movesOver(next, it)) maxOf(it, us) else it }
        due = 0
        late = 0
    }

    private fun Scene.endUs(frame: Int) = if (frame == timeline.lastFrame) timeline.durationUs else timeline.startUs(frame + 1)

    /** Whether layers need more pictures than one while this frame stays from this time on. */
    private fun Scene.movesOver(frame: Int, us: Long) = endUs(frame).let { end -> end - us > STEP_US * 3 / 2 && layers.any { it.startUs < end && it.endUs > us } }

    /** Waits until the old surface is free. */
    fun drawOn(surface: Surface?) {
        val done = CountDownLatch(1)
        handler.post {
            window?.let { GlUtil.destroyEglSurface(display, it) }
            window = null
            this.surface = surface
            hasEnded = false
            isDrawn = false
            // The edit may have gone on without pictures.
            if (surface != null && scene != null) nowUs(nextUs).let { if (it > nextUs) goTo(it) }
            done.countDown()
            step()
        }
        done.await(2, TimeUnit.SECONDS)
    }

    fun seekTo(us: Long) {
        clock = Clock(us, 0, false)
        isReady = false
        hasEnded = false
        handler.post {
            if (scene == null) return@post
            goTo(us)
            // Perhaps there is room for them now.
            standing.forEach { over.remove(it)?.let(::close) }
            standing.clear()
            isDrawn = false
            isFirst = true
            step()
        }
    }

    /** Says that the edit was at this place when the phone's clock was at [atUs], and whether it goes on by itself. */
    fun setClock(us: Long, atUs: Long, runs: Boolean) {
        val starts = runs && !clock.runs
        clock = Clock(us, atUs, runs)
        if (starts) handler.post(again)
    }
    fun stopClock() { clock = Clock(nowUs(0), 0, false) }

    fun release() {
        handler.post {
            scene = null
            closeAll()
            window?.let { GlUtil.destroyEglSurface(display, it) }
            window = null
            // The decoders close first, as they still have to give back their textures.
            handler.postDelayed({
                GlUtil.destroyEglContext(display, gl)
                thread.quitSafely()
                signals.quitSafely()
            }, 500)
        }
    }

    private fun closeAll() {
        (open.values + over.values).forEach(::close)
        open.clear()
        over.clear()
    }
    private fun close(picture: PlayedPicture) = picture.close { handler.post(it) }

    private val again = Runnable { step() }

    /** Draws the next frame, then shows it when it is due. */
    private fun step() {
        handler.removeCallbacks(again)
        val scene = scene ?: return
        if (surface == null) return noPictures()
        if (hasEnded) return
        val t = scene.timeline
        try {
            if (window == null) window = windowOn(surface!!)
            if (!isDrawn) {
                draw(scene, next)
                drawLayers(scene)
                isDrawn = true
            }
            if (!isFirst) {
                val wait = nextUs - nowUs(nextUs)
                // It starts again with the clock.
                if (wait > 0 && !clock.runs) return
                if (wait > 1000) {
                    handler.postDelayed(again, wait / 1000)
                    return
                }
            }
            EGL14.eglSwapBuffers(display, window)
        } catch (e: Unplayable) {
            noPictures()
            this.scene = null
            closeAll()
            Log.w("EditPictures", e)
            return listener.onUnplayable(e.source)
        } catch (e: GlUtil.GlException) {
            // The surface went away; there will be another one, or none.
            Log.w("EditPictures", e)
            return noPictures()
        }
        shown++
        isReady = true
        isFirst = false
        isDrawn = false
        val moves = scene.movesOver(next, nextUs)
        if (next == t.lastFrame && !moves) {
            hasEnded = true
            return
        }
        val following = if (moves) nextUs + STEP_US else t.startUs(next + 1)
        val now = nowUs(following).coerceIn(following, t.durationUs - 1)
        val after = t.frameAt(now)
        val out = maxOf(0, after - next - 1)
        leftOut += out
        next = after
        nextUs = t.startUs(after).let { if (scene.movesOver(after, it)) maxOf(it, now) else it }
        relaxIfLate(out)
        // The decoders can work on it while this one is seen.
        needs(scene, next).forEach { (segment, frame) -> open[segment]?.ask(frame.toLong()) }
        if (!relaxed) over.forEach { (i, picture) -> if (scene.layers[i].isSeen(nextUs)) picture.ask(scene.frameOf(i, nextUs)) }
        prepare(scene, t.segmentAt(next) + 1)
        prepareLayers(scene)
        handler.post(again)
    }

    /** One picture came, after so many that were [out]. If that happens too often, the videos of layers show fewer pictures, as the main video matters most. */
    private fun relaxIfLate(out: Int) {
        due += out + 1
        late += out
        // Two decoders for 4K take about 13 pictures to start, which is not a reason.
        if (due < 100) return
        if (!relaxed && late * 4 > due && over.values.any { it is PlayedVideo }) {
            relaxed = true
            listener.onNotShown(EACH_PICTURE)
        }
        due = 0
        late = 0
    }

    /** The sound goes on without them, up to the end. */
    private fun noPictures() {
        isReady = true
        hasEnded = true
    }

    /** The player that had the surface before may need a moment to let go of it. */
    private fun windowOn(surface: Surface): EGLSurface {
        val end = System.nanoTime() + 1_000_000_000
        gl
        while (true) try {
            return GlUtil.createEglSurface(display, surface, C.COLOR_TRANSFER_SDR, false)
        } catch (e: GlUtil.GlException) {
            if (!surface.isValid || System.nanoTime() > end) throw e
            Thread.sleep(10)
        }
    }

    /** The number of each segment that is seen in this frame, with the frame of its source. */
    private fun needs(scene: Scene, frame: Int): List<Pair<Int, Int>> {
        val i = scene.timeline.segmentAt(frame)
        val shown = scene.timeline.sourceFrame(frame)
        return listOfNotNull(i to shown.frame, shown.mix?.let { i + 1 to it.other.frame }).map { (n, at) -> n to scene.timeline.segments[n].played(at) }
    }

    /** What is backwards would begin again at a keyframe for each frame, so its first picture stays. */
    private fun Segment.played(frame: Int) = if (motion.reversed && !source.info.isImages) shownAt(0) else frame

    /** Opens the segment that comes soon, so that its first frame is ready in time. Never more than [AT_ONCE] at once. */
    private fun prepare(scene: Scene, segment: Int) {
        val t = scene.timeline
        if (segment > t.segments.lastIndex || segment in open || segment in tooMany || t.startUsOf(segment) - t.startUs(next) > SOON_US) return
        open.keys.filter { it < t.segmentAt(next) }.forEach { close(open.remove(it)!!) }
        if (hasRoom(t.segments[segment].source)) pictureOf(scene, segment).ask(t.segments[segment].run { played(shownAt(0)) }.toLong())
    }

    /** Whether this can be open beside what is open already. */
    private fun hasRoom(source: Footage): Boolean {
        val videos = (open.values + over.values).filterIsInstance<PlayedVideo>()
        return source.info.isImages || videos.size < AT_ONCE && videos.sumOf { it.pixels } + source.info.area <= MOST_PIXELS
    }

    // Layers

    private fun Layer.isSeen(us: Long) = us >= startUs && us < endUs

    /** What the picture of a layer has to show at this time of the edit: a frame of its video, or for others a time. */
    private fun Scene.frameOf(layer: Int, us: Long): Long = layers[layer].run {
        when (val c = content) {
            is LayerContent.Video -> c.segment.run { if (layer in standing) shownAt(0) else played(shownAt(indexAt(us - startUs + 1000))) }.toLong()
            is LayerContent.Animation -> us - startUs
            else -> 0
        }
    }

    private fun layerPicture(scene: Scene, layer: Int) = over.getOrPut(layer) {
        val source = (scene.layers[layer].content as? LayerContent.Video)?.segment?.source ?: return@getOrPut PlayedLayer(scene.layers[layer], scene.output.size, arrivals)
        if (layer !in standing && !hasRoom(source)) stand(layer)
        if (source.info.isImages || layer in standing) PlayedImage(source, arrivals) else PlayedVideo(context, source, scene.uris.getValue(source), decoders, arrivals)
    }

    private fun stand(layer: Int) {
        standing += layer
        listener.onNotShown(ALL_MOVING)
    }

    /** Opens the layers that come soon, and closes those that are over. */
    private fun prepareLayers(scene: Scene) {
        over.keys.filter { scene.layers[it].run { nextUs >= endUs || startUs > nextUs + SOON_US } }.forEach { close(over.remove(it)!!) }
        scene.layers.forEachIndexed { i, layer ->
            if (i in over || i in broken || layer.startUs <= nextUs || layer.startUs > nextUs + SOON_US) return@forEachIndexed
            val video = (layer.content as? LayerContent.Video)?.segment?.source
            // One that has no room yet may have it when it is seen.
            if (video == null || hasRoom(video)) layerPicture(scene, i).ask(scene.frameOf(i, layer.startUs))
        }
    }

    private fun drawLayers(scene: Scene) {
        if (scene.layers.isEmpty()) return
        prepareLayers(scene)
        val seen = scene.layers.indices.filter { i -> i !in broken && scene.layers[i].run { isSeen(nextUs) && style.placing.opacity.at(nextUs - startUs) > 0 } }
        // All decoders work at the same time.
        if (!relaxed) seen.forEach { layerPicture(scene, it).ask(scene.frameOf(it, nextUs)) }
        for (i in seen) {
            val picture = taken(scene, i) ?: continue
            val layer = scene.layers[i]
            val (w, h) = sizeOf(EGL14.EGL_WIDTH) to sizeOf(EGL14.EGL_HEIGHT)
            val time = nextUs - layer.startUs
            if (picture is PlayedLayer) {
                layerProgram.draw(picture, layer, time, picture.width, picture.height, scene.output.size, w, h)
                continue
            }
            val s = (layer.content as LayerContent.Video).segment.run { copy(effects = effects.copy(fill = Fill.Stretch)) }
            val own = s.effects.sizeOf(s.source.info)
            val fit = layer.style.crop.run { min(scene.output.size.width / (own.width * width), scene.output.size.height / (own.height * height)) }
            val place = placeOf(s, s.source.index.startUs(scene.frameOf(i, nextUs).toInt()), own)
            layerProgram.draw(picture, layer, time, own.width * fit, own.height * fit, scene.output.size, w, h, place.visible.backwards(), place.colors)
        }
        GlUtil.checkGlError()
    }

    /** With its picture for now. If its video cannot be played, a still picture takes its place. Null if there is none either. */
    private fun taken(scene: Scene, layer: Int): PlayedPicture? {
        while (true) {
            val picture = layerPicture(scene, layer)
            try {
                scene.frameOf(layer, nextUs).let { if (relaxed && picture is PlayedVideo) picture.follow(it) else picture.take(it) }
                return picture
            } catch (e: IOException) {
                Log.w("EditPictures", e)
                close(over.remove(layer)!!)
                if (picture !is PlayedVideo) {
                    broken += layer
                    listener.onNotShown(SOME_LAYERS)
                    return null
                }
                stand(layer)
            }
        }
    }

    private fun pictureOf(scene: Scene, segment: Int) = open.getOrPut(segment) {
        val source = scene.timeline.segments[segment].source
        if (source.info.isImages) PlayedImage(source, arrivals) else PlayedVideo(context, source, scene.uris.getValue(source), decoders, arrivals)
    }

    private class Unplayable(val source: Footage, cause: Exception) : Exception(cause)

    private fun draw(scene: Scene, frame: Int) {
        val t = scene.timeline
        val needs = needs(scene, frame)
        open.keys.filter { n -> n < needs.first().first || n > needs.first().first + 1 }.forEach { close(open.remove(it)!!) }
        needs.getOrNull(1)?.first?.let { n ->
            if (n in open || n in tooMany || needs.first().first in open && hasRoom(t.segments[n].source)) return@let
            // The first one needs its place too.
            pictureOf(scene, needs.first().first)
            if (!hasRoom(t.segments[n].source)) {
                tooMany += n
                listener.onNotShown(TRANSITIONS)
            }
        }
        val second = needs.getOrNull(1)?.takeIf { it.first !in tooMany }?.let { (segment, at) ->
            pictureOf(scene, segment).also { it.ask(at.toLong()) }
        }
        val (segment, at) = needs.first()
        val first = try {
            pictureOf(scene, segment).also { it.take(at.toLong()) }
        } catch (e: IOException) {
            // Perhaps only because another one is open. Then it can work alone.
            val others = open.size > 1
            val playing = over.filterValues { it is PlayedVideo }.keys.toList()
            closeAll()
            if (!others && playing.isEmpty()) throw Unplayable(t.segments[segment].source, e)
            if (others) listener.onNotShown(TRANSITIONS)
            tooMany += segment + 1
            playing.forEach(::stand)
            return draw(scene, frame)
        }
        var mix = t.sourceFrame(frame).mix
        try {
            second?.take(needs[1].second.toLong())
        } catch (_: IOException) {
            close(open.remove(needs[1].first)!!)
            tooMany += needs[1].first
            listener.onNotShown(TRANSITIONS)
            mix = null
        }
        if (second == null) mix = null

        GlUtil.focusEglSurface(display, gl, window!!, sizeOf(EGL14.EGL_WIDTH), sizeOf(EGL14.EGL_HEIGHT))
        program.use()
        fun use(name: String, picture: PlayedPicture, n: Int, sourceFrame: Int, unit: Int) {
            val s = t.segments[n]
            val place = placeOf(s, s.source.index.startUs(sourceFrame), scene.output.size)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, picture.texture)
            GLES20.glUniform1i(program.getUniformLocation("u$name"), unit)
            GLES20.glUniformMatrix3fv(program.getUniformLocation("u${name}Placed"), 1, false, place.placed.backwards(), 0)
            GLES20.glUniformMatrix3fv(program.getUniformLocation("u${name}Seen"), 1, false, place.visible.backwards(), 0)
            GLES20.glUniformMatrix4fv(program.getUniformLocation("u${name}Stored"), 1, false, picture.transform, 0)
            GLES20.glUniformMatrix4fv(program.getUniformLocation("u${name}Colors"), 1, false, place.colors, 0)
        }
        use("First", first, segment, t.sourceFrame(frame).frame, 0)
        if (mix != null) use("Second", second!!, segment + 1, mix.other.frame, 1) else use("Second", first, segment, t.sourceFrame(frame).frame, 1)
        GLES20.glUniform1i(program.getUniformLocation("uKind"), mix?.transition?.kind?.ordinal ?: 0)
        GLES20.glUniform1f(program.getUniformLocation("uShare"), mix?.run { shownShare(transition.kind, share, scene.output.size.width) }?.toFloat() ?: 0f)
        GLES20.glVertexAttribPointer(program.getAttributeArrayLocationAndEnable("aPlace"), 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun sizeOf(what: Int) = IntArray(1).also { EGL14.eglQuerySurface(display, window, what, it, 0) }[0]

    /** Where a place comes from, as 3 by 3 by columns. */
    private fun Matrix.backwards(): FloatArray {
        val back = Matrix().also { invert(it) }
        val rows = FloatArray(9).also(back::getValues)
        return FloatArray(9) { rows[it % 3 * 3 + it / 3] }
    }

    companion object {
        /** How many videos are decoded at the same time, and how many pixels their pictures may have together: those of two in 4K (decision 68). */
        const val AT_ONCE = 4
        const val MOST_PIXELS = 2L * 4096 * 2160
        /** So long a picture stays while layers move over a frame that takes longer. */
        private const val STEP_US = 33_333L

        // What playing leaves out, as the user calls it.
        const val TRANSITIONS = "transitions"
        const val ALL_MOVING = "movement in all videos of layers"
        const val EACH_PICTURE = "each picture of the videos in layers"
        const val SOME_LAYERS = "some layers"

        /** A wipe or slide moves in steps of two pixels of the [width], as put() in transition.cpp does. */
        fun shownShare(kind: TransitionKind, share: Double, width: Int): Double =
            if (kind == TransitionKind.Wipe || kind == TransitionKind.Slide) (share * width / 2).roundToInt() * 2.0 / width else share

        val CORNERS: FloatBuffer by lazy { GlUtil.createBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)) }

        /** So long before it is seen, a video is opened. */
        private const val SOON_US = 1_500_000L

        private const val VERTICES = """
            attribute vec2 aPlace;
            varying vec2 vPlace;
            void main() { gl_Position = vec4(aPlace, 0.0, 1.0); vPlace = aPlace; }
        """

        /** Places are -1 to 1 with y up. The kinds are those of TransitionKind, and between() in transition.cpp does the same. */
        private const val FRAGMENTS = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vPlace;
            uniform samplerExternalOES uFirst, uSecond;
            uniform mat3 uFirstPlaced, uFirstSeen, uSecondPlaced, uSecondSeen;
            uniform mat4 uFirstStored, uFirstColors, uSecondStored, uSecondColors;
            uniform int uKind;
            uniform float uShare;

            // Outside of the picture there is black, as in the engine.
            float inside(vec2 at) { return max(abs(at.x), abs(at.y)) > 1.0 ? 0.0 : 1.0; }

            // Some compilers fail if a function gets one of the pictures, so each is read here, once.
            void main() {
                vec2 atFirst = vPlace;
                vec2 atSecond = vPlace;
                float share = uShare;
                float edge = uShare * 2.0;
                if (uKind == 1) share = vPlace.x + 1.0 < edge ? 1.0 : 0.0;
                if (uKind == 2) {
                    share = vPlace.x < 1.0 - edge ? 0.0 : 1.0;
                    atFirst.x += edge;
                    atSecond.x -= 2.0 - edge;
                }
                if (uKind == 3) atFirst /= 1.0 + uShare;
                vec2 part = (uFirstPlaced * vec3(atFirst, 1.0)).xy;
                vec2 place = (uFirstSeen * vec3(part, 1.0)).xy;
                vec3 color = texture2D(uFirst, (uFirstStored * vec4(place * 0.5 + 0.5, 0.0, 1.0)).xy).rgb * inside(part) * inside(place);
                vec3 first = clamp((uFirstColors * vec4(color, 1.0)).rgb, 0.0, 1.0);
                part = (uSecondPlaced * vec3(atSecond, 1.0)).xy;
                place = (uSecondSeen * vec3(part, 1.0)).xy;
                color = texture2D(uSecond, (uSecondStored * vec4(place * 0.5 + 0.5, 0.0, 1.0)).xy).rgb * inside(part) * inside(place);
                vec3 second = clamp((uSecondColors * vec4(color, 1.0)).rgb, 0.0, 1.0);
                color = mix(first, second, share);
                gl_FragColor = vec4(color, 1.0);
            }
        """
    }
}
