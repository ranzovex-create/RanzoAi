package com.example

import com.example.live.UiDump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiDumpTest {
    private val xml = """<hierarchy rotation="0">
<node index="0" text="Search &amp; play" resource-id="app:id/search_bar" class="android.widget.EditText" package="com.example.app" content-desc="" clickable="true" bounds="[100,80][900,200]" />
<node index="1" text="" resource-id="app:id/play" class="android.widget.ImageButton" package="com.example.app" content-desc="Play video" clickable="true" bounds="[400,1000][600,1200]" />
<node index="2" text="hidden" resource-id="" class="android.widget.TextView" package="com.example.app" content-desc="" clickable="false" bounds="[0,0][0,0]" />
</hierarchy>"""

    @Test fun readsLabelsBoxesAndInputs() {
        val p = UiDump.parse(xml)
        assertEquals("com.example.app", p.pkg)
        assertEquals(2, p.entries.size)
        assertEquals("Search & play", p.entries[0].label)
        assertTrue(p.entries[0].input)
        assertEquals("Play video", p.entries[1].label)
        assertEquals("play", p.entries[1].id)
        assertEquals(400, p.entries[1].left)
        assertFalse(p.entries.any { it.label == "hidden" })
    }
}
