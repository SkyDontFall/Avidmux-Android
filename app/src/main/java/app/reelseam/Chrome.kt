// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The app's look on Material's parts, which bring the size for fingers, what screen readers say, and the disabled state.

private val ButtonRoom = PaddingValues(horizontal = 14.dp)
private val ButtonTall = Modifier.heightIn(min = 36.dp)

/** The one main action on the screen, in white. */
@Composable
fun RayPrimaryButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonRoom, content: @Composable RowScope.() -> Unit,
) = Button(
    onClick, modifier.then(ButtonTall), enabled, MaterialTheme.shapes.medium,
    ButtonDefaults.buttonColors(disabledContainerColor = ReelColors.SurfaceElevated, disabledContentColor = ReelColors.Ash), contentPadding = contentPadding, content = content,
)

/** Every other button that is more than a text. */
@Composable
fun RayTertiaryButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonRoom, content: @Composable RowScope.() -> Unit,
) = OutlinedButton(
    onClick, modifier.then(ButtonTall), enabled, MaterialTheme.shapes.medium,
    ButtonDefaults.outlinedButtonColors(ReelColors.SurfaceElevated, ReelColors.Primary, ReelColors.SurfaceElevated, ReelColors.Ash),
    border = BorderStroke(1.dp, ReelColors.Hairline), contentPadding = contentPadding, content = content,
)

/** Something to turn on or off, or one of several choices. */
@Composable
fun RayChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, enabled: Boolean = true) = FilterChip(
    selected, onClick, label, enabled = enabled, shape = CircleShape,
    colors = FilterChipDefaults.filterChipColors(
        labelColor = ReelColors.Mute, disabledLabelColor = ReelColors.Stone, selectedContainerColor = ReelColors.Hairline, selectedLabelColor = ReelColors.Primary,
    ),
    border = FilterChipDefaults.filterChipBorder(enabled, selected, ReelColors.Hairline, ReelColors.HairlineStrong, selectedBorderWidth = 1.dp),
)

/** Opens one of the panels. [says] tells screen readers more than its [text]. */
@Composable
fun RayPillTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, says: String? = null) = Surface(
    selected, onClick, modifier.semantics { role = Role.Tab; if (says != null) contentDescription = says }, shape = CircleShape,
    color = if (selected) ReelColors.Hairline else ReelColors.SurfaceElevated, contentColor = if (selected) ReelColors.Primary else ReelColors.Body,
    border = BorderStroke(1.dp, if (selected) ReelColors.HairlineStrong else ReelColors.Hairline),
) {
    Box(Modifier.heightIn(min = 32.dp).padding(horizontal = 6.dp), Alignment.Center) {
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

/** A small key, for facts about the video and steps in time. */
@Composable
fun RayKeycap(label: String, modifier: Modifier = Modifier) = Box(
    modifier.clip(MaterialTheme.shapes.extraSmall).background(Brush.verticalGradient(listOf(ReelColors.SurfaceCard, ReelColors.Surface)))
        .border(1.dp, ReelColors.Hairline, MaterialTheme.shapes.extraSmall).padding(horizontal = 5.dp, vertical = 1.dp),
    Alignment.Center,
) { Text(label, maxLines = 1, softWrap = false, color = LocalContentColor.current, style = MaterialTheme.typography.labelSmall) }

/** A part of a screen or sheet with a border of its own. */
@Composable
fun RayCard(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(12.dp), spacing: Arrangement.Vertical = Arrangement.Top, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier, MaterialTheme.shapes.large, ReelColors.Surface, border = BorderStroke(1.dp, ReelColors.Hairline)) {
        Column(Modifier.fillMaxWidth().padding(contentPadding), spacing, content = content)
    }

/** Something to know at a glance, in one of the accent colors. [under] is what it lies on. */
@Composable
fun RayBadge(text: String, color: Color, modifier: Modifier = Modifier, under: Color = Color.Transparent) = Text(
    text, modifier.clip(MaterialTheme.shapes.extraSmall).background(under).background(color.copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 2.dp),
    color, style = MaterialTheme.typography.labelSmall,
)

@Composable
fun RayMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(
    expanded, onDismissRequest, shape = MaterialTheme.shapes.medium, shadowElevation = 0.dp, tonalElevation = 0.dp, border = BorderStroke(1.dp, ReelColors.Hairline), content = content,
)

/** What few people need, folded away. */
@Composable
fun Advanced(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    RayCard(Modifier.fillMaxWidth(), PaddingValues()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            RayKeycap(if (open) "−" else "+")
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), content = content)
    }
}
