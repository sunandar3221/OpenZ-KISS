package org.openz.kiss

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.MimeTypeMap
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.openz.kiss.engine.ArchiveEntry
import org.openz.kiss.engine.ArchiveFormat
import org.openz.kiss.engine.ClipboardMode
import org.openz.kiss.engine.EngineException
import org.openz.kiss.engine.FsEntry
import org.openz.kiss.engine.NativeEngine
import org.openz.kiss.engine.SortBy
import org.openz.kiss.engine.archiveChildren
import org.openz.kiss.engine.formatSize
import org.openz.kiss.engine.stripArchiveExtension
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val BG = 0xFF000000.toInt()
        private const val BAR_BG = 0xFF111111.toInt()
        private const val DIVIDER = 0xFF262626.toInt()
        private const val FG = 0xFFEAEAEA.toInt()
        private const val DIM = 0xFF888888.toInt()
        private const val GREEN = 0xFF00D26A.toInt()
        private const val AMBER = 0xFFFFB000.toInt()
        private const val RED = 0xFFFF5555.toInt()
        private const val SEL_BG = 0xFF14241A.toInt()

        private const val REQ_STORAGE = 100
        private const val PREFS = "kiss"
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private val rootDir: String by lazy { Environment.getExternalStorageDirectory().absolutePath }
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }

    private var currentDir: String = ""
    private var entries: List<FsEntry> = emptyList()
    private var visibleEntries: List<FsEntry> = emptyList()
    private val selectedPaths = linkedSetOf<String>()

    private var searchActive = false
    private var searchQuery = ""

    private var archiveFile: String? = null
    private var archiveFormat: ArchiveFormat? = null
    private var archivePassword: String? = null
    private var archiveEntries: List<ArchiveEntry> = emptyList()
    private var archiveSubPath = ""

    private var clipboardPaths: List<String> = emptyList()
    private var clipboardMode: ClipboardMode? = null

    private var sortBy = SortBy.NAME
    private var sortAsc = true
    private var showHidden = false

    private var hasPermission = false
    private var busyDialog: AlertDialog? = null

    // UI references
    private lateinit var rootLayout: LinearLayout
    private lateinit var pathView: TextView
    private lateinit var sortBtn: TextView
    private lateinit var hiddenBtn: TextView
    private lateinit var actionBtn: TextView

    private lateinit var filterBar: LinearLayout
    private lateinit var filterInput: EditText

    private lateinit var selBar: LinearLayout
    private lateinit var selCountView: TextView

    private lateinit var clipBar: LinearLayout
    private lateinit var clipTextView: TextView

    private lateinit var emptyView: TextView
    private lateinit var listView: ListView
    private lateinit var adapter: EntryAdapter

    private val inArchive: Boolean get() = archiveFile != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = BG
            window.navigationBarColor = BG
        }

        currentDir = rootDir
        showHidden = prefs.getBoolean("show_hidden", false)
        sortAsc = prefs.getBoolean("sort_asc", true)
        sortBy = runCatching {
            SortBy.valueOf(prefs.getString("sort_by", SortBy.NAME.name) ?: SortBy.NAME.name)
        }.getOrDefault(SortBy.NAME)

        hasPermission = checkStoragePermission()
        if (hasPermission) {
            buildBrowserUi()
            handleIntent(intent)
            refresh()
        } else {
            buildPermissionUi()
        }
    }

    override fun onResume() {
        super.onResume()
        val now = checkStoragePermission()
        if (now && !hasPermission) {
            hasPermission = true
            buildBrowserUi()
            handleIntent(intent)
            refresh()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (hasPermission) handleIntent(intent)
    }

    override fun onDestroy() {
        dismissBusy()
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE && checkStoragePermission()) {
            hasPermission = true
            buildBrowserUi()
            handleIntent(intent)
            refresh()
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!hasPermission) {
            super.onBackPressed()
            return
        }
        if (!navigateUp()) {
            super.onBackPressed()
        }
    }

    private fun checkStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uri = Uri.parse("package:$packageName")
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri))
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ),
                REQ_STORAGE
            )
        }
    }

    private fun applySystemBarInsets(view: View) {
        view.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            insets
        }
    }

    private fun buildPermissionUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val title = monoText("STORAGE ACCESS REQUIRED", 14f, FG).apply {
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val desc = monoText("Grant file access to browse and extract archives.", 12f, DIM).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(20))
        }
        val btn = monoBtn("[ GRANT ACCESS ]", GREEN) { requestStoragePermission() }.apply {
            setBackgroundColor(BAR_BG)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        root.addView(title)
        root.addView(desc)
        root.addView(btn)
        applySystemBarInsets(root)
        setContentView(root)
    }

    private fun buildBrowserUi() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BAR_BG)
            setPadding(dp(8), dp(8), dp(6), dp(8))
        }
        pathView = monoText("/", 12.5f, FG).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setOnClickListener { navigateUp() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val filterBtn = monoBtn("[/]", DIM) { toggleSearch() }
        sortBtn = monoBtn("[N^]", DIM) { cycleSort() }
        hiddenBtn = monoBtn("[.]", if (showHidden) GREEN else DIM) { toggleHidden() }
        actionBtn = monoBtn("[+]", GREEN) {
            if (inArchive) {
                val p = archiveFile ?: return@monoBtn
                val f = archiveFormat ?: return@monoBtn
                extractArchive(p, f, toSubfolder = true, password = archivePassword)
            } else {
                showNewFolderDialog()
            }
        }
        topBar.addView(pathView)
        topBar.addView(filterBtn)
        topBar.addView(sortBtn)
        topBar.addView(hiddenBtn)
        topBar.addView(actionBtn)
        rootLayout.addView(topBar)
        rootLayout.addView(divider())

        // Inline filter bar
        filterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BAR_BG)
            setPadding(dp(8), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        filterInput = EditText(this).apply {
            hint = "filter..."
            setHintTextColor(DIM)
            setTextColor(FG)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isSingleLine = true
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty()
                    applyFilter()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        filterBar.addView(filterInput)
        filterBar.addView(monoBtn("[X]", DIM) { toggleSearch(false) })
        rootLayout.addView(filterBar)

        // Selection bar
        selBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(SEL_BG)
            setPadding(dp(8), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        selCountView = monoText("0 sel", 12f, GREEN).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        selBar.addView(selCountView)
        selBar.addView(monoBtn("[ALL]", FG) { selectAll() })
        selBar.addView(monoBtn("[CP]", FG) { copyToClipboard(ClipboardMode.COPY) })
        selBar.addView(monoBtn("[MV]", FG) { copyToClipboard(ClipboardMode.CUT) })
        selBar.addView(monoBtn("[ZIP]", AMBER) { showCompressDialog() })
        selBar.addView(monoBtn("[RM]", RED) { confirmDelete(selectedPaths.toList()) })
        selBar.addView(monoBtn("[X]", DIM) { clearSelection() })
        rootLayout.addView(selBar)

        // Clipboard bar
        clipBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BAR_BG)
            setPadding(dp(8), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        clipTextView = monoText("", 12f, AMBER).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        clipBar.addView(clipTextView)
        clipBar.addView(monoBtn("[PASTE]", GREEN) { paste() })
        clipBar.addView(monoBtn("[X]", DIM) { clearClipboard() })
        rootLayout.addView(clipBar)

        // Empty message
        emptyView = monoText("empty", 12.5f, DIM).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(32), 0, dp(32))
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        // File list
        adapter = EntryAdapter()
        listView = ListView(this).apply {
            setBackgroundColor(BG)
            dividerHeight = 0
            adapter = this@MainActivity.adapter
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setOnItemClickListener { _, _, position, _ ->
                onRowClick(position)
            }
            setOnItemLongClickListener { _, _, position, _ ->
                onRowLongClick(position)
                true
            }
        }
        rootLayout.addView(listView)

        applySystemBarInsets(rootLayout)
        setContentView(rootLayout)
        updateBars()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        runBusy("Opening...") {
            val localFile = when (uri.scheme) {
                "file" -> uri.path?.let { File(it) }
                "content" -> copyContentUriToCache(uri)
                else -> null
            } ?: throw IllegalStateException("Cannot read URI")
            if (!localFile.exists()) throw IllegalStateException("File not found")
            val path = localFile.absolutePath
            val fmt = NativeEngine.detectFormat(path)
                ?: throw EngineException("UNSUPPORTED", "Unsupported archive format")
            val list = NativeEngine.archiveList(path, fmt, null)
            onMain {
                archiveFile = path
                archiveFormat = fmt
                archivePassword = null
                archiveEntries = list
                archiveSubPath = ""
                selectedPaths.clear()
                updateArchiveView()
            }
        }
    }

    private fun copyContentUriToCache(uri: Uri): File {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "incoming.archive"
        val dir = File(cacheDir, "incoming").apply { mkdirs() }
        val dest = File(dir, name)
        contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Cannot open input stream")
        return dest
    }

    private fun openFile(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, file.name))
        }.onFailure {
            toast("No app for ${file.name}")
        }
    }

    // ---- State & Navigation ----

    private fun hasParentRow(): Boolean = inArchive || currentDir != rootDir

    private fun refresh() {
        if (inArchive) {
            updateArchiveView()
            return
        }
        val dir = currentDir
        val hidden = showHidden
        val sb = sortBy
        val asc = sortAsc
        executor.execute {
            val res = runCatching { sortEntries(NativeEngine.listDir(dir, hidden), sb, asc) }
            onMain {
                res.onSuccess {
                    entries = it
                    selectedPaths.clear()
                    applyFilter()
                }.onFailure {
                    toast(it.message ?: "Cannot list directory")
                }
            }
        }
    }

    private fun updateArchiveView() {
        entries = sortEntries(archiveChildren(archiveEntries, archiveSubPath), sortBy, sortAsc)
        selectedPaths.clear()
        applyFilter()
    }

    private fun sortEntries(list: List<FsEntry>, by: SortBy, asc: Boolean): List<FsEntry> {
        val cmp = when (by) {
            SortBy.NAME -> compareBy<FsEntry> { it.name.lowercase(Locale.ROOT) }
            SortBy.SIZE -> compareBy<FsEntry> { it.size }.thenBy { it.name.lowercase(Locale.ROOT) }
            SortBy.DATE -> compareBy<FsEntry> { it.modifiedMs }.thenBy { it.name.lowercase(Locale.ROOT) }
        }
        val ordered = if (asc) cmp else cmp.reversed()
        return list.sortedWith(compareByDescending<FsEntry> { it.isDir }.then(ordered))
    }

    private fun applyFilter() {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        visibleEntries = if (q.isEmpty()) entries else entries.filter { it.name.lowercase(Locale.ROOT).contains(q) }
        updateBars()
        adapter.notifyDataSetChanged()
        emptyView.visibility = if (visibleEntries.isEmpty() && !hasParentRow()) View.VISIBLE else View.GONE
        emptyView.text = if (q.isNotEmpty()) "no match" else "empty"
    }

    private fun updateBars() {
        val label = if (inArchive) {
            val name = File(archiveFile.orEmpty()).name
            if (archiveSubPath.isEmpty()) "[$name]" else "[$name]/$archiveSubPath"
        } else {
            if (currentDir == rootDir) "/" else currentDir.removePrefix(rootDir).ifEmpty { "/" }
        }
        pathView.text = label

        val sc = when (sortBy) {
            SortBy.NAME -> "N"
            SortBy.SIZE -> "S"
            SortBy.DATE -> "D"
        }
        val arrow = if (sortAsc) "^" else "v"
        sortBtn.text = "[$sc$arrow]"
        hiddenBtn.setTextColor(if (showHidden) GREEN else DIM)
        actionBtn.text = if (inArchive) "[EX]" else "[+]"

        filterBar.visibility = if (searchActive) View.VISIBLE else View.GONE
        selBar.visibility = if (selectedPaths.isNotEmpty() && !inArchive) View.VISIBLE else View.GONE
        selCountView.text = "${selectedPaths.size} sel"

        val clip = clipboardMode
        clipBar.visibility = if (clip != null && !inArchive) View.VISIBLE else View.GONE
        if (clip != null) {
            clipTextView.text = "${clipboardPaths.size} ${if (clip == ClipboardMode.COPY) "cp" else "mv"}"
        }
    }

    private fun navigateTo(path: String) {
        currentDir = path
        archiveFile = null
        archiveFormat = null
        archivePassword = null
        archiveEntries = emptyList()
        archiveSubPath = ""
        selectedPaths.clear()
        refresh()
    }

    private fun navigateUp(): Boolean {
        if (selectedPaths.isNotEmpty()) {
            clearSelection()
            return true
        }
        if (searchActive) {
            toggleSearch(false)
            return true
        }
        if (inArchive) {
            if (archiveSubPath.isNotEmpty()) {
                archiveSubPath = archiveSubPath.trimEnd('/').substringBeforeLast('/', "")
                updateArchiveView()
            } else {
                navigateTo(currentDir)
            }
            return true
        }
        if (currentDir == rootDir) return false
        val parent = File(currentDir).parentFile ?: return false
        navigateTo(parent.absolutePath)
        return true
    }

    private fun onRowClick(position: Int) {
        val parentOffset = if (hasParentRow()) 1 else 0
        if (parentOffset == 1 && position == 0) {
            navigateUp()
            return
        }
        val entry = visibleEntries.getOrNull(position - parentOffset) ?: return
        if (selectedPaths.isNotEmpty() && !inArchive) {
            toggleSelect(entry.path)
            return
        }
        if (inArchive) {
            if (entry.isDir) {
                archiveSubPath = entry.path
                updateArchiveView()
            } else {
                val arc = archiveFile ?: return
                val fmt = archiveFormat ?: return
                extractSinglePreview(arc, fmt, entry.path, archivePassword)
            }
            return
        }
        if (entry.isDir) {
            navigateTo(entry.path)
        } else if (entry.archiveFormat != null) {
            openArchive(entry.path, entry.archiveFormat, null)
        } else {
            openFile(File(entry.path))
        }
    }

    private fun onRowLongClick(position: Int) {
        if (inArchive) return
        val parentOffset = if (hasParentRow()) 1 else 0
        if (parentOffset == 1 && position == 0) return
        val entry = visibleEntries.getOrNull(position - parentOffset) ?: return

        val actions = mutableListOf("Select")
        if (entry.archiveFormat != null) actions.add("Extract")
        actions.addAll(listOf("Rename", "Copy", "Move", "Compress", "Delete"))

        dialogBuilder()
            .setTitle(entry.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "Select" -> toggleSelect(entry.path)
                    "Extract" -> entry.archiveFormat?.let { showExtractDialog(entry.name, entry.path, it) }
                    "Rename" -> showRenameDialog(entry)
                    "Copy" -> {
                        selectedPaths.clear()
                        selectedPaths.add(entry.path)
                        copyToClipboard(ClipboardMode.COPY)
                    }
                    "Move" -> {
                        selectedPaths.clear()
                        selectedPaths.add(entry.path)
                        copyToClipboard(ClipboardMode.CUT)
                    }
                    "Compress" -> {
                        selectedPaths.clear()
                        selectedPaths.add(entry.path)
                        updateBars()
                        showCompressDialog()
                    }
                    "Delete" -> confirmDelete(listOf(entry.path))
                }
            }
            .show()
    }

    private fun toggleSelect(path: String) {
        if (path in selectedPaths) selectedPaths.remove(path) else selectedPaths.add(path)
        updateBars()
        adapter.notifyDataSetChanged()
    }

    private fun selectAll() {
        if (selectedPaths.size == visibleEntries.size && visibleEntries.isNotEmpty()) {
            selectedPaths.clear()
        } else {
            selectedPaths.clear()
            selectedPaths.addAll(visibleEntries.map { it.path })
        }
        updateBars()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selectedPaths.clear()
        updateBars()
        adapter.notifyDataSetChanged()
    }

    private fun toggleSearch(force: Boolean? = null) {
        searchActive = force ?: !searchActive
        if (!searchActive) {
            searchQuery = ""
            filterInput.setText("")
        }
        updateBars()
        if (searchActive) filterInput.requestFocus()
        applyFilter()
    }

    private fun cycleSort() {
        val next = when (sortBy) {
            SortBy.NAME -> if (sortAsc) SortBy.NAME to false else SortBy.SIZE to true
            SortBy.SIZE -> if (sortAsc) SortBy.SIZE to false else SortBy.DATE to true
            SortBy.DATE -> if (sortAsc) SortBy.DATE to false else SortBy.NAME to true
        }
        sortBy = next.first
        sortAsc = next.second
        prefs.edit().putString("sort_by", sortBy.name).putBoolean("sort_asc", sortAsc).apply()
        entries = sortEntries(entries, sortBy, sortAsc)
        applyFilter()
    }

    private fun toggleHidden() {
        showHidden = !showHidden
        prefs.edit().putBoolean("show_hidden", showHidden).apply()
        refresh()
    }

    private fun copyToClipboard(mode: ClipboardMode) {
        if (selectedPaths.isEmpty()) return
        clipboardPaths = selectedPaths.toList()
        clipboardMode = mode
        selectedPaths.clear()
        updateBars()
        adapter.notifyDataSetChanged()
    }

    private fun clearClipboard() {
        clipboardPaths = emptyList()
        clipboardMode = null
        updateBars()
    }

    // ---- Native Engine Ops ----

    private fun openArchive(path: String, format: ArchiveFormat, password: String?) {
        runBusy("Opening archive...") {
            try {
                val list = NativeEngine.archiveList(path, format, password)
                onMain {
                    archiveFile = path
                    archiveFormat = format
                    archivePassword = password
                    archiveEntries = list
                    archiveSubPath = ""
                    updateArchiveView()
                }
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    onMain {
                        showPasswordDialog(File(path).name, e.code == "WRONG_PASSWORD") { pw ->
                            openArchive(path, format, pw)
                        }
                    }
                } else {
                    throw e
                }
            }
        }
    }

    private fun extractArchive(path: String, format: ArchiveFormat, toSubfolder: Boolean, password: String?) {
        val file = File(path)
        val baseDir = file.parentFile?.absolutePath ?: currentDir
        val dest = if (toSubfolder) File(baseDir, stripArchiveExtension(file.name)).absolutePath else baseDir
        runBusy("Extracting ${file.name}...") {
            try {
                val count = NativeEngine.archiveExtract(path, format, dest, password)
                onMain {
                    toast("Extracted $count file(s)")
                    if (!inArchive) refresh()
                }
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    onMain {
                        showPasswordDialog(file.name, e.code == "WRONG_PASSWORD") { pw ->
                            extractArchive(path, format, toSubfolder, pw)
                        }
                    }
                } else {
                    throw e
                }
            }
        }
    }

    private fun extractSinglePreview(path: String, format: ArchiveFormat, entryPath: String, password: String?) {
        val previewDir = File(cacheDir, "preview")
        runBusy("Extracting preview...") {
            try {
                previewDir.deleteRecursively()
                previewDir.mkdirs()
                NativeEngine.archiveExtract(path, format, previewDir.absolutePath, password, entryPath)
                val out = File(previewDir, entryPath)
                onMain {
                    if (out.exists()) openFile(out) else toast("Preview file missing")
                }
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") {
                    onMain {
                        showPasswordDialog(File(path).name, e.code == "WRONG_PASSWORD") { pw ->
                            archivePassword = pw
                            extractSinglePreview(path, format, entryPath, pw)
                        }
                    }
                } else {
                    throw e
                }
            }
        }
    }

    private fun paste() {
        val mode = clipboardMode ?: return
        val srcs = clipboardPaths
        if (srcs.isEmpty()) return
        val dest = currentDir
        val move = mode == ClipboardMode.CUT
        runBusy(if (move) "Moving..." else "Copying...") {
            NativeEngine.copyOrMove(srcs, dest, move)
            onMain {
                clearClipboard()
                toast(if (move) "Moved" else "Copied")
                refresh()
            }
        }
    }

    private fun runBusy(label: String, block: () -> Unit) {
        onMain { showBusy(label) }
        executor.execute {
            try {
                block()
            } catch (e: Exception) {
                onMain { toast(e.message ?: "Operation failed") }
            } finally {
                onMain { dismissBusy() }
            }
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!isFinishing && !isDestroyed) block()
        } else {
            mainHandler.post {
                if (!isFinishing && !isDestroyed) block()
            }
        }
    }

    private fun showBusy(message: String) {
        dismissBusy()
        busyDialog = dialogBuilder()
            .setMessage(message)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> NativeEngine.cancel() }
            .show()
    }

    private fun dismissBusy() {
        runCatching { busyDialog?.dismiss() }
        busyDialog = null
    }

    // ---- Dialogs ----

    private fun dialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun showNewFolderDialog() {
        val input = EditText(this).apply {
            hint = "folder name"
            isSingleLine = true
            typeface = Typeface.MONOSPACE
        }
        dialogBuilder()
            .setTitle("New folder")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val target = File(currentDir, name).absolutePath
                    runBusy("Creating folder...") {
                        NativeEngine.mkdir(target)
                        onMain { refresh() }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameDialog(entry: FsEntry) {
        val input = EditText(this).apply {
            setText(entry.name)
            isSingleLine = true
            typeface = Typeface.MONOSPACE
        }
        dialogBuilder()
            .setTitle("Rename")
            .setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty() && name != entry.name) {
                    val dst = File(File(entry.path).parentFile ?: return@setPositiveButton, name).absolutePath
                    runBusy("Renaming...") {
                        NativeEngine.rename(entry.path, dst)
                        onMain { refresh() }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(paths: List<String>) {
        if (paths.isEmpty()) return
        dialogBuilder()
            .setTitle("Delete")
            .setMessage("Delete ${paths.size} item(s)?")
            .setPositiveButton("Delete") { _, _ ->
                runBusy("Deleting...") {
                    NativeEngine.delete(paths)
                    onMain {
                        toast("Deleted ${paths.size} item(s)")
                        refresh()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showExtractDialog(name: String, path: String, format: ArchiveFormat) {
        dialogBuilder()
            .setTitle("Extract")
            .setMessage(name)
            .setPositiveButton("To subfolder") { _, _ ->
                extractArchive(path, format, toSubfolder = true, password = null)
            }
            .setNeutralButton("Here") { _, _ ->
                extractArchive(path, format, toSubfolder = false, password = null)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCompressDialog() {
        val sources = selectedPaths.toList()
        if (sources.isEmpty()) return
        val formats = ArchiveFormat.createFormats
        val defaultName = File(sources.first()).nameWithoutExtension.ifBlank { "archive" }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(4))
        }
        val nameInput = EditText(this).apply {
            setText(defaultName)
            hint = "archive name"
            isSingleLine = true
            typeface = Typeface.MONOSPACE
        }
        val formatSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                formats.map { it.label }
            )
        }
        val levelLabel = monoText("Level: 6", 12f, DIM).apply {
            setPadding(0, dp(8), 0, dp(2))
        }
        val levelBar = SeekBar(this).apply {
            max = 9
            progress = 6
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    levelLabel.text = "Level: $progress"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        val pwInput = EditText(this).apply {
            hint = "password (optional)"
            isSingleLine = true
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        formatSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                pwInput.visibility = if (formats[position].supportsPassword) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        box.addView(nameInput)
        box.addView(formatSpinner)
        box.addView(levelLabel)
        box.addView(levelBar)
        box.addView(pwInput)

        dialogBuilder()
            .setTitle("Create archive")
            .setView(box)
            .setPositiveButton("Create") { _, _ ->
                val fmt = formats[formatSpinner.selectedItemPosition]
                val rawName = nameInput.text.toString().trim().ifBlank { "archive" }
                val fileName = if (rawName.lowercase(Locale.ROOT).endsWith(".${fmt.extension}")) {
                    rawName
                } else {
                    "$rawName.${fmt.extension}"
                }
                val dest = File(currentDir, fileName).absolutePath
                val pw = if (fmt.supportsPassword) pwInput.text.toString().ifEmpty { null } else null
                val level = levelBar.progress
                runBusy("Creating $fileName...") {
                    NativeEngine.archiveCreate(sources, dest, fmt, pw, level)
                    onMain {
                        toast("Created $fileName")
                        refresh()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPasswordDialog(title: String, wrong: Boolean, onSubmit: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = "password"
            isSingleLine = true
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val msg = if (wrong) "$title\nWrong password, try again." else title
        dialogBuilder()
            .setTitle("Password required")
            .setMessage(msg)
            .setView(input)
            .setPositiveButton("OK") { _, _ -> onSubmit(input.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- List Adapter ----

    private class RowHolder(
        val root: LinearLayout,
        val tag: TextView,
        val name: TextView,
        val meta: TextView
    )

    private inner class EntryAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleEntries.size + if (hasParentRow()) 1 else 0
        override fun getItem(position: Int): Any? = null
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val holder: RowHolder
            val view: View
            if (convertView == null) {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(9), dp(10), dp(9))
                }
                val tag = monoText("[F]", 12.5f, DIM).apply {
                    setPadding(dp(2), dp(2), dp(10), dp(2))
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val name = monoText("", 13.5f, FG).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
                val meta = monoText("", 10.5f, DIM)
                col.addView(name)
                col.addView(meta)
                row.addView(tag)
                row.addView(col)
                holder = RowHolder(row, tag, name, meta)
                row.tag = holder
                view = row
            } else {
                view = convertView
                holder = view.tag as RowHolder
            }

            val parentOffset = if (hasParentRow()) 1 else 0
            if (parentOffset == 1 && position == 0) {
                holder.root.setBackgroundColor(BG)
                holder.tag.text = "[D]"
                holder.tag.setTextColor(GREEN)
                holder.tag.setOnClickListener(null)
                holder.name.text = ".."
                holder.name.setTextColor(GREEN)
                holder.meta.text = "PARENT"
                return view
            }

            val entry = visibleEntries[position - parentOffset]
            val selected = entry.path in selectedPaths
            holder.root.setBackgroundColor(if (selected) SEL_BG else BG)

            when {
                selected -> {
                    holder.tag.text = "[*]"
                    holder.tag.setTextColor(GREEN)
                }
                entry.isDir -> {
                    holder.tag.text = "[D]"
                    holder.tag.setTextColor(GREEN)
                }
                entry.archiveFormat != null -> {
                    holder.tag.text = "[Z]"
                    holder.tag.setTextColor(AMBER)
                }
                else -> {
                    holder.tag.text = "[F]"
                    holder.tag.setTextColor(DIM)
                }
            }

            if (!inArchive) {
                holder.tag.setOnClickListener { toggleSelect(entry.path) }
            } else {
                holder.tag.setOnClickListener(null)
            }

            holder.name.text = if (entry.encrypted) "${entry.name} *" else entry.name
            holder.name.setTextColor(if (entry.isDir) FG else 0xFFD8D8D8.toInt())

            holder.meta.text = buildString {
                if (entry.isDir) append("DIR") else append(formatSize(entry.size))
                if (entry.modifiedMs > 0L) {
                    append("  ")
                    append(dateFormat.format(Date(entry.modifiedMs)))
                }
            }
            return view
        }
    }

    // ---- Tiny Helpers ----

    private fun monoText(text: String, sp: Float, color: Int): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = Typeface.MONOSPACE
    }

    private fun monoBtn(text: String, color: Int, onClick: () -> Unit): TextView = monoText(text, 12f, color).apply {
        setPadding(dp(5), dp(4), dp(5), dp(4))
        setOnClickListener { onClick() }
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(DIVIDER)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
