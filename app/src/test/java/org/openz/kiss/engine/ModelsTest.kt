package org.openz.kiss.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test
    fun archiveFormatFromCode() {
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.fromCode("ZIP"))
        assertEquals(ArchiveFormat.SEVEN_ZIP, ArchiveFormat.fromCode("SEVEN_ZIP"))
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.fromCode("TAR_GZ"))
        assertNull(ArchiveFormat.fromCode("UNKNOWN"))
    }

    @Test
    fun formatSizeReadable() {
        assertEquals("0 B", formatSize(0L))
        assertEquals("512 B", formatSize(512L))
        assertEquals("1.0 KB", formatSize(1024L))
        assertEquals("1.5 MB", formatSize(1536L * 1024L))
    }

    @Test
    fun stripExtensions() {
        assertEquals("backup", stripArchiveExtension("backup.tar.gz"))
        assertEquals("app", stripArchiveExtension("app.zip"))
        assertEquals("data", stripArchiveExtension("data.7z"))
    }

    @Test
    fun archiveChildrenProjectsHierarchy() {
        val entries = listOf(
            ArchiveEntry("docs/a.txt", "a.txt", false, 10, 5, false),
            ArchiveEntry("docs/sub/b.txt", "b.txt", false, 20, 10, false),
            ArchiveEntry("root.txt", "root.txt", false, 5, 5, false)
        )
        val root = archiveChildren(entries, "")
        assertEquals(2, root.size)
        assertTrue(root[0].isDir && root[0].name == "docs")
        assertEquals("root.txt", root[1].name)

        val docs = archiveChildren(entries, "docs")
        assertEquals(2, docs.size)
        assertTrue(docs[0].isDir && docs[0].name == "sub")
        assertEquals("a.txt", docs[1].name)
    }
}
