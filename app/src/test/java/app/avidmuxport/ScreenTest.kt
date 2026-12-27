// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.ActivityManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onSiblings
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.espresso.IdlingPolicies
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The whole app on the desktop, used through its screen. Set SCREENSHOTS to a folder to see it. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HostParcelFileDescriptor::class])
abstract class ScreenTest {
    @get:Rule(order = 0) val host = HostEngine()
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()

    @Before
    fun failSoon() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    /** Robolectric's phone has none. */
    @Before
    fun hasMuchMemory() = freeMemoryIs(8_000_000_000)

    protected fun freeMemoryIs(bytes: Long) =
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = bytes })

    protected val model get() = ViewModelProvider(screen.activity)[EditorViewModel::class.java]
    protected val state get() = model.state.value
    protected val draft get() = state.draft!!

    protected fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out: $what, ${describe()}", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(10)
        }
        screen.waitForIdle()
    }

    private fun describe() = state.run {
        "message $message, opening $opening, draft ${draft != null}, received ${received.size}, session ${lastSession != null}"
    }

    protected fun picture(name: String) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        screen.waitForIdle()
        val main = screen.activity.window.decorView
        val bitmap = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
        // Menus and sheets are windows of their own.
        for (view in WindowInspector.getGlobalWindowViews()) Canvas(bitmap).run {
            val at = IntArray(2).also(view::getLocationOnScreen)
            translate(at[0].toFloat(), at[1].toFloat())
            view.draw(this)
        }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun open(vararg names: String) = open(*names.map(host::clip).toTypedArray())

    protected fun open(vararg files: Uri) {
        model.open(files.toList())
        waitFor("opened") { state.opening == null && state.draft != null }
        // On a slow computer, the message about playing could otherwise come between closing it and a click, and take the click.
        waitFor("player") { state.playbackProblem != null || model.player.playbackState == Player.STATE_READY }
    }

    protected fun press(label: String) {
        closePlayProblem()
        screen.onNodeWithContentDescription(label).performScrollTo().performClick()
        screen.waitForIdle()
    }

    protected fun choose(text: String) {
        closePlayProblem()
        screen.onNodeWithText(text).performClick()
        screen.waitForIdle()
    }

    /** Without the decoders of a phone, the app says that it cannot play the video. That lies over the lowest buttons. */
    protected fun closePlayProblem(): Boolean {
        val problem = screen.onAllNodes(hasText("This phone cannot play", substring = true) or hasText("Image sequences can only be played", substring = true))
        if (problem.fetchSemanticsNodes().isEmpty()) return false
        problem.onFirst().onSiblings().filterToOne(hasText("OK")).performClick()
        return true
    }

    /** After "Export…". That message can appear just before the tap and take it, so the button is tapped again then. */
    protected fun waitForSheet(isOpen: () -> Boolean) = waitFor("sheet") {
        isOpen() || closePlayProblem().also { if (it) choose("Export…") } && isOpen()
    }

    /** Jumps with the "Go to…" panel, which stays open. */
    protected fun goTo(place: String) {
        if (screen.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isEmpty()) choose("Go to…")
        closePlayProblem()
        screen.onNodeWithText(place).performScrollTo().performClick()
        screen.waitForIdle()
    }

    /** Turns the phone. As Android does, starts the activity again unless its manifest says that it handles all of this itself. */
    protected fun turn(qualifiers: String) {
        val activity = screen.activity
        val handled = activity.packageManager.getActivityInfo(activity.componentName, 0).configChanges
        val needed = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT
        RuntimeEnvironment.setQualifiers(qualifiers)
        if (handled and needed == needed) screen.runOnUiThread {
            val now = RuntimeEnvironment.getApplication().resources.configuration
            @Suppress("DEPRECATION") activity.resources.updateConfiguration(now, null)
            for (view in WindowInspector.getGlobalWindowViews()) view.dispatchConfigurationChanged(now)
        } else screen.activityRule.scenario.recreate()
        screen.waitForIdle()
        assertEquals("land" in qualifiers, screen.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    /** Tells every window that a keyboard of this height is open. */
    protected fun keyboard(heightDp: Int) {
        val height = (heightDp * screen.activity.resources.displayMetrics.density).toInt()
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .setVisible(WindowInsetsCompat.Type.ime(), height > 0).build()
        screen.runOnUiThread { for (view in WindowInspector.getGlobalWindowViews()) ViewCompat.dispatchApplyWindowInsets(view, insets) }
        screen.waitForIdle()
    }

    /** The number that testclips/make.py drew into this picture. */
    protected fun numberIn(picture: Bitmap): Int {
        val bar = picture.width / 16
        return (0..<12).sumOf { k -> if (Color.green(picture.getPixel((k + 2) * bar + bar / 2, picture.height - picture.height / 16)) > 128) 1 shl k else 0 }
    }

    /** How far the colors of these pictures are apart on average. */
    protected fun difference(a: Bitmap, b: Bitmap): Double {
        assertEquals("size", a.width to a.height, b.width to b.height)
        var sum = 0L
        var count = 0
        for (y in 1..<a.height step 3) for (x in 1..<a.width step 3) {
            val (one, two) = a.getPixel(x, y) to b.getPixel(x, y)
            sum += abs(Color.red(one) - Color.red(two)) + abs(Color.green(one) - Color.green(two)) + abs(Color.blue(one) - Color.blue(two))
            count += 3
        }
        return sum.toDouble() / count
    }

    /** The source frames of the edit, as file name and range. */
    protected fun parts() = draft.timeline.segments.map { "${state.videos.getValue(it.source).name.substringBefore('.')} ${it.frames}" }

    /** Marks exactly these frames. Begins with everything marked, as a marker set beyond the other one swaps with it. */
    protected fun mark(range: IntRange) {
        model.markAll()
        model.goTo(range.first); model.setStart(); model.goTo(range.last + 1); model.setEnd()
        screen.waitForIdle()
        assertEquals(range, draft.markers.frames)
    }
}
