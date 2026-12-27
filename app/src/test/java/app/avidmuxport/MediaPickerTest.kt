// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.app.Activity
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The app's own list of the videos on the phone, and what Android lets it see. */
class MediaPickerTest : ScreenTest() {
    private val phone get() = shadowOf(RuntimeEnvironment.getApplication())
    private val asked get() = shadowOf(screen.activity).lastRequestedPermission
    private val both = arrayOf(READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)

    private lateinit var oldest: Uri
    private lateinit var newest: Uri
    private lateinit var middle: Uri

    private fun addVideos() {
        oldest = host.media.addForeign("oldest.mp4", "h264_bf.mp4", added = 100)
        newest = host.media.addForeign("newest.mp4", "insert.mp4", added = 300)
        middle = host.media.addForeign("middle.mp4", "h264_bf.mp4", added = 200)
        host.media.addForeign("being written.mp4", "h264_bf.mp4", added = 400, pending = true)
    }

    private fun exists(text: String) = screen.onAllNodes(hasText(text, substring = true) or hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    /** The names in the list, in its order. */
    private fun listed() = screen.onAllNodes(isToggleable()).fetchSemanticsNodes()
        .map { node -> node.config[SemanticsProperties.Text].map { it.text }.first { it.endsWith(".mp4") } }

    private fun show(menu: String = "Open video or project", item: String = "From this phone's videos") {
        choose(menu)
        choose(item)
        waitFor("list") { exists("Videos on this phone") }
        settle()
    }

    /** Lets the background read the list, which has no end that one could see. */
    private fun settle() = repeat(30) { Thread.sleep(10); screen.waitForIdle() }

    /** What the user answers to Android's question. */
    private fun answer(vararg granted: String) {
        phone.denyPermissions(*both, READ_EXTERNAL_STORAGE)
        phone.grantPermissions(*granted)
        val question = asked
        screen.runOnUiThread {
            // As Android does before it hands over the answer. Until then it refuses to ask again.
            ReflectionHelpers.setField(Activity::class.java, screen.activity, "mHasCurrentPermissionsRequest", false)
            @Suppress("DEPRECATION") screen.activity.onRequestPermissionsResult(
                question.requestCode, question.requestedPermissions,
                question.requestedPermissions.map { if (it in granted) PERMISSION_GRANTED else PERMISSION_DENIED }.toIntArray(),
            )
        }
        settle()
    }

    /** The user goes to another app, does [change] there, and comes back. */
    private fun away(change: () -> Unit) {
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        change()
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }

    @Test
    fun everythingAllowed() {
        addVideos()
        assertNull("no question at the start", asked)
        show()
        assertArrayEquals(both, asked.requestedPermissions)
        answer(*both)
        assertEquals("the newest first, and none that is still being written", listOf("newest.mp4", "middle.mp4", "oldest.mp4"), listed())
        assertFalse(exists("Allow"))
        assertTrue(exists("0:12"))
        screen.onNodeWithText("Open").assertIsNotEnabled()
        // The order of the choice counts.
        choose("oldest.mp4")
        screen.onNodeWithText("Open").assertIsEnabled()
        choose("middle.mp4")
        choose("newest.mp4")
        choose("middle.mp4")
        screen.onNode(isToggleable() and hasText("newest.mp4")).assertIsOn()
        screen.onNode(isToggleable() and hasText("middle.mp4")).assertIsOff()
        picture("picker_all")
        choose("Open: 2 videos")
        waitFor("opened") { state.opening == null && state.draft != null }
        assertEquals(listOf(oldest, newest), draft.timeline.segments.map { state.videos.getValue(it.source).uri })
        assertFalse("the list has closed", exists("Videos on this phone"))
        assertNull("they can be opened again later", state.message)
        assertEquals(listOf("newest.mp4", "oldest.mp4"), state.recents.map { it.name }.sorted())
    }

    @Test
    fun someAllowed() {
        addVideos()
        show()
        host.media.chosen += middle.lastPathSegment!!.toLong()
        answer(READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(listOf("middle.mp4"), listed())
        picture("picker_some")
        choose("Allow more videos")
        assertArrayEquals(both, asked.requestedPermissions)
        host.media.chosen += oldest.lastPathSegment!!.toLong()
        answer(READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(listOf("middle.mp4", "oldest.mp4"), listed())
        choose("middle.mp4")
        // The user takes one back in Android's settings: it is neither listed nor opened.
        away { host.media.chosen -= middle.lastPathSegment!!.toLong() }
        assertEquals(listOf("oldest.mp4"), listed())
        screen.onNodeWithText("Open").assertIsNotEnabled()
        choose("oldest.mp4")
        choose("Open")
        waitFor("opened") { state.opening == null && state.draft != null }
        assertNull(state.message)
    }

    @Test
    fun nothingAllowed() {
        addVideos()
        show()
        val first = asked
        answer()
        assertEquals(emptyList<String>(), listed())
        assertTrue(exists("Android does not let this app see your videos"))
        picture("picker_none")
        Espresso.pressBack()
        screen.waitForIdle()
        assertFalse(exists("Videos on this phone"))
        show()
        assertTrue("asks only once by itself", first === asked)
        choose("Android's settings")
        val opened = shadowOf(screen.activity).nextStartedActivityForResult?.intent ?: shadowOf(screen.activity).nextStartedActivity
        assertTrue("$opened", generateSequence(opened) { shadowOf(screen.activity).nextStartedActivity }.any { it.action == ACTION_APPLICATION_DETAILS_SETTINGS && it.data == Uri.parse("package:${screen.activity.packageName}") })
        away { phone.grantPermissions(*both) }
        assertEquals("seen when the user comes back", 3, listed().size)
        assertTrue(exists("Close"))
        screen.onNodeWithContentDescription("Close").performClick()
        choose("Open video or project")
        assertTrue("the others stay", exists("From gallery") && exists("From files (projects, MKV, AVI…)"))
    }

    @Test
    fun askingAgain() {
        addVideos()
        show()
        val first = asked
        answer()
        choose("Allow access")
        assertTrue(first !== asked)
        answer(*both)
        assertEquals(3, listed().size)
    }

    @Test
    @Config(sdk = [33])
    fun allOrNothingBeforeAndroid14() {
        addVideos()
        show()
        assertArrayEquals(arrayOf(READ_MEDIA_VIDEO), asked.requestedPermissions)
        answer(READ_MEDIA_VIDEO)
        assertEquals(3, listed().size)
        assertFalse(exists("Allow more videos"))
    }

    @Test
    @Config(sdk = [30])
    fun allOrNothingBeforeAndroid13() {
        addVideos()
        show()
        assertArrayEquals(arrayOf(READ_EXTERNAL_STORAGE), asked.requestedPermissions)
        answer(READ_EXTERNAL_STORAGE)
        assertEquals(3, listed().size)
        assertFalse(exists("Allow more videos"))
    }

    @Test
    fun addingFromTheList() {
        addVideos()
        phone.grantPermissions(*both)
        open("h264_bf.mp4")
        model.goTo(10)
        show("Add video", "Before this frame, from this phone's videos")
        assertNull("nothing to ask for", asked)
        assertFalse("what lies under the list is not read out", exists("Export…"))
        choose("newest.mp4")
        choose("Add before this frame")
        waitFor("inserted") { state.opening == null && draft.timeline.segments.size == 3 }
        show("Add video", "At the end, from this phone's videos")
        picture("picker_adding")
        choose("oldest.mp4")
        choose("Add at the end")
        waitFor("appended") { state.opening == null && draft.timeline.segments.size == 4 }
        val names = draft.timeline.segments.map { state.videos.getValue(it.source).name }
        assertEquals(listOf("h264_bf.mp4", "newest.mp4", "h264_bf.mp4", "oldest.mp4"), names)
    }

    @Test
    fun theListStaysWhenThePhoneTurns() {
        addVideos()
        phone.grantPermissions(*both)
        show()
        choose("middle.mp4")
        turn("w830dp-h392dp-land-xhdpi")
        settle()
        screen.onNode(isToggleable() and hasText("middle.mp4")).assertIsOn()
        picture("picker_landscape")
        screen.activityRule.scenario.recreate()
        settle()
        screen.onNode(isToggleable() and hasText("middle.mp4")).assertIsOn()
        assertNull(asked)
    }

    /** Not tested through the app, as Robolectric gives every app a lasting permission for every address. */
    @Test
    fun whatIsOnlyLentIsNotForLater() {
        addVideos()
        val library = MediaLibrary(screen.activity)
        host.media.shared += middle.lastPathSegment!!.toLong()
        assertFalse("lent by another app", library.shows(middle))
        phone.grantPermissions(READ_MEDIA_VISUAL_USER_SELECTED)
        host.media.chosen += oldest.lastPathSegment!!.toLong()
        assertFalse(library.shows(middle))
        assertTrue("chosen by the user", library.shows(oldest))
        phone.grantPermissions(*both)
        assertTrue(library.shows(middle))
        assertTrue(library.shows(Uri.parse("content://media/external_primary/video/media/${middle.lastPathSegment}")))
        for (other in listOf(
            "content://media/external/video/media/99", "content://media/external/images/media/${middle.lastPathSegment}", "content://media/external/video/media",
            "content://media/picker/0/com.android.providers.media.photopicker/media/${middle.lastPathSegment}", "content://clips/h264_bf.mp4",
        )) assertFalse(other, library.shows(Uri.parse(other)))
    }

    /** The user takes the access away. Android then stops the app; the edit must still be there. */
    @Test
    fun theEditSurvivesWithoutTheAccess() {
        addVideos()
        phone.grantPermissions(*both)
        show()
        choose("oldest.mp4")
        choose("Open")
        waitFor("opened") { state.opening == null && state.draft != null }
        mark(0..4)
        model.deleteMarked()
        val left = draft.timeline.frameCount
        val session = RuntimeEnvironment.getApplication().getFileStreamPath("session.json")
        waitFor("session kept") { session.exists() }
        phone.denyPermissions(*both)
        val next = EditorViewModel(RuntimeEnvironment.getApplication())
        waitFor("offered") { next.state.value.lastSession != null }
        next.continueSession()
        waitFor("asked for the file") { next.state.value.missing != null }
        assertEquals("oldest.mp4", next.state.value.missing!!.name)
        assertTrue(next.state.value.missing!!.problem, "did not allow" in next.state.value.missing!!.problem)
        next.locate(host.clip("h264_bf.mp4"))
        waitFor("continued") { next.state.value.run { draft != null && opening == null } }
        assertEquals(left, next.state.value.draft!!.timeline.frameCount)
    }

    /** An export that Android stopped leaves a hidden file. With access to all videos, the list also has those of other apps. */
    @Test
    fun onlyOwnRestsAreRemoved() {
        phone.grantPermissions(*both)
        val foreign = host.media.addForeign("recording.mp4", "h264_bf.mp4", added = 100, pending = true)
        val own = host.media.addForeign("rest.mp4", "h264_bf.mp4", added = 200, pending = true, owner = screen.activity.packageName)
        val finished = host.media.addForeign("saved.mp4", "h264_bf.mp4", added = 300, owner = screen.activity.packageName)
        ExportManager(RuntimeEnvironment.getApplication(), (RuntimeEnvironment.getApplication() as App).log)
        waitFor("removed") { own.lastPathSegment!!.toLong() !in host.media.entries }
        assertEquals(listOf(foreign, finished).map { it.lastPathSegment!!.toLong() }, host.media.entries.keys.toList())
    }

    @Test
    fun anotherVideoClosesTheList() {
        addVideos()
        phone.grantPermissions(*both)
        show()
        host.media.shared += middle.lastPathSegment!!.toLong()
        screen.runOnUiThread { model.open(listOf(middle)) }
        waitFor("opened") { state.opening == null && state.draft != null }
        assertFalse(exists("Videos on this phone"))
    }
}
