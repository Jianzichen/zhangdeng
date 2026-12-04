package com.reel.core.database

import com.reel.core.database.export.DiaryCsvExporter
import com.reel.core.model.DiaryEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class DiaryCsvExporterTest {

    @Test
    fun export_escapesCommasQuotesAndNewlines() {
        val csv = DiaryCsvExporter.export(
            listOf(
                DiaryEntry(
                    mediaId = "mood",
                    title = "花样年华",
                    year = 2000,
                    watchedDate = "2026-11-28",
                    rating = 4.5f,
                    note = "走廊那段, \"太长\"\n想起小时候"
                ),
                DiaryEntry(
                    mediaId = "yiyi",
                    title = "一一",
                    year = 2000,
                    watchedDate = "2026-10-30",
                    rating = 5f,
                    note = ""
                )
            )
        )
        val expected = """
            Date,Name,Year,Rating,Review
            2026-11-28,花样年华,2000,4.5,"走廊那段, ""太长""
            想起小时候"
            2026-10-30,一一,2000,5,
        """.trimIndent()
        assertEquals(expected, csv)
    }
}
