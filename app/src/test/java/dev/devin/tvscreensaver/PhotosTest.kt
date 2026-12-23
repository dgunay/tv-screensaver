package dev.devin.tvscreensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhotosTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun add(name: String) = File(tmp.root, name).apply { writeText("x") }

    @Test fun showsAllBeforeRepeating() {
        repeat(5) { add("$it.jpg") }
        add("0.txt"); add("half.jpg.part")
        val photos = Photos(tmp.root)
        var last: File? = null
        repeat(20) {
            val round = List(5) { photos.next()!! }
            assertEquals(5, round.toSet().size)
            assertNotEquals(last, round.first())
            last = round.last()
        }
    }

    @Test fun newImagesComeNextAndDeletedOnesGo() {
        repeat(5) { add("$it.jpg") }
        val photos = Photos(tmp.root)
        photos.next()
        val new = add("new.jpg")
        assertEquals(new, photos.next())
        File(tmp.root, "3.jpg").delete()
        assertTrue(List(20) { photos.next()!!.name }.none { it == "3.jpg" })
        tmp.root.listFiles()!!.forEach { it.delete() }
        assertNull(photos.next())
    }

    @Test fun stripsTakeEveryTenthTurn() {
        repeat(5) { add("$it.jpg") }
        repeat(3) { add("strip-$it.jpg") }
        val photos = Photos(tmp.root)
        assertTrue(List(20) { photos.next()!!.name }.none { it.startsWith("strip-") })
        val turns = List(60) { photos.strips()?.size }
        val first = turns.indexOfFirst { it != null }
        assertTrue(first in 1..9)
        assertEquals(List(60) { if (it % 10 == first) 3 else null }, turns)
    }

    @Test fun readsWhereTheTextGoes() {
        assertEquals(Placement(true, false, false, Beside(0.5f, 0.25f)), readBeside("left 960 480"))
        assertEquals(Placement(true, true, true, Beside(0.5f, 0.25f)), readBeside("right 960 480\n"))
        assertEquals(null, readBeside("right")); assertEquals(null, readBeside("left x 480"))
    }

    @Test fun readsCaptions() {
        fun read(text: String) = readCaption(File(tmp.root, "x.jpg").also { File(tmp.root, "x.txt").writeText(text) })
        assertEquals(Caption("Kyoto, Japan", "Saturday"), read("Kyoto, Japan\nSaturday\n"))
        assertEquals(Caption("Kyoto, Japan", null, "May 22, 2025"), read("Kyoto, Japan\tMay 22, 2025"))
        assertEquals(null, read(""))
    }
}
