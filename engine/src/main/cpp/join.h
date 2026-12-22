// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "source.h"

/**
 * Why other cannot follow first in one track without re-encoding: a phrase naming the property that
 * differs, such as "the resolution is 640×360 instead of 1280×720". Empty if it can.
 */
std::string joinProblem(const Source& first, const Source& other);

/**
 * Whether copying these videos, which can be joined, needs their parameter sets inside the stream: they
 * have different ones, or one of them changes its own on the way.
 */
bool needsSetsInStream(const Source& first, const Source& other);
