package com.wakebox.app.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecoverableFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val main get() = File(folder.root, "alarms.json")
    private val corrupt get() = File(folder.root, "alarms.json.corrupt")

    private fun read() = RecoverableFile(main).read { JSONArray(it).toString() }

    @Test
    fun `damaged main file is set aside and restored from the copy`() {
        RecoverableFile(main).write("[1,2]")
        main.writeText("[1,")

        assertEquals("[1,2]", read())
        assertEquals("[1,2]", main.readText())
        assertEquals("[1,", corrupt.readText())
    }

    @Test
    fun `empty or missing main file is restored from the copy`() {
        RecoverableFile(main).write("[1]")
        main.writeText("")
        assertEquals("[1]", read())
        main.delete()
        assertEquals("[1]", read())
    }

    @Test
    fun `file from an older version gets a copy on first read`() {
        main.writeText("[7]")
        assertEquals("[7]", read())
        main.writeText("garbage")
        assertEquals("[7]", read())
    }

    @Test
    fun `damaged file without a copy is kept when something new is saved`() {
        main.writeText("[1,")

        assertNull(read())
        RecoverableFile(main).write("[]")

        assertEquals("[1,", corrupt.readText())
    }

    @Test
    fun `no files reads as nothing`() {
        assertNull(read())
    }
}
