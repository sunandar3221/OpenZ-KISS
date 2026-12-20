package org.openz.kiss.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Thin JNI bridge to the pure-Rust `openz_core` library.
 */
object NativeEngine {
    init {
        System.loadLibrary("openz_core")
    }

    private external fun nativeListDir(path: String, showHidden: Boolean): String
    private external fun nativeMkdir(path: String): String
    private external fun nativeRename(src: String, dst: String): String
    private external fun nativeDelete(pathsJson: String): String
    private external fun nativeCopyOrMove(sourcesJson: String, destDir: String, moveFiles: Boolean): String
    private external fun nativeDetectFormat(path: String): String
    private external fun nativeArchiveList(path: String, format: String, password: String): String
    private external fun nativeArchiveExtract(
        path: String,
        format: String,
        destDir: String,
        password: String,
        onlyEntry: String
    ): String
    private external fun nativeArchiveCreate(
        sourcesJson: String,
        dest: String,
        format: String,
        password: String,
        level: Int
    ): String
    private external fun nativeCancel()

    private fun unwrap(rawJson: String): JSONObject {
        val obj = JSONObject(rawJson)
        if (!obj.optBoolean("ok", false)) {
            val code = obj.optString("code", "IO_ERROR")
            val message = obj.optString("error", "Operation failed")
            throw EngineException(code, message)
        }
        return obj
    }

    fun listDir(path: String, showHidden: Boolean): List<FsEntry> {
        val arr = unwrap(nativeListDir(path, showHidden)).getJSONArray("data")
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    FsEntry(
                        name = o.getString("name"),
                        path = o.getString("path"),
                        isDir = o.getBoolean("is_dir"),
                        size = o.optLong("size", 0L),
                        modifiedMs = o.optLong("modified_ms", 0L),
                        archiveFormat = if (o.isNull("archive_format")) {
                            null
                        } else {
                            ArchiveFormat.fromCode(o.optString("archive_format"))
                        }
                    )
                )
            }
        }
    }

    fun mkdir(path: String) {
        unwrap(nativeMkdir(path))
    }

    fun rename(src: String, dst: String) {
        unwrap(nativeRename(src, dst))
    }

    fun delete(paths: List<String>) {
        unwrap(nativeDelete(JSONArray(paths).toString()))
    }

    fun copyOrMove(sources: List<String>, destDir: String, moveFiles: Boolean) {
        unwrap(nativeCopyOrMove(JSONArray(sources).toString(), destDir, moveFiles))
    }

    fun detectFormat(path: String): ArchiveFormat? {
        val obj = unwrap(nativeDetectFormat(path))
        return if (obj.isNull("data")) null else ArchiveFormat.fromCode(obj.optString("data"))
    }

    fun archiveList(path: String, format: ArchiveFormat, password: String? = null): List<ArchiveEntry> {
        val arr = unwrap(nativeArchiveList(path, format.code, password.orEmpty())).getJSONArray("data")
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    ArchiveEntry(
                        path = o.getString("path"),
                        name = o.getString("name"),
                        isDir = o.getBoolean("is_dir"),
                        size = o.optLong("size", 0L),
                        compressedSize = o.optLong("compressed_size", 0L),
                        encrypted = o.optBoolean("encrypted", false)
                    )
                )
            }
        }
    }

    fun archiveExtract(
        path: String,
        format: ArchiveFormat,
        destDir: String,
        password: String? = null,
        onlyEntry: String? = null
    ): Long {
        return unwrap(
            nativeArchiveExtract(
                path,
                format.code,
                destDir,
                password.orEmpty(),
                onlyEntry.orEmpty()
            )
        ).optLong("data", 0L)
    }

    fun archiveCreate(
        sources: List<String>,
        dest: String,
        format: ArchiveFormat,
        password: String? = null,
        level: Int = 6
    ) {
        unwrap(
            nativeArchiveCreate(
                JSONArray(sources).toString(),
                dest,
                format.code,
                password.orEmpty(),
                level
            )
        )
    }

    fun cancel() {
        nativeCancel()
    }
}
