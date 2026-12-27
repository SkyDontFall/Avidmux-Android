// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <vector>

#include "source.h"

/**
 * How much each frame from first to last looks like the start of a new scene, from 0 to 100. A frame counts only as far as it
 * differs more from the one before it than that one did, so that steady movement is no scene change. Decodes every frame.
 */
std::vector<float> sceneScores(const Source& source, int first, int last, const Progress& progress);
