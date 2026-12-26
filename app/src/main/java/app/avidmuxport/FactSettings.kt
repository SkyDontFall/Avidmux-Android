// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.avidmuxport.engine.Container
import app.avidmuxport.engine.Fact
import app.avidmuxport.engine.Tag
import app.avidmuxport.engine.VideoInfo
import app.avidmuxport.engine.SubtitleInfo
import app.avidmuxport.engine.stores
import app.avidmuxport.engine.storesSubtitles
import app.avidmuxport.engine.tagsOf
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

val Fact.label: String
    get() = when (this) {
        Fact.Place -> "Place"
        Fact.Date -> "Date"
        Fact.Title -> "Title"
        Fact.Comment -> "Comment"
        Fact.Person -> "People"
        Fact.Device -> "Camera"
        Fact.Other -> "Other notes"
    }

/** The value as people write it: a place in degrees, a time in the phone's own time zone. */
val Tag.readable: String
    get() {
        val text = value.trim()
        PLACE.matchEntire(text)?.let { m ->
            return "${plain(m.groupValues[1].toDouble())}°, ${plain(m.groupValues[2].toDouble())}°"
        }
        if (key.lowercase() == "creation_time") try {
            return TIME.format(Instant.parse(text).atZone(ZoneId.systemDefault()))
        } catch (_: DateTimeParseException) {
        }
        return text
    }

private val PLACE = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)(?:[+-]\\d+(?:\\.\\d+)?)?/?.*")
private val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)

/**
 * What the video tells beside its picture and sound, and which of that new files may repeat. A place is always in sight,
 * also if only [subtitles] tell it; the rest is folded away until someone wants it.
 */
@Composable
fun FactSettings(info: VideoInfo, container: Container, subtitles: List<SubtitleInfo>, leaveOut: Set<Fact>, onLeaveOut: (Set<Fact>) -> Unit) {
    val inText = subtitles.any { it.tellsPlace }
    val found = Fact.entries.associateWith(info::tagsOf).filter { (fact, tags) -> tags.isNotEmpty() || fact == Fact.Place && inText }
    if (found.isEmpty() || container.isRaw) return
    var open by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun row(fact: Fact) {
        val tags = found.getValue(fact)
        val texts = fact == Fact.Place && inText
        val possible = tags.any(container::stores) || texts && container.storesSubtitles
        val kept = fact !in leaveOut
        SwitchRow(
            if (fact == Fact.Place) "Keep the place" else fact.label,
            (tags.map { it.readable }.distinct() + listOfNotNull("in the subtitles".takeIf { texts })).joinToString().replaceFirstChar { it.uppercase() },
            when {
                !possible -> "${container.label} files cannot store this."
                fact != Fact.Place -> null
                kept -> "Everyone who gets the new file can see where this was."
                else -> "The new file does not say where this was."
            },
            kept && possible, possible,
        ) { onLeaveOut(if (it) leaveOut - fact else leaveOut + fact) }
    }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        if (Fact.Place in found) row(Fact.Place)
        val rest = found.keys - Fact.Place
        if (rest.isEmpty()) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (kept, lost) = rest.partition { it !in leaveOut && found.getValue(it).any(container::stores) }
            fun names(facts: List<Fact>) = listOfNames(facts.map { it.label.lowercase() }, "and")
            Text(
                listOfNotNull(
                    "Keeps ${names(kept)}".takeIf { kept.isNotEmpty() },
                    (if (kept.isEmpty()) "Leaves out ${names(lost)}" else "leaves out ${names(lost)}").takeIf { lost.isNotEmpty() },
                ).joinToString(", ") + " of the original",
                Modifier.weight(1f),
            )
            TextButton({ open = !open }) { Text(if (open) "Hide" else "Change") }
        }
        if (open) rest.forEach { row(it) }
    }
}

/** Something to turn on or off, with what it is about and what that means. */
@Composable
fun SwitchRow(title: String, value: String?, note: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange).padding(vertical = 4.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.weight(1f)) {
        Text(title)
        value?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = quiet) }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet) }
    }
    Switch(on, null, enabled = enabled)
}
