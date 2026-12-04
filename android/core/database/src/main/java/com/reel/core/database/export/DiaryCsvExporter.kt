package com.reel.core.database.export

import com.reel.core.model.DiaryEntry

object DiaryCsvExporter {
    private const val HEADER = "Date,Name,Year,Rating,Review"

    fun export(entries: List<DiaryEntry>): String {
        val sb = StringBuilder(HEADER)
        for (e in entries) {
            sb.append('\n')
            sb.append(escape(e.watchedDate)).append(',')
            sb.append(escape(e.title)).append(',')
            sb.append(e.year?.toString().orEmpty()).append(',')
            sb.append(if (e.rating > 0f) formatRating(e.rating) else "").append(',')
            sb.append(escape(e.note))
        }
        return sb.toString()
    }

    private fun formatRating(r: Float): String =
        if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()

    private fun escape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
