// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.addon;

/** How a job of an add-on goes on. */
oneway interface IAddOnListener {
    /** How much is done, 0..1. */
    void progress(float done) = 0;
    /** Everything is written. The result is JSON with what the capability tells about the whole. */
    void finished(String result) = 1;
    /** The code is one of AddOn.Problem. The message is for the user. */
    void failed(int code, String message) = 2;
}
