// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "effects.h"
#include "source.h"

/**
 * The part of the picture inside of its black borders, as effects.turn, mirrored and flipped show it, found in 24 frames
 * from first to last. Without a width if there is no border, or if all of these frames are black.
 */
Effects::Crop findBorders(const Source& source, int first, int last, const Effects& effects, const Progress& progress);
