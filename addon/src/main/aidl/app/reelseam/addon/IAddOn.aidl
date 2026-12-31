// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam.addon;

import android.os.ParcelFileDescriptor;
import app.reelseam.addon.IAddOnListener;

/** What every add-on offers. Later versions add methods at the end and never change these. No call waits for the add-on. */
oneway interface IAddOn {
    /**
     * Starts a job. The request is JSON with the number of the protocol and what the capability needs (see AddOn.kt). The add-on reads the
     * input to its end and writes the output; both can be pipes. The listener is told exactly once how the job ended, unless the add-on dies.
     */
    void start(String request, in ParcelFileDescriptor input, in ParcelFileDescriptor output, IAddOnListener listener) = 0;
    /** Ends the job of this listener, if it runs. Nothing more is told about it. */
    void cancel(IAddOnListener listener) = 1;
}
