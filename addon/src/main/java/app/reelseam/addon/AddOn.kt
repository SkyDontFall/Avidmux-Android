// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.addon

import android.content.Context
import android.content.pm.PackageManager

/**
 * What ReelSeam and its add-ons agree on: the ReelSeam Add-On Protocol, described in docs/add-ons.md.
 *
 * An add-on is an app of its own with a service that answers to [ACTION] and that only the holder of the [permission] can use. The
 * manifest says for this service which versions of the protocol it speaks and what it can do, so that ReelSeam knows it without starting it.
 */
object AddOn {
    /** The newest version of the protocol that this code speaks, and the oldest. */
    const val PROTOCOL = 1
    const val OLDEST_PROTOCOL = 1

    const val ACTION = "app.reelseam.addon.ADD_ON"

    // Meta-data of the service.
    const val META_OLDEST = "app.reelseam.addon.oldest"
    const val META_NEWEST = "app.reelseam.addon.newest"
    /** One of the capabilities below. */
    const val META_CAPABILITY = "app.reelseam.addon.capability"
    /** For captions: the two letters (rarely three) of each language, with commas between them. */
    const val META_LANGUAGES = "app.reelseam.addon.languages"

    /**
     * Speech to text. In: one channel of 16-bit samples, little endian, [CAPTIONS_RATE] a second. Out: UTF-8, a line for each phrase,
     * `{"words":[[from, to, "text"], ...]}` with times in milliseconds; a text begins with a space if one belongs before it. The request has
     * [SAMPLES] and, if it is known, [LANGUAGE]; the result has the [LANGUAGE], or none if nobody speaks.
     */
    const val CAPTIONS = "captions"
    const val CAPTIONS_RATE = 16000

    // Names in requests and results.
    const val VERSION = "protocol"
    const val SAMPLES = "samples"
    const val LANGUAGE = "language"

    /** Declared by ReelSeam. It has the app's ID in its name, so that a copy for tests has one of its own. */
    fun permission(mainApp: String) = "$mainApp.permission.ADD_ON"

    /** Whether both apps have the same signing key. */
    fun sameKey(context: Context, uid: Int): Boolean =
        context.packageManager.checkSignatures(context.applicationInfo.uid, uid) == PackageManager.SIGNATURE_MATCH

    enum class Problem(val code: Int) {
        /** The add-on could not do it. */
        Failed(0),
        /** It has another job. */
        Busy(1),
        /** The caller has another signing key. */
        Denied(2),
        /** It does not speak this version. */
        Protocol(3),
        /** The request or the input is not as it should be. */
        Request(4),
        /** There is not enough memory. */
        Memory(5);

        companion object {
            fun of(code: Int) = entries.find { it.code == code } ?: Failed
        }
    }
}

/** Ends a job. The [message] is for the user. */
class AddOnException(val problem: AddOn.Problem, message: String, cause: Throwable? = null) : Exception(message, cause)
