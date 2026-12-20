package org.openz.kiss.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openz.kiss.engine.ClipboardMode
import org.openz.kiss.engine.FsEntry
import org.openz.kiss.engine.SortBy
import org.openz.kiss.engine.formatSize
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    vm: BrowserViewModel,
    onOpenFile: (File) -> Unit
) {
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    var showSortMenu by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showNewFolder by remember { mutableStateOf(false) }
    var showCompress by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FsEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<String>?>(null) }
    var extractTarget by remember { mutableStateOf<FsEntry?>(null) }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    val visibleEntries = remember(state.entries, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        if (q.isEmpty()) state.entries else state.entries.filter { it.name.lowercase().contains(q) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (state.selectedPaths.isNotEmpty() && !state.inArchive) {
                TopAppBar(
                    title = { Text("${state.selectedPaths.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = { vm.clearSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.selectAll() }) {
                            Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(onClick = { vm.copyToClipboard(ClipboardMode.COPY) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = { vm.copyToClipboard(ClipboardMode.CUT) }) {
                            Icon(Icons.Default.ContentCut, contentDescription = "Move")
                        }
                        IconButton(onClick = { showCompress = true }) {
                            Icon(Icons.Default.Archive, contentDescription = "Compress")
                        }
                        IconButton(onClick = {
                            val paths = state.selectedPaths.toList()
                            if (state.confirmDelete) deleteTargets = paths else vm.delete(paths)
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        if (state.isSearchActive) {
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = { vm.setSearchQuery(it) },
                                placeholder = { Text("Filter files...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text(
                                text = if (state.inArchive) {
                                    File(state.archiveFile.orEmpty()).name
                                } else {
                                    "OpenZ KISS"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        if (state.inArchive || state.isSearchActive) {
                            IconButton(onClick = { vm.navigateUp() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.setSearchActive(!state.isSearchActive) }) {
                            Icon(
                                if (state.isSearchActive) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "Search"
                            )
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                            }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                SortBy.entries.forEach { sort ->
                                    val arrow = if (state.sortBy == sort) {
                                        if (state.sortAsc) " ↑" else " ↓"
                                    } else ""
                                    DropdownMenuItem(
                                        text = { Text("${sort.label}$arrow") },
                                        onClick = {
                                            vm.setSort(sort)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        if (state.inArchive) {
                            IconButton(onClick = {
                                val path = state.archiveFile ?: return@IconButton
                                val fmt = state.archiveFormat ?: return@IconButton
                                vm.extractArchive(path, fmt, toSubfolder = true, password = state.archivePassword)
                            }) {
                                Icon(Icons.Default.Unarchive, contentDescription = "Extract archive")
                            }
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!state.inArchive) {
                FloatingActionButton(onClick = { showNewFolder = true }) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            BreadcrumbBar(
                currentDir = state.currentDir,
                rootDir = vm.rootDir,
                archiveSubPath = state.archiveSubPath,
                inArchive = state.inArchive,
                onNavigateDir = { vm.navigateTo(it) }
            )
            HorizontalDivider()

            if (state.clipboardMode != null && !state.inArchive) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${state.clipboardPaths.size} item(s) to ${if (state.clipboardMode == ClipboardMode.COPY) "copy" else "move"}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.clearClipboard() }) { Text("Cancel") }
                        TextButton(onClick = { vm.paste() }) { Text("Paste") }
                    }
                }
            }

            if (visibleEntries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (state.searchQuery.isNotBlank()) "No matching files" else "Empty folder",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(visibleEntries, key = { it.path }) { entry ->
                        val selected = entry.path in state.selectedPaths
                        FileRow(
                            entry = entry,
                            selected = selected,
                            inArchive = state.inArchive,
                            onClick = {
                                if (state.selectedPaths.isNotEmpty() && !state.inArchive) {
                                    vm.toggleSelect(entry.path)
                                } else {
                                    vm.openEntry(entry, onOpenFile)
                                }
                            },
                            onLongClick = {
                                if (!state.inArchive) vm.toggleSelect(entry.path)
                            },
                            onExtract = { extractTarget = entry },
                            onRename = { renameTarget = entry },
                            onDelete = {
                                if (state.confirmDelete) {
                                    deleteTargets = listOf(entry.path)
                                } else {
                                    vm.delete(listOf(entry.path))
                                }
                            }
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    }
                }
            }
        }
    }

    if (showNewFolder) {
        TextInputDialog(
            title = "New folder",
            initial = "",
            confirmLabel = "Create",
            onDismiss = { showNewFolder = false },
            onConfirm = {
                showNewFolder = false
                if (it.isNotBlank()) vm.mkdir(it.trim())
            }
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = "Rename",
            initial = target.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = {
                renameTarget = null
                if (it.isNotBlank() && it.trim() != target.name) vm.rename(target, it.trim())
            }
        )
    }

    deleteTargets?.let { paths ->
        ConfirmDeleteDialog(
            count = paths.size,
            onDismiss = { deleteTargets = null },
            onConfirm = {
                deleteTargets = null
                vm.delete(paths)
            }
        )
    }

    extractTarget?.let { entry ->
        val fmt = entry.archiveFormat
        if (fmt != null) {
            ExtractDialog(
                name = entry.name,
                onDismiss = { extractTarget = null },
                onExtractHere = {
                    extractTarget = null
                    vm.extractArchive(entry.path, fmt, toSubfolder = false)
                },
                onExtractSubfolder = {
                    extractTarget = null
                    vm.extractArchive(entry.path, fmt, toSubfolder = true)
                }
            )
        }
    }

    if (showCompress) {
        val defaultName = state.selectedPaths.firstOrNull()?.let { File(it).nameWithoutExtension } ?: "archive"
        CompressDialog(
            defaultName = defaultName,
            onDismiss = { showCompress = false },
            onConfirm = { name, format, level, password ->
                showCompress = false
                vm.createArchive(name, format, level, password)
            }
        )
    }

    state.passwordRequest?.let { req ->
        PasswordDialog(
            title = req.title,
            wrongPassword = req.wrongPassword,
            onDismiss = { vm.dismissPasswordRequest() },
            onSubmit = { pw ->
                vm.dismissPasswordRequest()
                req.onSubmit(pw)
            }
        )
    }

    if (showSettings) {
        SettingsDialog(
            themeMode = state.themeMode,
            showHidden = state.showHidden,
            confirmDelete = state.confirmDelete,
            onThemeChange = { vm.setThemeMode(it) },
            onShowHiddenChange = { vm.setShowHidden(it) },
            onConfirmDeleteChange = { vm.setConfirmDelete(it) },
            onDismiss = { showSettings = false }
        )
    }

    if (state.isBusy) {
        BusyDialog(message = state.busyMessage, onCancel = { vm.cancelOperation() })
    }
}

@Composable
private fun BreadcrumbBar(
    currentDir: String,
    rootDir: String,
    archiveSubPath: String,
    inArchive: Boolean,
    onNavigateDir: (String) -> Unit
) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (inArchive) {
            Text(
                text = "Archive / ${archiveSubPath.ifEmpty { "" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            val rel = if (currentDir.startsWith(rootDir)) {
                currentDir.removePrefix(rootDir).trim('/')
            } else {
                currentDir.trim('/')
            }
            Text(
                text = "Storage",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { onNavigateDir(rootDir) }
            )
            if (rel.isNotEmpty()) {
                var acc = if (currentDir.startsWith(rootDir)) rootDir else ""
                rel.split('/').forEach { part ->
                    acc = "$acc/$part"
                    val target = acc
                    Text(" / ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = part,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clickable { onNavigateDir(target) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: FsEntry,
    selected: Boolean,
    inArchive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onExtract: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.background
    val icon = when {
        selected -> Icons.Default.CheckCircle
        entry.isDir -> Icons.Default.Folder
        entry.archiveFormat != null -> Icons.Default.FolderZip
        else -> Icons.Default.Description
    }
    val tint = when {
        selected -> MaterialTheme.colorScheme.primary
        entry.isDir -> MaterialTheme.colorScheme.primary
        entry.archiveFormat != null -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(color = bg) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (entry.encrypted) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "Encrypted",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                val meta = buildString {
                    if (entry.isDir) {
                        append("Folder")
                    } else {
                        append(formatSize(entry.size))
                    }
                    if (entry.modifiedMs > 0L) {
                        append(" • ")
                        append(formatDate(entry.modifiedMs))
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!inArchive) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (entry.archiveFormat != null) {
                            DropdownMenuItem(
                                text = { Text("Extract") },
                                onClick = {
                                    menuExpanded = false
                                    onExtract()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

private fun formatDate(ms: Long): String = runCatching { dateFormat.format(Date(ms)) }.getOrDefault("")
