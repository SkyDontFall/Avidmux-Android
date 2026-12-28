// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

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
import app.avidmuxport.engine.Footage
import app.avidmuxport.engine.OutputPicture
import app.avidmuxport.engine.Segment
import app.avidmuxport.engine.Timeline
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
        /** Two videos at once are too much for the phone, so a cut takes the place of a transition. */
        fun onOnlyOne()
    }

    /** What to play. [uris] has all videos, but no single pictures. */
    class Scene(val timeline: Timeline, val output: OutputPicture, val uris: Map<Footage, Uri>)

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
    private var next = 0
    private var isDrawn = false
    private var isFirst = true
    private val display by lazy { GlUtil.getDefaultEglDisplay() }
    private val gl by lazy { GlUtil.createEglContext(display).also { GlUtil.createFocusedPlaceholderEglSurface(it, display) } }
    private val program by lazy { GlProgram(VERTICES, FRAGMENTS) }
    private val corners by lazy { GlUtil.createBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)) }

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

    fun show(scene: Scene?) { handler.post { closeAll(); tooMany.clear(); this.scene = scene; next = 0; isFirst = true; isDrawn = false } }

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
            scene?.timeline?.let { if (surface != null) next = maxOf(next, it.frameAt(nowUs(it.startUs(next)))) }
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
            val timeline = scene?.timeline ?: return@post
            // The player counts whole milliseconds.
            next = timeline.frameAt(us + 999)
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
        open.values.forEach(::close)
        open.clear()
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
                isDrawn = true
            }
            if (!isFirst) {
                val wait = t.startUs(next) - nowUs(t.startUs(next))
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
        if (next == t.lastFrame) {
            hasEnded = true
            return
        }
        val after = maxOf(next + 1, t.frameAt(nowUs(t.startUs(next + 1))))
        leftOut += after - next - 1
        next = after
        // The decoders can work on it while this one is seen.
        needs(scene, next).forEach { (segment, frame) -> open[segment]?.ask(frame) }
        prepare(scene, t.segmentAt(next) + 1)
        handler.post(again)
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
        if (open.size < AT_ONCE) pictureOf(scene, segment).ask(t.segments[segment].run { played(shownAt(0)) })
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
        val second = needs.getOrNull(1)?.takeIf { it.first !in tooMany }?.let { (segment, at) ->
            pictureOf(scene, segment).also { it.ask(at) }
        }
        val (segment, at) = needs.first()
        val first = try {
            pictureOf(scene, segment).also { it.take(at) }
        } catch (e: IOException) {
            // Perhaps only because another one is open. Then it can work alone.
            val alone = open.size == 1
            closeAll()
            if (alone) throw Unplayable(t.segments[segment].source, e)
            listener.onOnlyOne()
            tooMany += segment + 1
            return draw(scene, frame)
        }
        var mix = t.sourceFrame(frame).mix
        try {
            second?.take(needs[1].second)
        } catch (_: IOException) {
            close(open.remove(needs[1].first)!!)
            tooMany += needs[1].first
            listener.onOnlyOne()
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
        GLES20.glUniform1f(program.getUniformLocation("uShare"), mix?.share?.toFloat() ?: 0f)
        GLES20.glVertexAttribPointer(program.getAttributeArrayLocationAndEnable("aPlace"), 2, GLES20.GL_FLOAT, false, 0, corners)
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
        /** How many videos are decoded at the same time. */
        const val AT_ONCE = 2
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
