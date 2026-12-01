/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.flowOf
import app.yumadesktop.data.db.entities.TagEntity
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add_tag
import app.yumadesktop.resources.close
import app.yumadesktop.resources.delete
import app.yumadesktop.resources.edit_tag
import app.yumadesktop.resources.edit
import app.yumadesktop.resources.manage_tags
import app.yumadesktop.resources.save
import app.yumadesktop.resources.tag_name
import app.yumadesktop.ui.shell.reportsTextFocus
import org.jetbrains.compose.resources.stringResource

/** A tag's saved colour ("#RRGGBB"); [fallback] when it cannot be read. */
fun tagColor(
    hex: String,
    fallback: Color = Color.Gray,
): Color {
    val digits = hex.removePrefix("#")
    val value = digits.toLongOrNull(16) ?: return fallback
    return when (digits.length) {
        6 -> Color(0xFF000000 or value)
        8 -> Color(value)
        else -> fallback
    }
}

@Composable
fun TagDot(tag: TagEntity) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(tagColor(tag.color)))
}

/** A tag as a chip; with [onClick] it can be switched on and off. */
@Composable
fun TagChip(
    tag: TagEntity,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = { TagDot(tag) },
        label = { Text(tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    )
}

/** Makes, changes and deletes tags; for [playlistId] it also ticks that playlist's tags. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManageTagsDialog(
    playlistId: String?,
    onDismiss: () -> Unit,
) {
    val library = LocalLibrary.current ?: return
    val tags by remember(library) { library.tags.tags }.collectAsState(emptyList())
    val own by
        remember(library, playlistId) { playlistId?.let { library.tags.tagsOf(it) } ?: flowOf(emptyList()) }
            .collectAsState(emptyList())
    // The tag being changed; null while the form makes a new one.
    var editing by remember { mutableStateOf<TagEntity?>(null) }
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(TagEntity.DEFAULT_COLORS.first()) }

    fun clearForm() {
        editing = null
        name = ""
    }

    fun save() {
        if (name.isBlank()) return
        val tag = editing
        if (tag == null) library.tags.create(name, color, playlistId) else library.tags.update(tag, name, color)
        clearForm()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.manage_tags)) },
        text = {
            Column(Modifier.width(400.dp)) {
                LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(tags, key = { it.id }) { tag ->
                        val ticked = own.any { it.id == tag.id }
                        Row(Modifier.fillMaxWidth().testTag("tag-row"), verticalAlignment = Alignment.CenterVertically) {
                            if (playlistId != null) {
                                Checkbox(
                                    checked = ticked,
                                    onCheckedChange = { library.tags.setTagged(playlistId, tag.id, it) },
                                    modifier = Modifier.testTag("tag-check"),
                                )
                            }
                            TagDot(tag)
                            Spacer(Modifier.width(8.dp))
                            Text(tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            HeaderIcon(Res.drawable.edit, stringResource(Res.string.edit_tag), "tag-edit") {
                                editing = tag
                                name = tag.name
                                color = tag.color
                            }
                            HeaderIcon(Res.drawable.delete, stringResource(Res.string.delete), "tag-delete") {
                                if (editing?.id == tag.id) clearForm()
                                library.tags.delete(tag)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.tag_name)) },
                    singleLine = true,
                    trailingIcon =
                        if (editing == null) {
                            null
                        } else {
                            {
                                HeaderIcon(Res.drawable.close, stringResource(Res.string.close), "tag-edit-cancel") {
                                    clearForm()
                                }
                            }
                        },
                    modifier = Modifier.fillMaxWidth().reportsTextFocus().testTag("tag-name"),
                )
                FlowRow(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (choice in TagEntity.DEFAULT_COLORS) {
                        val ring = if (choice == color) MaterialTheme.colorScheme.onSurface else Color.Transparent
                        Box(
                            Modifier
                                .size(26.dp)
                                .border(2.dp, ring, CircleShape)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(tagColor(choice))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { color = choice }
                                .testTag("tag-color"),
                        )
                    }
                }
                TextButton(onClick = ::save, enabled = name.isNotBlank(), modifier = Modifier.testTag("tag-save")) {
                    Text(stringResource(if (editing == null) Res.string.add_tag else Res.string.save))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) {
                Text(stringResource(Res.string.close))
            }
        },
    )
}
