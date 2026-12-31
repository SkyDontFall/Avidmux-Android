// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.captions

/** The engine in C++. [Speech] is the way to use it. */
internal object Native {
    init {
        System.loadLibrary("reelseam_captions")
    }

    external fun prepare(folder: String?)
    external fun open(speech: Int, speechFrom: Long, speechLength: Long, voice: Int, voiceFrom: Long, voiceLength: Long, threads: Int): Long
    external fun close(handle: Long)
    /** For any thread, while the handle is open. */
    external fun cancel(handle: Long)
    /** False if it was cancelled. */
    external fun run(handle: Long, language: String, job: Job): Boolean

    /** Called on the thread of [run]. What these throw comes out of it. */
    interface Job {
        /** Puts at most [most] samples there and says how many, 0 at the end. */
        fun read(to: ShortArray, most: Int): Int
        /** A line of JSON, as the protocol has it. */
        fun phrase(line: ByteArray)
        fun language(name: String)
        fun done(samples: Long)
    }
}

/** A problem in the engine. The message is for the user. */
class EngineException(message: String) : Exception(message)
