// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "source.h"

/** Whether at least 98% of the picture is black or almost black. */
bool isBlack(const AVFrame* frame);

/**
 * The first black frame from first to last, or with backward the last one. -1 if there is none. Has to
 * decode every frame on the way.
 */
int findBlack(const Source& source, int first, int last, bool backward, const Progress& progress);
