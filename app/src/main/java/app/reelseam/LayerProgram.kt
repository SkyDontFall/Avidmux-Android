// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.opengl.GLES11Ext
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.UnstableApi
import app.reelseam.engine.Blend
import app.reelseam.engine.KeyColor
import app.reelseam.engine.KeyMatrix
import app.reelseam.engine.Layer
import app.reelseam.engine.PictureSize
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Draws layers over what is on the surface already, in the same order of steps as Compositor in compose.cpp. Only for the thread that has the GPU. */
@OptIn(UnstableApi::class)
class LayerProgram {
    private val program = GlProgram(VERTICES, FRAGMENTS)
    /** What is below a layer, for the one blend mode that the GPU cannot do by itself. */
    private val below by lazy {
        IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0].also {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, it)
            for (side in listOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, side, GLES20.GL_CLAMP_TO_EDGE)
            for (way in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, way, GLES20.GL_NEAREST)
        }
    }

    private fun even(v: Float) = 2f * (v / 2).roundToInt()

    private fun at(name: String) = program.getUniformLocation(name)

    /**
     * Draws this [picture] of a layer at a time after its start. [width] and [height] are those of the whole picture at a scale of 1, in an [output] of this size that
     * fills a surface of [surfaceWidth] by [surfaceHeight]. [seen] and [colors] are as in [EditPictures], for a video with effects.
     */
    fun draw(picture: PlayedPicture, layer: Layer, timeUs: Long, width: Double, height: Double, output: PictureSize, surfaceWidth: Int, surfaceHeight: Int, seen: FloatArray = SAME, colors: FloatArray = PLAIN) {
        val style = layer.style
        val scale = style.placing.scale.at(timeUs)
        val turn = Math.toRadians(style.placing.turn.at(timeUs))
        var wholeW = (width * scale).toFloat()
        var wholeH = (height * scale).toFloat()
        val crop = style.crop.run { floatArrayOf(left.toFloat(), top.toFloat(), this.width.toFloat(), this.height.toFloat()) }
        var w = wholeW * crop[2]
        var h = wholeH * crop[3]
        var x = (style.placing.x.at(timeUs) * output.width).toFloat()
        var y = (style.placing.y.at(timeUs) * output.height).toFloat()
        if (turn == 0.0 && style.placing.run { listOf(this.x, this.y, this.scale, this.turn) }.all { way -> way.points.all { it.value == way.points[0].value } }) {
            // The engine puts what stays at whole pairs of pixels, so it must not jump when playing stops.
            wholeW = even(wholeW).coerceAtLeast(2f)
            wholeH = even(wholeH).coerceAtLeast(2f)
            w = even(wholeW * crop[2]).coerceAtLeast(2f)
            h = even(wholeH * crop[3]).coerceAtLeast(2f)
            crop[0] = even(wholeW * crop[0]) / wholeW
            crop[1] = even(wholeH * crop[1]) / wholeH
            crop[2] = w / wholeW
            crop[3] = h / wholeH
            x = even(x - w / 2) + w / 2
            y = even(y - h / 2) + h / 2
        }
        program.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, below)
        if (style.blend == Blend.Overlay) GLES20.glCopyTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, 0, 0, surfaceWidth, surfaceHeight, 0)
        GLES20.glUniform1i(at("uBelow"), 1)
        GLES20.glUniform1i(at("uOverlay"), if (style.blend == Blend.Overlay) 1 else 0)
        GLES20.glUniform2f(at("uSurface"), surfaceWidth.toFloat(), surfaceHeight.toFloat())
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, picture.texture)
        GLES20.glUniform1i(at("uPicture"), 0)
        GLES20.glUniformMatrix4fv(at("uStored"), 1, false, picture.transform, 0)
        GLES20.glUniformMatrix3fv(at("uSeen"), 1, false, seen, 0)
        GLES20.glUniformMatrix4fv(at("uColors"), 1, false, colors, 0)
        GLES20.glUniform2f(at("uOutput"), output.width.toFloat(), output.height.toFloat())
        GLES20.glUniform2f(at("uMiddle"), x, y)
        GLES20.glUniform2f(at("uSize"), w, h)
        GLES20.glUniform2f(at("uTurn"), cos(turn).toFloat(), sin(turn).toFloat())
        GLES20.glUniform4fv(at("uCrop"), 1, crop, 0)
        GLES20.glUniform1f(at("uOpacity"), (style.placing.opacity.at(timeUs) / 100).toFloat())
        useKey(style.key)
        GLES20.glUniform1i(at("uMask"), style.mask?.shape?.ordinal ?: -1)
        style.mask?.run {
            GLES20.glUniform4f(at("uMaskBox"), box.left.toFloat() * w, box.top.toFloat() * h, box.width.toFloat() * w, box.height.toFloat() * h)
            GLES20.glUniform1f(at("uSoft"), softness / 100f)
        }
        // The colors come multiplied with alpha.
        GLES20.glEnable(GLES20.GL_BLEND)
        when (style.blend) {
            Blend.Normal, Blend.Overlay -> GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            Blend.Multiply -> GLES20.glBlendFunc(GLES20.GL_DST_COLOR, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            Blend.Screen -> GLES20.glBlendFunc(GLES20.GL_ONE_MINUS_DST_COLOR, GLES20.GL_ONE)
        }
        GLES20.glVertexAttribPointer(program.getAttributeArrayLocationAndEnable("aPlace"), 2, GLES20.GL_FLOAT, false, 0, EditPictures.CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /** The key as brightness and two color differences, and how much its brightness counts, as in keyOut() in compose.cpp. */
    private fun useKey(key: KeyColor?) {
        GLES20.glUniform2f(at("uKeyEdge"), if (key == null) -1f else key.strength / 200f, (key?.softness ?: 0) / 200f)
        if (key == null) return
        val (r, g, b) = listOf(16, 8, 0).map { (key.color shr it and 0xFF) / 255f }
        // shortcut: without a chosen matrix, colors count as in BT.709 for all videos, use the matrix of the output if keys look different in old videos.
        val (red, blue) = (key.matrix ?: KeyMatrix.Bt709).run { red.toFloat() to blue.toFloat() }
        GLES20.glUniform3f(at("uWeights"), red, 1 - red - blue, blue)
        val y = red * r + (1 - red - blue) * g + blue * b
        val u = (b - y) / (2 * (1 - blue))
        val v = (r - y) / (2 * (1 - red))
        GLES20.glUniform4f(at("uKey"), y, u, v, 1 - (hypot(u, v) / 0.4f).coerceAtMost(1f))
    }

    companion object {
        private val SAME = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        private val PLAIN = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

        /** Places in the output count in its pixels with y down, those in the layer from 0 to 1. */
        private const val VERTICES = """
            attribute vec2 aPlace;
            uniform vec2 uOutput, uMiddle, uSize, uTurn;
            varying vec2 vPlace;
            void main() {
                vec2 at = aPlace * 0.5 * uSize;
                vec2 place = (uMiddle + vec2(at.x * uTurn.x - at.y * uTurn.y, at.x * uTurn.y + at.y * uTurn.x)) / uOutput;
                gl_Position = vec4(place.x * 2.0 - 1.0, 1.0 - place.y * 2.0, 0.0, 1.0);
                vPlace = aPlace * 0.5 + 0.5;
            }
        """

        private const val FRAGMENTS = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vPlace;
            uniform samplerExternalOES uPicture;
            uniform sampler2D uBelow;
            uniform mat4 uStored, uColors;
            uniform mat3 uSeen;
            uniform vec4 uCrop, uKey, uMaskBox;
            uniform vec3 uWeights;
            uniform vec2 uSize, uKeyEdge, uSurface;
            uniform float uOpacity, uSoft;
            uniform int uMask;
            uniform bool uOverlay;

            float edge(float inside, float wide) { return wide > 1.0 ? smoothstep(0.0, wide, inside) : clamp(inside + 0.5, 0.0, 1.0); }

            // The same as MaskShape in compose.cpp.
            float masked(vec2 at) {
                vec2 half_ = uMaskBox.zw * 0.5;
                float wide = uSoft * min(half_.x, half_.y);
                if (uMask == 0) {
                    vec2 in_ = min(at - uMaskBox.xy, uMaskBox.xy + uMaskBox.zw - at);
                    return edge(in_.x, wide) * edge(in_.y, wide);
                }
                vec2 from = (at - uMaskBox.xy) / half_ - 1.0;
                float r = length(from);
                if (uMask == 2) return r < 1.0 ? pow(1.0 - r * r, 0.5 + 2.0 * uSoft) : 0.0;
                if (wide > 1.0) return smoothstep(0.0, uSoft, 1.0 - r);
                return r < 0.01 ? 1.0 : edge((1.0 - r) * r / length(from / half_), 0.0);
            }

            void main() {
                vec2 at = uCrop.xy + vPlace * uCrop.zw;
                vec2 place = (uSeen * vec3(at.x * 2.0 - 1.0, 1.0 - at.y * 2.0, 1.0)).xy;
                vec4 found = texture2D(uPicture, (uStored * vec4(place * 0.5 + 0.5, 0.0, 1.0)).xy);
                float cover = found.a;
                vec3 color = cover > 0.0 ? found.rgb / cover : vec3(0.0);
                if (max(abs(place.x), abs(place.y)) > 1.0001) color = vec3(0.0);
                color = clamp((uColors * vec4(color, 1.0)).rgb, 0.0, 1.0);
                if (uKeyEdge.x >= 0.0) {
                    float y = dot(color, uWeights);
                    float far = length(vec3((color.b - y) / (2.0 - 2.0 * uWeights.z) - uKey.y, (color.r - y) / (2.0 - 2.0 * uWeights.x) - uKey.z, (y - uKey.x) * uKey.w)) - uKeyEdge.x;
                    cover *= uKeyEdge.y > 0.0 ? clamp(far / uKeyEdge.y, 0.0, 1.0) : step(0.0, far);
                }
                if (uMask >= 0) cover *= masked(vPlace * uSize);
                cover *= uOpacity;
                if (uOverlay) {
                    vec3 below = texture2D(uBelow, gl_FragCoord.xy / uSurface).rgb;
                    color = mix(2.0 * below * color, 1.0 - 2.0 * (1.0 - below) * (1.0 - color), step(0.5, below));
                }
                gl_FragColor = vec4(color * cover, cover);
            }
        """
    }
}
