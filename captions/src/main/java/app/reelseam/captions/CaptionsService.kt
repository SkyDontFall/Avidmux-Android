// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

import app.reelseam.addon.AddOnJob
import app.reelseam.addon.AddOnService
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONObject

/** What ReelSeam starts to get captions. The model is in memory only while a job runs. */
class CaptionsService : AddOnService() {
    override fun run(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob): JSONObject {
        Native.prepare(applicationInfo.nativeLibraryDir)
        return assets.openFd("speech.bin").use { speech ->
            assets.openFd("voice.bin").use { voice ->
                Speech(
                    ModelPlace(speech.parcelFileDescriptor.fd, speech.startOffset, speech.length),
                    ModelPlace(voice.parcelFileDescriptor.fd, voice.startOffset, voice.length), threads(),
                )
            }
        }.use { it.run(request, input, output, job) }
    }

    /** The fast processors of the phone: slow ones would hold up the others, which wait for each other after each step. */
    private fun threads(): Int {
        val speeds = List(Runtime.getRuntime().availableProcessors()) { n ->
            runCatching { File("/sys/devices/system/cpu/cpu$n/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }.filterNotNull()
        val slowest = speeds.minOrNull() ?: return 4
        return speeds.count { it > slowest }.let { if (it == 0) speeds.size else it }.coerceIn(2, 6)
    }
}
