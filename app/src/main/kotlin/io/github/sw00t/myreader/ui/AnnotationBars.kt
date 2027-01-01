/*
 * MyReader, a private document viewer for Android.
 * Copyright (C) 2026 MyReader contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.sw00t.myreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.sw00t.myreader.R

private val HIGHLIGHT_NAMES = listOf(
    R.string.color_yellow, R.string.color_green, R.string.color_blue, R.string.color_pink, R.string.color_orange,
)
private val INK_NAMES = listOf(
    R.string.color_black, R.string.color_red, R.string.color_blue, R.string.color_green,
    R.string.color_yellow, R.string.color_purple,
)
private val WIDTH_NAMES = listOf(R.string.line_thin, R.string.line_medium, R.string.line_thick)

@Composable
private fun ToolbarSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.padding(12.dp),
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) { content() }
    }
}

@Composable
private fun ColorSwatch(color: Int, name: String, selected: Boolean, onClick: () -> Unit) {
    val ring = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(40.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = name
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (selected) 30.dp else 26.dp)
                .background(Color(color).copy(alpha = 1f), CircleShape)
                .border(if (selected) 3.dp else 1.dp, if (selected) ring else ring.copy(alpha = 0.3f), CircleShape),
        )
    }
}

@Composable
private fun Divider() {
    VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp))
}

/** Shown while text is selected: copy it, or highlight it in a color. */
@Composable
fun SelectionBar(onCopy: () -> Unit, onHighlight: ((Int) -> Unit)?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    ToolbarSurface(modifier) {
        IconButton(onClick = onCopy) {
            Icon(painterResource(R.drawable.ic_copy), stringResource(R.string.action_copy_text))
        }
        Divider()
        // Null on phones that cannot add highlights.
        if (onHighlight != null) {
            Palette.HIGHLIGHT.forEachIndexed { i, color ->
                val name = stringResource(R.string.highlight_in, stringResource(HIGHLIGHT_NAMES[i]))
                ColorSwatch(color, name, selected = false) { onHighlight(color) }
            }
            Divider()
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close_selection))
        }
    }
}

/** Shown after tapping a highlight: change its color or remove it. */
@Composable
fun HighlightBar(
    currentColor: Int,
    onColor: (Int) -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ToolbarSurface(modifier) {
        Palette.HIGHLIGHT.forEachIndexed { i, color ->
            ColorSwatch(color, stringResource(HIGHLIGHT_NAMES[i]), selected = color == currentColor) { onColor(color) }
        }
        Divider()
        IconButton(onClick = onRemove) {
            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.action_remove_highlight))
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close_selection))
        }
    }
}

/** Drawing mode: pen or eraser, line color and width, undo, done. */
@Composable
fun DrawBar(
    tool: DrawTool,
    canUndo: Boolean,
    onTool: (DrawTool) -> Unit,
    onUndo: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ToolbarSurface(modifier) {
        IconToggleButton(
            checked = tool.mode == DrawMode.Pen,
            onCheckedChange = { onTool(tool.copy(mode = DrawMode.Pen)) },
        ) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.action_pen)) }
        IconToggleButton(
            checked = tool.mode == DrawMode.Eraser,
            onCheckedChange = { onTool(tool.copy(mode = DrawMode.Eraser)) },
        ) { Icon(painterResource(R.drawable.ic_eraser), stringResource(R.string.action_eraser)) }
        Divider()
        Palette.INK.forEachIndexed { i, color ->
            ColorSwatch(color, stringResource(INK_NAMES[i]), selected = tool.mode == DrawMode.Pen && color == tool.color) {
                onTool(tool.copy(mode = DrawMode.Pen, color = color))
            }
        }
        Divider()
        Palette.WIDTHS.forEachIndexed { i, width ->
            WidthOption(
                dotSize = (6 + i * 5).dp,
                name = stringResource(WIDTH_NAMES[i]),
                selected = tool.mode == DrawMode.Pen && width == tool.widthPt,
            ) { onTool(tool.copy(mode = DrawMode.Pen, widthPt = width)) }
        }
        Divider()
        IconButton(onClick = onUndo, enabled = canUndo) {
            Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.action_undo))
        }
        IconButton(onClick = onDone) {
            Icon(painterResource(R.drawable.ic_check), stringResource(R.string.action_done))
        }
    }
}

@Composable
private fun WidthOption(dotSize: Dp, name: String, selected: Boolean, onClick: () -> Unit) {
    val fg = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(40.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = name
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(34.dp).border(2.dp, fg, CircleShape))
        }
        Box(Modifier.size(dotSize).background(fg, CircleShape))
    }
}

@Composable
fun UnsavedChangesDialog(onSave: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.unsaved_title)) },
        text = { Text(stringResource(R.string.unsaved_message)) },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(R.string.action_save_copy)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onDiscard) { Text(stringResource(R.string.action_discard)) }
            }
        },
    )
}
