// In-app SAF browser adapted from the navigation and list-selection patterns in Findex Explorer.
// Upstream: https://github.com/aiyu-ayaan/Findex (Apache-2.0); see third_party/Findex-LICENSE.txt.
package com.xnotes.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class PickerEntry(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long,
    val mimeType: String?,
)

private fun pickerAccepts(name: String, mimeType: String?, accepted: List<String>): Boolean {
    if (accepted.isEmpty() || accepted.any { it == "*/*" }) return true
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val actual = mimeType?.takeIf { it.isNotBlank() }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: "application/octet-stream"
    return accepted.any { type ->
        when {
            type == "*/*" -> true
            type.endsWith("/*") -> actual.startsWith(type.substringBefore('/') + "/", ignoreCase = true)
            else -> type.equals(actual, ignoreCase = true) || type.equals("application/octet-stream", ignoreCase = true)
        }
    }
}

private fun listPickerEntries(context: Context, treeUri: String, parentId: String, accepted: List<String>): List<PickerEntry> {
    val tree = Uri.parse(treeUri)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
    val found = ArrayList<PickerEntry>()
    runCatching {
        context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            if (idCol < 0 || nameCol < 0) return@use
            while (cursor.moveToNext()) {
                val id = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                val folder = mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (folder) {
                    if (!name.startsWith(".")) found += PickerEntry(id, name, true, 0L, mime)
                } else if (pickerAccepts(name, mime, accepted)) {
                    found += PickerEntry(id, name, false, if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L, mime)
                }
            }
        }
    }
    return found.sortedWith(compareByDescending<PickerEntry> { it.isFolder }.thenBy { it.name.lowercase(Locale.ROOT) })
}

/** A small launcher-shaped bridge so existing feature actions can use the built-in file browser. */
internal class InAppFilePickerLauncher internal constructor(
    private val launchRequest: (Array<String>) -> Unit,
) {
    fun launch(mimeTypes: Array<String>) = launchRequest(mimeTypes)
}

internal class InAppSaveFileLauncher internal constructor(
    private val launchRequest: (String) -> Unit,
) {
    fun launch(fileName: String) = launchRequest(fileName)
}

internal class InAppFolderPickerLauncher internal constructor(
    private val launchRequest: () -> Unit,
) {
    fun launch() = launchRequest()
}

@Composable
internal fun rememberInAppFolderPickerLauncher(
    editor: Editor,
    onResult: (Uri?) -> Unit,
): InAppFolderPickerLauncher {
    var visible by remember { mutableStateOf(false) }
    val latestResult by rememberUpdatedState(onResult)
    if (visible) {
        InAppFilePickerDialog(
            editor = editor,
            acceptedTypes = emptyList(),
            allowMultiple = false,
            chooseFolder = true,
            onDismiss = { visible = false },
            onSelected = { uris -> visible = false; latestResult(uris.firstOrNull()) },
        )
    }
    return remember { InAppFolderPickerLauncher { visible = true } }
}

@Composable
internal fun rememberInAppSaveFileLauncher(
    editor: Editor,
    mimeType: String,
    onResult: (Uri?) -> Unit,
): InAppSaveFileLauncher {
    var visible by remember { mutableStateOf(false) }
    var fileName by remember { mutableStateOf("") }
    val latestResult by rememberUpdatedState(onResult)
    if (visible) {
        InAppFilePickerDialog(
            editor = editor,
            acceptedTypes = listOf("*/*"),
            allowMultiple = false,
            saveMimeType = mimeType,
            initialFileName = fileName,
            onDismiss = { visible = false },
            onSelected = { uris ->
                visible = false
                latestResult(uris.firstOrNull())
            },
        )
    }
    return remember { InAppSaveFileLauncher { name -> fileName = name; visible = true } }
}

@Composable
internal fun rememberInAppFilePickerLauncher(
    editor: Editor,
    allowMultiple: Boolean = false,
    onResult: (List<Uri>) -> Unit,
): InAppFilePickerLauncher {
    var visible by remember { mutableStateOf(false) }
    var acceptedTypes by remember { mutableStateOf(listOf("*/*")) }
    val latestResult by rememberUpdatedState(onResult)
    val launchRequest: (Array<String>) -> Unit = { types ->
        acceptedTypes = types.toList().ifEmpty { listOf("*/*") }
        visible = true
    }

    if (visible) {
        InAppFilePickerDialog(
            editor = editor,
            acceptedTypes = acceptedTypes,
            allowMultiple = allowMultiple,
            onDismiss = { visible = false },
            onSelected = { uris ->
                visible = false
                latestResult(uris)
            },
        )
    }
    return remember { InAppFilePickerLauncher { types -> launchRequest(types) } }
}

@Composable
private fun InAppFilePickerDialog(
    editor: Editor,
    acceptedTypes: List<String>,
    allowMultiple: Boolean,
    saveMimeType: String? = null,
    chooseFolder: Boolean = false,
    initialFileName: String = "",
    onDismiss: () -> Unit,
    onSelected: (List<Uri>) -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val text = palette.text.toComposeColor()
    val muted = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val surface = palette.surface.toComposeColor()
    val scope = rememberCoroutineScope()
    val treeUri = editor.browseRoot
    val rootId = remember(treeUri) { treeUri?.let { runCatching { editor.browseRootDocId(it) }.getOrNull() } }
    var folderStack by remember(treeUri) { mutableStateOf(emptyList<Pair<String, String>>()) }
    val folderId = folderStack.lastOrNull()?.first ?: rootId
    var entries by remember { mutableStateOf<List<PickerEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Map<String, Uri>>(emptyMap()) }
    var fileName by remember { mutableStateOf(initialFileName) }
    var saveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(treeUri, folderId, acceptedTypes, chooseFolder, saveMimeType) {
        val tree = treeUri
        val parent = folderId
        if (tree == null || parent == null) {
            entries = emptyList()
            loading = false
        } else {
            loading = true
            entries = withContext(Dispatchers.IO) {
                listPickerEntries(context, tree, parent, if (saveMimeType != null) emptyList() else acceptedTypes)
                    .filter { (saveMimeType == null && !chooseFolder) || it.isFolder }
            }
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(when { chooseFolder -> "Choose a folder"; saveMimeType != null -> "Save a file"; else -> "Choose a file" }, color = text, fontWeight = FontWeight.SemiBold)
                Text(
                    folderStack.lastOrNull()?.second ?: "App File Browser",
                    color = muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 520.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            if (folderStack.isNotEmpty()) folderStack = folderStack.dropLast(1)
                        },
                        enabled = folderStack.isNotEmpty(),
                    ) { Text("‹ Parent") }
                    Spacer(Modifier.weight(1f))
                    if (allowMultiple && selected.isNotEmpty()) {
                        Text("${selected.size} selected", color = muted, fontSize = 12.sp)
                    }
                }

                if (saveMimeType != null && treeUri != null && rootId != null) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it; saveError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("File name") },
                        singleLine = true,
                    )
                    saveError?.let { Text(it, color = palette.danger.toComposeColor(), fontSize = 12.sp) }
                    Spacer(Modifier.height(8.dp))
                }

                when {
                    treeUri == null || rootId == null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("No folder is connected to the in-app browser yet.", color = muted, fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = { editor.useInternalStorage() },
                                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                                ) { Text("Browse app storage") }
                            }
                        }
                    }
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                    }
                    entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(when { chooseFolder -> "This folder is empty."; saveMimeType == null -> "No matching files in this folder."; else -> "This folder is empty. Enter a name to save here." }, color = muted, fontSize = 13.sp)
                    }
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(entries, key = { it.id }) { entry ->
                            val uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), entry.id)
                            val isSelected = uri.toString() in selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) accent.copy(alpha = 0.14f) else surface)
                                    .clickable {
                                        if (entry.isFolder) {
                                            folderStack = folderStack + (entry.id to entry.name)
                                        } else if (allowMultiple) {
                                            selected = selected.toMutableMap().apply {
                                                if (containsKey(uri.toString())) remove(uri.toString()) else put(uri.toString(), uri)
                                            }
                                        } else {
                                            onSelected(listOf(uri))
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (entry.isFolder) "📁" else if (isSelected) "✓" else "📄",
                                    color = accent,
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(end = 10.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(entry.name, color = text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!entry.isFolder) {
                                        Text(
                                            entry.mimeType ?: entry.size.takeIf { it > 0 }?.let { "${it / 1024} KB" }.orEmpty(),
                                            color = muted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                chooseFolder -> Button(
                    onClick = {
                        if (treeUri != null && folderId != null) {
                            onSelected(listOf(DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), folderId)))
                        }
                    },
                    enabled = treeUri != null && folderId != null && !loading,
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                ) { Text("Choose this folder") }
                saveMimeType != null -> Button(
                    onClick = {
                        val safeName = fileName.trim()
                        if (safeName.isBlank() || safeName == "." || safeName == ".." || safeName.contains('/') || safeName.contains('\\')) {
                            saveError = "Enter a valid file name."
                        } else if (treeUri == null || folderId == null) {
                            saveError = "Choose an available folder first."
                        } else {
                            scope.launch {
                                val created = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val parent = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), folderId)
                                        DocumentsContract.createDocument(context.contentResolver, parent, saveMimeType, safeName)
                                    }.getOrNull()
                                }
                                if (created == null) saveError = "Could not create the file in this folder."
                                else onSelected(listOf(created))
                            }
                        }
                    },
                    enabled = !loading && treeUri != null && folderId != null,
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                ) { Text("Save") }
                allowMultiple -> Button(
                    onClick = { onSelected(selected.values.toList()) },
                    enabled = selected.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                ) { Text("Open ${selected.size}") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = palette.menuBg.toComposeColor(),
    )
}
