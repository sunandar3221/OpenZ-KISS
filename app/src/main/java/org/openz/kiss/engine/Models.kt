package org.openz.kiss.engine

import java.util.Locale

enum class ArchiveFormat(
    val code: String,
    val label: String,
    val extension: String,
    val isSingleStream: Boolean = false,
    val supportsPassword: Boolean = false
) {
    ZIP("ZIP", "ZIP", "zip", supportsPassword = true),
    SEVEN_ZIP("SEVEN_ZIP", "7Z", "7z", supportsPassword = true),
    TAR("TAR", "TAR", "tar"),
    TAR_GZ("TAR_GZ", "TAR.GZ", "tar.gz"),
    TAR_BZ2("TAR_BZ2", "TAR.BZ2", "tar.bz2"),
    TAR_XZ("TAR_XZ", "TAR.XZ", "tar.xz"),
    GZIP("GZIP", "GZ", "gz", isSingleStream = true),
    BZIP2("BZIP2", "BZ2", "bz2", isSingleStream = true),
    XZ("XZ", "XZ", "xz", isSingleStream = true);

    companion object {
        val createFormats: List<ArchiveFormat> = entries.filter { !it.isSingleStream }

        fun fromCode(code: String?): ArchiveFormat? =
            if (code.isNullOrBlank()) null else entries.firstOrNull { it.code == code }
    }
}

data class FsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long = 0L,
    val modifiedMs: Long = 0L,
    val archiveFormat: ArchiveFormat? = null,
    val isArchiveEntry: Boolean = false,
    val encrypted: Boolean = false
)

data class ArchiveEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val compressedSize: Long,
    val encrypted: Boolean
)

enum class SortBy(val label: String) {
    NAME("Name"),
    SIZE("Size"),
    DATE("Date")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED")
}

enum class ClipboardMode {
    COPY,
    CUT
}

class EngineException(val code: String, message: String) : Exception(message)

fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) {
        "$bytes B"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}

private val KNOWN_EXTENSIONS = listOf(
    ".tar.gz", ".tar.bz2", ".tar.xz",
    ".tgz", ".tbz2", ".tbz", ".txz",
    ".zip", ".7z", ".tar", ".gz", ".bz2", ".xz"
)

fun stripArchiveExtension(name: String): String {
    var current = name
    while (true) {
        val lower = current.lowercase(Locale.ROOT)
        val match = KNOWN_EXTENSIONS.firstOrNull { lower.endsWith(it) } ?: break
        val stripped = current.dropLast(match.length)
        if (stripped.isEmpty()) break
        current = stripped
    }
    return current
}

/**
 * Projects a flat list of archive entry paths into direct children of [virtualDir].
 */
fun archiveChildren(entries: List<ArchiveEntry>, virtualDir: String): List<FsEntry> {
    val prefix = virtualDir.trim('/').let { if (it.isEmpty()) "" else "$it/" }
    val dirs = linkedMapOf<String, FsEntry>()
    val files = mutableListOf<FsEntry>()

    for (entry in entries) {
        val norm = entry.path.replace('\\', '/').trimStart('/')
        if (prefix.isNotEmpty() && !norm.startsWith(prefix)) continue
        val remainder = norm.removePrefix(prefix).trimEnd('/')
        if (remainder.isEmpty()) continue

        val slashIdx = remainder.indexOf('/')
        if (slashIdx >= 0) {
            val dirName = remainder.substring(0, slashIdx)
            val fullDirPath = "$prefix$dirName"
            if (dirName !in dirs) {
                dirs[dirName] = FsEntry(
                    name = dirName,
                    path = fullDirPath,
                    isDir = true,
                    isArchiveEntry = true
                )
            }
        } else if (entry.isDir) {
            val fullDirPath = "$prefix$remainder"
            if (remainder !in dirs) {
                dirs[remainder] = FsEntry(
                    name = remainder,
                    path = fullDirPath,
                    isDir = true,
                    isArchiveEntry = true
                )
            }
        } else {
            files.add(
                FsEntry(
                    name = remainder,
                    path = norm,
                    isDir = false,
                    size = entry.size,
                    isArchiveEntry = true,
                    encrypted = entry.encrypted
                )
            )
        }
    }
    return dirs.values.toList() + files
}
