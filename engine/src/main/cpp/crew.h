// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <functional>

/**
 * Does the parts 0 to parts - 1 of a job at the same time, on several processor cores, and returns when all are done. If the
 * other threads are busy with another job, the caller's does it alone.
 */
void inParts(int parts, const std::function<void(int)>& job);

/** The same for the rows of a picture, in runs of an even number of rows. */
void inRows(int rows, const std::function<void(int from, int to)>& job);
