package com.xnotes.feature.hourly.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xnotes.feature.hourly.data.HourRow
import com.xnotes.feature.hourly.data.TagEntity
import com.xnotes.feature.hourly.data.TagNode
import com.xnotes.feature.hourly.domain.HourlyUiState
import com.xnotes.feature.hourly.domain.HourlyViewModel

@Composable
internal fun HourRowItem(row: HourRow, tags: List<TagEntity>, isNow: Boolean, onOpenPicker: () -> Unit, onNote: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val selected = tags.filter { it.id in row.tagIds }
    val stripe = selected.firstOrNull()?.let { tagColor(it.colorHex) } ?: Color.Transparent
    Row(
        Modifier.fillMaxWidth().background(if (isNow) colors.primary.copy(alpha = .07f) else colors.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).heightIn(min = 46.dp).background(stripe))
        Text("%02d:00".format(row.hour), Modifier.width(54.dp).padding(start = 8.dp), color = if (isNow) colors.primary else colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f).padding(vertical = 4.dp, horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected.isEmpty()) {
                    Surface(onClick = onOpenPicker, color = colors.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                        Text("+ tag", Modifier.padding(horizontal = 9.dp, vertical = 3.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    selected.forEach { tag -> TagPill(tag, onOpenPicker) }
                    TextButton(onClick = onOpenPicker, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) { Icon(Icons.Default.Add, "Add tag", Modifier.size(15.dp)) }
                }
            }
            BasicTextField(
                value = row.note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                decorationBox = { innerTextField ->
                    Box {
                        if (row.note.isEmpty()) Text("What did you do this hour?", color = colors.onSurfaceVariant.copy(alpha = .62f), style = MaterialTheme.typography.bodySmall)
                        innerTextField()
                    }
                },
            )
        }
    }
}

@Composable
private fun TagPill(tag: TagEntity, onClick: () -> Unit) {
    val color = tagColor(tag.colorHex)
    Surface(onClick = onClick, color = color.copy(alpha = .14f), shape = RoundedCornerShape(8.dp), border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = .42f))) {
        Text(tag.name, Modifier.padding(horizontal = 8.dp, vertical = 5.dp), color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HourlyTagPicker(
    hour: Int,
    tags: List<TagNode>,
    selected: Set<String>,
    expanded: Set<String>,
    onToggle: (Int, String) -> Unit,
    onToggleExpanded: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface, contentColor = colors.onSurface) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("TAGS FOR %02d:00".format(hour), Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
            tags.forEach { node ->
                val parent = node.tag
                val isSelected = parent.id in selected
                val hasSubs = node.subs.isNotEmpty()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                    onToggle(hour, parent.id)
                    if (!isSelected && hasSubs) onToggleExpanded(parent.id)
                    if (isSelected && hasSubs) onToggleExpanded(parent.id)
                }.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isSelected, onCheckedChange = { checked ->
                        onToggle(hour, parent.id)
                        if (checked && hasSubs && parent.id !in expanded) onToggleExpanded(parent.id)
                        if (!checked && parent.id in expanded) onToggleExpanded(parent.id)
                    }, colors = CheckboxDefaults.colors(checkedColor = tagColor(parent.colorHex)))
                    Box(Modifier.size(10.dp).clip(CircleShape).background(tagColor(parent.colorHex)))
                    Text(parent.name, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                    if (hasSubs) IconButton(onClick = { onToggleExpanded(parent.id) }) {
                        Icon(Icons.Default.SubdirectoryArrowRight, if (parent.id in expanded) "Collapse subtags" else "Expand subtags", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
                if (parent.id in expanded) node.subs.forEach { sub ->
                    Row(Modifier.fillMaxWidth().padding(start = 28.dp).clip(RoundedCornerShape(8.dp)).clickable { onToggle(hour, sub.id) }.padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(1.dp).height(30.dp).background(colors.outlineVariant))
                        Checkbox(checked = sub.id in selected, onCheckedChange = { onToggle(hour, sub.id) }, colors = CheckboxDefaults.colors(checkedColor = tagColor(sub.colorHex)))
                        Box(Modifier.size(8.dp).clip(CircleShape).background(tagColor(sub.colorHex)))
                        Text(sub.name, Modifier.padding(start = 9.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = colors.outlineVariant)
            TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Clear all tags", color = colors.error) }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun HourlyManageTagsDialog(state: HourlyUiState, vm: HourlyViewModel) {
    val colors = MaterialTheme.colorScheme
    var tagName by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf(paletteColors[3]) }
    var addSubFor by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<DeleteRequest?>(null) }

    AlertDialog(
        onDismissRequest = vm::closeManageTags,
        title = { Text("Manage tags") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 610.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("BASE TAGS · LOCKED", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
                state.visibleTags.filter { it.tag.locked }.forEach { node -> ManageTagNode(node, addSubFor, { addSubFor = it }, vm, onDeleteTag = { id, name -> confirmDelete = DeleteRequest(id, null, name) }, onDeleteSubtag = { parent, id, name -> confirmDelete = DeleteRequest(id, parent, name) }) }
                Text("CUSTOM TAGS", modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
                val custom = state.visibleTags.filter { !it.tag.locked }
                if (custom.isEmpty()) Text("No custom tags yet — add one below.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                custom.forEach { node -> ManageTagNode(node, addSubFor, { addSubFor = it }, vm, onDeleteTag = { id, name -> confirmDelete = DeleteRequest(id, null, name) }, onDeleteSubtag = { parent, id, name -> confirmDelete = DeleteRequest(id, parent, name) }) }
                Text("ADD NEW TAG", modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
                OutlinedTextField(tagName, { tagName = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Tag name") })
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    paletteColors.forEach { hex ->
                        val color = tagColor(hex)
                        Box(Modifier.size(27.dp).clip(CircleShape).background(color).border(if (selectedColor == hex) 2.dp else 0.dp, colors.onSurface, CircleShape).clickable { selectedColor = hex }) {
                            if (selectedColor == hex) Icon(Icons.Default.Check, null, Modifier.align(Alignment.Center).size(15.dp), tint = Color.White)
                        }
                    }
                }
                Button(onClick = {
                    vm.addTag(tagName, selectedColor)
                    tagName = ""
                }, enabled = tagName.isNotBlank()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add tag") }
            }
        },
        confirmButton = { TextButton(onClick = vm::closeManageTags) { Text("Done") } },
    )
    confirmDelete?.let { request ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("Remove ${request.name}?") },
            text = { Text("This removes the tag from every logged hour.") },
            confirmButton = { TextButton(onClick = {
                if (request.parentId == null) vm.deleteTag(request.id) else vm.deleteSubtag(request.parentId, request.id)
                confirmDelete = null
            }) { Text("Remove", color = colors.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }
}

private data class DeleteRequest(val id: String, val parentId: String?, val name: String)

@Composable
private fun ManageTagNode(
    node: TagNode,
    addSubFor: String?,
    onAddSubFor: (String?) -> Unit,
    vm: HourlyViewModel,
    onDeleteTag: (String, String) -> Unit,
    onDeleteSubtag: (String, String, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(colors.surfaceVariant).padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(tagColor(node.tag.colorHex)))
            Text(node.tag.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { onAddSubFor(if (addSubFor == node.tag.id) null else node.tag.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("+ Subtask") }
            if (node.tag.locked) Icon(Icons.Default.Lock, "Locked", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
            else IconButton(onClick = { onDeleteTag(node.tag.id, node.tag.name) }) { Icon(Icons.Default.DeleteOutline, "Remove ${node.tag.name}", tint = colors.error) }
        }
        node.subs.forEach { sub ->
            Row(Modifier.fillMaxWidth().padding(start = 22.dp).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(tagColor(sub.colorHex)))
                Text(sub.name, Modifier.weight(1f).padding(start = 7.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                IconButton(onClick = { onDeleteSubtag(node.tag.id, sub.id, sub.name) }) { Icon(Icons.Default.DeleteOutline, "Remove ${sub.name}", tint = colors.error, modifier = Modifier.size(18.dp)) }
            }
        }
        if (addSubFor == node.tag.id) {
            var name by remember(node.tag.id) { mutableStateOf("") }
            Row(Modifier.fillMaxWidth().padding(start = 22.dp).clip(RoundedCornerShape(9.dp)).background(colors.surfaceVariant).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it.take(20) }, Modifier.weight(1f), singleLine = true, label = { Text("Subtag name") })
                TextButton(onClick = { vm.addSubtag(node.tag.id, name); name = ""; onAddSubFor(null) }, enabled = name.isNotBlank()) { Text("Add") }
                TextButton(onClick = { onAddSubFor(null) }) { Text("Cancel") }
            }
        }
    }
}
