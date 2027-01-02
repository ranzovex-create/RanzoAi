package com.example

import com.example.engine.GalleryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryEngineTest {
    private val lines = listOf(
        "1700000300|/sdcard/DCIM/Camera/IMG_3.jpg",
        "1700000100|/sdcard/DCIM/Camera/IMG_1.jpg",
        "1700000200|/sdcard/DCIM/Camera/IMG_2.png",
        "1700000250|/sdcard/DCIM/Camera/VID_1.mp4",
        "1700000400|/sdcard/Pictures/Screenshots/Screenshot_1.png",
        "1700000500|/sdcard/DCIM/.thumbnails/t1.jpg",
        "1700000600|/sdcard/DCIM/Camera/.trashed-123-IMG_9.jpg",
        "1700000700|/sdcard/Download/notes.pdf",
        "bad line"
    )

    @Test fun photosAreNewestFirstWithoutScreenshotsThumbnailsOrTrash() {
        val photos = GalleryEngine.parseStat(lines, GalleryEngine.Kind.PHOTO)
        assertEquals(listOf("IMG_3.jpg", "IMG_2.png", "IMG_1.jpg"), photos.map { it.path.substringAfterLast('/') })
    }

    @Test fun videosAndScreenshotsAreSeparate() {
        assertEquals(1, GalleryEngine.parseStat(lines, GalleryEngine.Kind.VIDEO).size)
        assertEquals("Screenshot_1.png", GalleryEngine.parseStat(lines, GalleryEngine.Kind.SCREENSHOT).single().path.substringAfterLast('/'))
        assertEquals(5, GalleryEngine.parseStat(lines, GalleryEngine.Kind.ANY).size)
    }

    @Test fun firstLastAndMiddlePicks() {
        val all = GalleryEngine.parseStat(lines, GalleryEngine.Kind.PHOTO)
        assertEquals(listOf("IMG_3.jpg", "IMG_2.png"), GalleryEngine.pick(all, "newest", 0, 2).map { it.path.substringAfterLast('/') })
        assertEquals(listOf("IMG_1.jpg", "IMG_2.png"), GalleryEngine.pick(all, "oldest", 0, 2).map { it.path.substringAfterLast('/') })
        assertEquals(listOf("IMG_2.png"), GalleryEngine.pick(all, "newest", 1, 1).map { it.path.substringAfterLast('/') })
        assertTrue(GalleryEngine.pick(all, "newest", 10, 2).isEmpty())
    }
}
