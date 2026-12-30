// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.provider.Settings.Global
import app.reelseam.engine.ExportMode
import app.reelseam.engine.Project
import app.reelseam.engine.SoundContainer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Where a job stands. [Running], [Complete], [Published] and [Done] are the four steps of its life, each written down
 * before the next one is taken.
 */
enum class JobState {
    Waiting,
    /** Writing its file, which nothing else can see. */
    Running,
    /** The file is written and on the storage, but not yet seen. */
    Complete,
    /** Seen by other apps. */
    Published,
    Done,
    Failed,
    NeedsSpace,
    NeedsFile,
    /** The finished file was gone before it could be shown. */
    ResultMissing;

    val canTryAgain get() = this == Failed || this == NeedsSpace || this == NeedsFile || this == ResultMissing
}

/** The process that runs a job, and what tells a restart of the phone or an update of the app. */
data class Run(val pid: Int, val boot: Int, val updated: Long, val startedAt: Long)

/**
 * An export that waits its turn. [project] is the whole edit as a project file, whose markers, name and export choices say
 * what comes out. A null [mode] saves only audio track number [track].
 */
data class QueuedJob(
    val title: String,
    val project: String,
    val mode: ExportMode?,
    val track: Int = 0,
    val sound: SoundContainer? = null,
    val phoneDecoder: Boolean = false,
    val id: Long = 0,
    val state: JobState = JobState.Waiting,
    val strikes: Int = 0,
    /** Why it waits or failed, or what to know about its file. */
    val note: String? = null,
    /** The file it writes or wrote, and the folder that one is in. */
    val output: String? = null,
    val folder: String? = null,
    /** What that file is called in the end. */
    val saved: String? = null,
    val run: Run? = null,
    /** It used up a whole time limit of Android alone, so it only runs while the app is seen. */
    val needsForeground: Boolean = false,
    /** The address of the file that a job in [JobState.NeedsFile] could not use. */
    val missing: String? = null,
) {
    init {
        require((mode == null) == (sound != null)) { "bad kind of job" }
    }

    /** [project], read once. */
    val parsed: Project by lazy { Project.fromJson(project) }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("project", project)
        .put("mode", mode?.name).put("track", track).put("sound", sound?.name).put("phoneDecoder", phoneDecoder)
        .put("state", state.name).put("strikes", strikes).put("note", note).put("output", output).put("folder", folder).put("saved", saved)
        .put("run", run?.let { JSONObject().put("pid", it.pid).put("boot", it.boot).put("updated", it.updated).put("startedAt", it.startedAt) })
        .put("needsForeground", needsForeground).put("missing", missing)

    companion object {
        fun fromJson(json: JSONObject) = json.run {
            fun text(name: String) = if (isNull(name)) null else getString(name)
            QueuedJob(
                getString("title"), getString("project"), text("mode")?.let(ExportMode::valueOf), getInt("track"),
                text("sound")?.let(SoundContainer::valueOf), getBoolean("phoneDecoder"), getLong("id"), JobState.valueOf(getString("state")),
                getInt("strikes"), text("note"), text("output"), text("folder"), text("saved"),
                optJSONObject("run")?.run { Run(getInt("pid"), getInt("boot"), getLong("updated"), getLong("startedAt")) },
                getBoolean("needsForeground"), text("missing"),
            )
        }
    }
}

/** The files that jobs write, in the phone's shared storage. */
interface Outputs {
    enum class State { Pending, Visible, Missing }

    fun state(uri: String): State

    /** Lets others see the file, and returns the name it has then. */
    fun publish(uri: String, name: String): String?

    fun delete(uri: String)
}

/** Two interruptions that the app may have caused, and a job does not run again by itself. */
const val MOST_STRIKES = 2

private const val MOST_DONE = 20

/**
 * The jobs in the order in which they run. Each change is in [file] before this returns, so that it survives the end of
 * the process at any moment.
 */
class JobQueue(private val file: File, private val log: (Exception) -> Unit = {}) {
    private var lastId = 0L
    private val _jobs = MutableStateFlow(read())
    val jobs: StateFlow<List<QueuedJob>> = _jobs.asStateFlow()

    private fun read(): List<QueuedJob> {
        if (!file.exists()) return emptyList()
        val text = file.readText()
        return try {
            val json = JSONObject(text)
            require(json.getInt("version") == VERSION) { "a queue of another version" }
            lastId = json.getLong("lastId")
            val array = json.getJSONArray("jobs")
            List(array.length()) { QueuedJob.fromJson(array.getJSONObject(it)) }
        } catch (e: Exception) {
            if (e !is JSONException && e !is IllegalArgumentException) throw e
            log(e)
            // Kept for a look at it, as the next change writes over the file.
            file.copyTo(File(file.path + ".damaged"), overwrite = true)
            emptyList()
        }
    }

    private fun write(jobs: List<QueuedJob>) {
        val json = JSONObject().put("version", VERSION).put("lastId", lastId).put("jobs", JSONArray(jobs.map { it.toJson() }))
        // Not AtomicFile, which cannot write over a file in the tests on Windows.
        val new = File(file.path + ".new")
        FileOutputStream(new).use {
            it.write(json.toString().toByteArray())
            it.fd.sync()
        }
        Files.move(new.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        _jobs.value = jobs
    }

    /** Puts [job] at the end and returns it with its number. */
    fun add(job: QueuedJob): QueuedJob = add(listOf(job)).single()

    /** All of [new] or, if the file cannot be written, none. */
    @Synchronized
    fun add(new: List<QueuedJob>): List<QueuedJob> {
        val added = new.map { it.copy(id = ++lastId) }
        // Only so many finished jobs stay to be looked at.
        val old = jobs.value.filter { it.state == JobState.Done }.dropLast(MOST_DONE).map { it.id }.toSet()
        write(jobs.value.filter { it.id !in old } + added)
        return added
    }

    /** Changes job number [id], or removes it if [change] gives null. Returns what it is now. */
    @Synchronized
    fun change(id: Long, change: (QueuedJob) -> QueuedJob?): QueuedJob? {
        val job = jobs.value.find { it.id == id } ?: return null
        val new = change(job)
        if (new != job) write(jobs.value.mapNotNull { if (it.id == id) new else it })
        return new
    }

    /**
     * As [change], but if the file cannot be written, the job changes only in memory, and the next change that is written
     * holds this one, too. Only for changes that [recover] would make again after the end of the process.
     */
    @Synchronized
    fun changeAnyway(id: Long, change: (QueuedJob) -> QueuedJob?): QueuedJob? = try {
        change(id, change)
    } catch (e: IOException) {
        log(e)
        _jobs.value = jobs.value.mapNotNull { if (it.id == id) change(it) else it }
        this[id]
    }

    operator fun get(id: Long) = jobs.value.find { it.id == id }

    /** The one to run now. With the app unseen, a job that needs the foreground keeps waiting. */
    fun next(seen: Boolean): QueuedJob? = jobs.value.firstOrNull { it.state == JobState.Waiting && (seen || !it.needsForeground) }

    fun tryAgain(id: Long) = change(id) {
        if (!it.state.canTryAgain) it else it.copy(state = JobState.Waiting, strikes = 0, note = null, needsForeground = false, saved = null, missing = null)
    }

    /**
     * To be called once when the app starts, before anything else uses the queue or removes unfinished files. [strikes]
     * says whether the end of the process that ran a job may be the app's fault.
     */
    fun recover(outputs: Outputs, strikes: (Run) -> Boolean) {
        for (job in jobs.value) {
            when (job.state) {
                JobState.Running -> {
                    job.output?.let(outputs::delete)
                    val count = job.strikes + if (job.run?.let(strikes) == true) 1 else 0
                    changeAnyway(job.id) {
                        if (count >= MOST_STRIKES) it.copy(state = JobState.Failed, strikes = count, output = null, run = null, note = "The app stopped $count times during this export.")
                        else it.copy(state = JobState.Waiting, strikes = count, output = null, run = null)
                    }
                }
                JobState.Complete -> finish(job.id, outputs)
                JobState.Published -> changeAnyway(job.id) { it.copy(state = JobState.Done, run = null) }
                // Stopped on purpose, with a file that was not removed yet.
                else -> if (job.output != null && job.state != JobState.Done) {
                    outputs.delete(job.output)
                    changeAnyway(job.id) { it.copy(output = null) }
                }
            }
        }
    }

    /** Takes a [JobState.Complete] job through the last two steps. [step] is told after each one. */
    fun finish(id: Long, outputs: Outputs, step: (JobState) -> Unit = {}) {
        val job = this[id] ?: return
        val uri = job.output!!
        val saved = when (outputs.state(uri)) {
            Outputs.State.Pending -> outputs.publish(uri, job.title) ?: job.title
            Outputs.State.Visible -> job.saved ?: job.title
            Outputs.State.Missing -> {
                changeAnyway(id) { it.copy(state = JobState.ResultMissing, output = null, run = null, note = "The finished file was gone before it could be saved.") }
                return
            }
        }
        changeAnyway(id) { it.copy(state = JobState.Published, saved = saved) }
        step(JobState.Published)
        changeAnyway(id) { it.copy(state = JobState.Done, run = null) }
        step(JobState.Done)
    }

    private companion object {
        const val VERSION = 1
    }
}

/** Ends of a process that are not the app's fault: the user, or Android changing the app. */
@SuppressLint("InlinedApi") // plain numbers, which Android 10 does not report
private val BLAMELESS = setOf(
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
    15 /* PACKAGE_STATE_CHANGE, Android 14 */, 16 /* PACKAGE_UPDATED */,
)

@SuppressLint("InlinedApi")
private val BLAMED = setOf(
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY,
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_DEPENDENCY_DIED,
    ApplicationExitInfo.REASON_EXIT_SELF,
)

/**
 * Whether the end of the process of [run] counts against its job. [exit] is Android's reason for it, which Android 10 does
 * not keep. Without a clear one, a restart of the phone or an update of the app explains the end; anything else counts.
 */
fun isStrike(run: Run, now: Run, exit: Int?): Boolean = when (exit) {
    in BLAMELESS -> false
    in BLAMED -> true
    else -> run.boot == now.boot && run.updated == now.updated
}

fun thisRun(context: Context) = Run(
    Process.myPid(),
    Global.getInt(context.contentResolver, Global.BOOT_COUNT, 0),
    context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime,
    System.currentTimeMillis(),
)

fun exitReason(context: Context, run: Run): Int? {
    if (Build.VERSION.SDK_INT < 30) return null
    return context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, run.pid, 1)
        .firstOrNull()?.takeIf { it.timestamp >= run.startedAt }?.reason
}

/**
 * For tests of recovery, in debuggable builds only: a file "die_at" in the app's files folder that holds the name of a
 * [JobState] ends the process as soon as a job has reached that state.
 */
fun dieIfAsked(context: Context, state: JobState) {
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    val asked = File(context.filesDir, "die_at")
    if (!asked.exists() || asked.readText().trim() != state.name) return
    asked.delete()
    Process.killProcess(Process.myPid())
}
