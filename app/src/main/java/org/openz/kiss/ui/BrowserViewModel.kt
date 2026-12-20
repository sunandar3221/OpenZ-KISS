package org.openz.kiss.ui

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.openz.kiss.data.Settings
import org.openz.kiss.engine.ArchiveEntry
import org.openz.kiss.engine.ArchiveFormat
import org.openz.kiss.engine.ClipboardMode
import org.openz.kiss.engine.EngineException
import org.openz.kiss.engine.FsEntry
import org.openz.kiss.engine.NativeEngine
import org.openz.kiss.engine.SortBy
import org.openz.kiss.engine.ThemeMode
import org.openz.kiss.engine.archiveChildren
import org.openz.kiss.engine.stripArchiveExtension
import java.io.File

data class PendingPasswordRequest(
    val title: String,
    val wrongPassword: Boolean,
    val onSubmit: (String) -> Unit
)

data class BrowserState(
    val currentDir: String = Environment.getExternalStorageDirectory().absolutePath,
    val entries: List<FsEntry> = emptyList(),
    val selectedPaths: Set<String> = emptySet(),
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val archiveFile: String? = null,
    val archiveFormat: ArchiveFormat? = null,
    val archivePassword: String? = null,
    val archiveEntries: List<ArchiveEntry> = emptyList(),
    val archiveSubPath: String = "",
    val clipboardPaths: List<String> = emptyList(),
    val clipboardMode: ClipboardMode? = null,
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val statusMessage: String? = null,
    val passwordRequest: PendingPasswordRequest? = null,
    val sortBy: SortBy = SortBy.NAME,
    val sortAsc: Boolean = true,
    val showHidden: Boolean = false,
    val confirmDelete: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK
) {
    val inArchive: Boolean get() = archiveFile != null
}

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    val settings = Settings(application)

    private val _state = MutableStateFlow(
        BrowserState(
            sortBy = settings.sortBy,
            sortAsc = settings.sortAsc,
            showHidden = settings.showHidden,
            confirmDelete = settings.confirmDelete,
            themeMode = settings.themeMode
        )
    )
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    val rootDir: String = Environment.getExternalStorageDirectory().absolutePath

    init {
        refresh()
    }

    fun refresh() {
        val s = _state.value
        if (s.inArchive) {
            updateArchiveView(s.archiveEntries, s.archiveSubPath)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val raw = NativeEngine.listDir(s.currentDir, s.showHidden)
                sortEntries(raw, s.sortBy, s.sortAsc)
            }.onSuccess { sorted ->
                _state.update { it.copy(entries = sorted, selectedPaths = emptySet()) }
            }.onFailure { err ->
                showMessage(err.message ?: "Cannot list directory")
            }
        }
    }

    private fun sortEntries(list: List<FsEntry>, sortBy: SortBy, asc: Boolean): List<FsEntry> {
        val comparator = when (sortBy) {
            SortBy.NAME -> compareBy<FsEntry> { it.name.lowercase() }
            SortBy.SIZE -> compareBy<FsEntry> { it.size }.thenBy { it.name.lowercase() }
            SortBy.DATE -> compareBy<FsEntry> { it.modifiedMs }.thenBy { it.name.lowercase() }
        }
        val ordered = if (asc) comparator else comparator.reversed()
        return list.sortedWith(compareByDescending<FsEntry> { it.isDir }.then(ordered))
    }

    private fun updateArchiveView(entries: List<ArchiveEntry>, subPath: String) {
        val s = _state.value
        val children = sortEntries(archiveChildren(entries, subPath), s.sortBy, s.sortAsc)
        _state.update {
            it.copy(
                archiveEntries = entries,
                archiveSubPath = subPath,
                entries = children,
                selectedPaths = emptySet()
            )
        }
    }

    fun navigateTo(path: String) {
        _state.update {
            it.copy(
                currentDir = path,
                archiveFile = null,
                archiveFormat = null,
                archivePassword = null,
                archiveEntries = emptyList(),
                archiveSubPath = "",
                selectedPaths = emptySet()
            )
        }
        refresh()
    }

    fun navigateUp(): Boolean {
        val s = _state.value
        if (s.selectedPaths.isNotEmpty()) {
            _state.update { it.copy(selectedPaths = emptySet()) }
            return true
        }
        if (s.isSearchActive) {
            _state.update { it.copy(isSearchActive = false, searchQuery = "") }
            return true
        }
        if (s.inArchive) {
            if (s.archiveSubPath.isNotEmpty()) {
                val parent = s.archiveSubPath.trimEnd('/').substringBeforeLast('/', "")
                updateArchiveView(s.archiveEntries, parent)
            } else {
                navigateTo(s.currentDir)
            }
            return true
        }
        val current = File(s.currentDir)
        val parent = current.parentFile ?: return false
        if (s.currentDir == rootDir) return false
        navigateTo(parent.absolutePath)
        return true
    }

    fun openEntry(entry: FsEntry, onOpenFile: (File) -> Unit) {
        val s = _state.value
        if (s.inArchive) {
            if (entry.isDir) {
                updateArchiveView(s.archiveEntries, entry.path)
            } else {
                val arcPath = s.archiveFile ?: return
                val fmt = s.archiveFormat ?: return
                extractSingleToCacheAndOpen(arcPath, fmt, entry.path, s.archivePassword, onOpenFile)
            }
            return
        }
        if (entry.isDir) {
            navigateTo(entry.path)
        } else if (entry.archiveFormat != null) {
            openArchive(entry.path, entry.archiveFormat, null)
        } else {
            onOpenFile(File(entry.path))
        }
    }

    fun openArchive(path: String, format: ArchiveFormat? = null, password: String? = null) {
        runBusy("Opening archive...") {
            val fmt = format ?: NativeEngine.detectFormat(path)
                ?: throw EngineException("UNSUPPORTED", "Unsupported archive format")
            try {
                val entries = NativeEngine.archiveList(path, fmt, password)
                _state.update {
                    it.copy(
                        archiveFile = path,
                        archiveFormat = fmt,
                        archivePassword = password,
                        archiveSubPath = ""
                    )
                }
                updateArchiveView(entries, "")
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    requestPassword(File(path).name, e.code == "WRONG_PASSWORD") { pw ->
                        openArchive(path, fmt, pw)
                    }
                } else {
                    throw e
                }
            }
        }
    }

    fun extractArchive(archivePath: String, format: ArchiveFormat, toSubfolder: Boolean, password: String? = null) {
        val file = File(archivePath)
        val baseDir = file.parentFile?.absolutePath ?: _state.value.currentDir
        val destDir = if (toSubfolder) {
            File(baseDir, stripArchiveExtension(file.name)).absolutePath
        } else {
            baseDir
        }
        runBusy("Extracting ${file.name}...") {
            try {
                val count = NativeEngine.archiveExtract(archivePath, format, destDir, password)
                showMessage("Extracted $count file(s)")
                if (!_state.value.inArchive) refresh()
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    requestPassword(file.name, e.code == "WRONG_PASSWORD") { pw ->
                        extractArchive(archivePath, format, toSubfolder, pw)
                    }
                } else {
                    throw e
                }
            }
        }
    }

    private fun extractSingleToCacheAndOpen(
        archivePath: String,
        format: ArchiveFormat,
        entryPath: String,
        password: String?,
        onOpenFile: (File) -> Unit
    ) {
        val cacheDir = File(getApplication<Application>().cacheDir, "preview")
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
        runBusy("Extracting preview...") {
            try {
                NativeEngine.archiveExtract(archivePath, format, cacheDir.absolutePath, password, entryPath)
                val extracted = File(cacheDir, entryPath)
                if (extracted.exists()) {
                    viewModelScope.launch(Dispatchers.Main) { onOpenFile(extracted) }
                } else {
                    showMessage("File not found after extraction")
                }
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    requestPassword(File(archivePath).name, e.code == "WRONG_PASSWORD") { pw ->
                        _state.update { it.copy(archivePassword = pw) }
                        extractSingleToCacheAndOpen(archivePath, format, entryPath, pw, onOpenFile)
                    }
                } else {
                    throw e
                }
            }
        }
    }

    fun createArchive(name: String, format: ArchiveFormat, level: Int, password: String?) {
        val s = _state.value
        val sources = s.selectedPaths.toList()
        if (sources.isEmpty()) return
        val fileName = if (name.lowercase().endsWith(".${format.extension}")) name else "$name.${format.extension}"
        val dest = File(s.currentDir, fileName).absolutePath
        runBusy("Creating $fileName...") {
            NativeEngine.archiveCreate(sources, dest, format, password, level)
            showMessage("Created $fileName")
            refresh()
        }
    }

    fun mkdir(name: String) {
        val target = File(_state.value.currentDir, name).absolutePath
        runBusy("Creating folder...") {
            NativeEngine.mkdir(target)
            refresh()
        }
    }

    fun rename(entry: FsEntry, newName: String) {
        val parent = File(entry.path).parentFile ?: return
        val dst = File(parent, newName).absolutePath
        runBusy("Renaming...") {
            NativeEngine.rename(entry.path, dst)
            refresh()
        }
    }

    fun delete(paths: List<String>) {
        if (paths.isEmpty()) return
        runBusy("Deleting...") {
            NativeEngine.delete(paths)
            showMessage("Deleted ${paths.size} item(s)")
            refresh()
        }
    }

    fun copyToClipboard(mode: ClipboardMode) {
        val selected = _state.value.selectedPaths.toList()
        if (selected.isEmpty()) return
        _state.update {
            it.copy(
                clipboardPaths = selected,
                clipboardMode = mode,
                selectedPaths = emptySet()
            )
        }
        showMessage("${selected.size} item(s) ready to ${if (mode == ClipboardMode.COPY) "copy" else "move"}")
    }

    fun clearClipboard() {
        _state.update { it.copy(clipboardPaths = emptyList(), clipboardMode = null) }
    }

    fun paste() {
        val s = _state.value
        val mode = s.clipboardMode ?: return
        if (s.clipboardPaths.isEmpty()) return
        runBusy(if (mode == ClipboardMode.COPY) "Copying..." else "Moving...") {
            NativeEngine.copyOrMove(s.clipboardPaths, s.currentDir, mode == ClipboardMode.CUT)
            clearClipboard()
            showMessage(if (mode == ClipboardMode.COPY) "Copied" else "Moved")
            refresh()
        }
    }

    fun toggleSelect(path: String) {
        _state.update { s ->
            val next = if (path in s.selectedPaths) s.selectedPaths - path else s.selectedPaths + path
            s.copy(selectedPaths = next)
        }
    }

    fun selectAll() {
        _state.update { s ->
            val all = s.entries.map { it.path }.toSet()
            s.copy(selectedPaths = if (s.selectedPaths.size == all.size) emptySet() else all)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedPaths = emptySet()) }
    }

    fun setSearchActive(active: Boolean) {
        _state.update { it.copy(isSearchActive = active, searchQuery = if (active) it.searchQuery else "") }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun setSort(by: SortBy) {
        val s = _state.value
        val asc = if (s.sortBy == by) !s.sortAsc else true
        settings.sortBy = by
        settings.sortAsc = asc
        _state.update {
            it.copy(
                sortBy = by,
                sortAsc = asc,
                entries = sortEntries(it.entries, by, asc)
            )
        }
    }

    fun setShowHidden(show: Boolean) {
        settings.showHidden = show
        _state.update { it.copy(showHidden = show) }
        refresh()
    }

    fun setConfirmDelete(confirm: Boolean) {
        settings.confirmDelete = confirm
        _state.update { it.copy(confirmDelete = confirm) }
    }

    fun setThemeMode(mode: ThemeMode) {
        settings.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun cancelOperation() {
        NativeEngine.cancel()
    }

    fun dismissPasswordRequest() {
        _state.update { it.copy(passwordRequest = null) }
    }

    fun consumeMessage() {
        _state.update { it.copy(statusMessage = null) }
    }

    fun showMessage(msg: String) {
        _state.update { it.copy(statusMessage = msg) }
    }

    private fun requestPassword(title: String, wrong: Boolean, onSubmit: (String) -> Unit) {
        _state.update {
            it.copy(passwordRequest = PendingPasswordRequest(title, wrong, onSubmit))
        }
    }

    private fun runBusy(label: String, block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(isBusy = true, busyMessage = label) }
            try {
                block()
            } catch (e: Exception) {
                showMessage(e.message ?: "Operation failed")
            } finally {
                _state.update { it.copy(isBusy = false, busyMessage = "") }
            }
        }
    }
}
