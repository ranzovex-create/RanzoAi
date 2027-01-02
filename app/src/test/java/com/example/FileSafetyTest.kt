package com.example

import com.example.engine.FileSystemEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Only refusals are tested here: they happen before any root command, so no phone is needed. */
class FileSafetyTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("jarvisfs").toFile().also { it.deleteOnExit() }

    @Test fun protectedPathsAreRefusedByEveryOperation() = runBlocking {
        val bad = listOf("/system/bin/sh", "/data/data/com.other.app/files/x", "/data/adb/modules", "/sdcard", "/")
        for (p in bad) {
            assertFalse(p, FileSystemEngine.deleteFile(p).success)
            assertFalse(p, FileSystemEngine.moveFile(p, "/sdcard/Download/x").success)
            assertFalse(p, FileSystemEngine.copyFile(p, "/sdcard/Download/x").success)
            assertFalse(p, FileSystemEngine.compressToZip(p, "/sdcard/Download/x.zip").success)
        }
        assertFalse(FileSystemEngine.moveFile("/sdcard/Download/a.txt", "/system/a.txt").success)
        assertFalse(FileSystemEngine.copyFile("/sdcard/Download/a.txt", "/data/data/com.other/a.txt").success)
        assertFalse(FileSystemEngine.extractZip("/sdcard/Download/a.zip", "/system/etc").success)
    }

    @Test fun traversalIsRefused() = runBlocking {
        assertFalse(FileSystemEngine.deleteFile("/sdcard/Download/../../data/data").success)
    }

    @Test fun existingTargetIsNeverOverwritten() = runBlocking {
        val d = tmp()
        val a = File(d, "a.txt").apply { writeText("A") }
        val b = File(d, "b.txt").apply { writeText("B") }
        assertFalse(FileSystemEngine.moveFile(a.path, b.path).success)
        assertFalse(FileSystemEngine.copyFile(a.path, b.path).success)
        assertFalse(FileSystemEngine.renameFile(a.path, "b.txt").success)
        assertEquals("B", b.readText())
        assertEquals("A", a.readText())
    }

    @Test fun zipCannotBeCreatedOverAnExistingFileOrInsideItsSource() = runBlocking {
        val d = tmp()
        File(d, "f.txt").writeText("x")
        val existing = File(d, "out.zip").apply { writeText("keep") }
        assertFalse(FileSystemEngine.compressToZip(File(d, "f.txt").path, existing.path).success)
        assertEquals("keep", existing.readText())
        assertFalse(FileSystemEngine.compressToZip(d.path, File(d, "inside.zip").path).success)
    }

    @Test fun extractRefusesOverwriteAndZipSlip() = runBlocking {
        val d = tmp()
        val zip = File(d, "t.zip")
        ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(ZipEntry("keep.txt")); z.write("new".toByteArray()); z.closeEntry() }
        val dest = File(d, "dest").apply { mkdirs() }
        val existing = File(dest, "keep.txt").apply { writeText("old") }
        assertFalse(FileSystemEngine.extractZip(zip.path, dest.path).success)
        assertEquals("old", existing.readText())

        val evil = File(d, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z -> z.putNextEntry(ZipEntry("../escaped.txt")); z.write("x".toByteArray()); z.closeEntry() }
        val dest2 = File(d, "dest2").apply { mkdirs() }
        assertFalse(FileSystemEngine.extractZip(evil.path, dest2.path).success)
        assertFalse(File(d, "escaped.txt").exists())
    }

    @Test fun cleanZipExtractsWithoutOverwriting() = runBlocking {
        val d = tmp()
        val zip = File(d, "ok.zip")
        ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(ZipEntry("sub/a.txt")); z.write("hello".toByteArray()); z.closeEntry() }
        val dest = File(d, "out")
        assertTrue(FileSystemEngine.extractZip(zip.path, dest.path).success)
        assertEquals("hello", File(dest, "sub/a.txt").readText())
    }
}
