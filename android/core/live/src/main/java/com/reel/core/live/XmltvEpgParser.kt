package com.reel.core.live

import com.reel.core.model.ChannelEpg
import com.reel.core.model.EpgProgram
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.SAXParserFactory

object XmltvEpgParser {

    private val XMLTV_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")

    fun parse(input: InputStream, nowEpochMs: Long): Map<String, ChannelEpg> {
        val idToName = mutableMapOf<String, String>()
        val byChannel = mutableMapOf<String, MutableList<EpgProgram>>()

        val factory = SAXParserFactory.newInstance()
        val saxParser = factory.newSAXParser()
        saxParser.parse(input, object : DefaultHandler() {
            private var currentChId = ""
            private var progChId = ""
            private var progStart = 0L
            private var progStop = 0L
            private var progTitle = ""
            private val textBuf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                textBuf.setLength(0)
                when (qName) {
                    "channel" -> currentChId = attrs.getValue("id").orEmpty()
                    "programme" -> {
                        progChId = attrs.getValue("channel").orEmpty()
                        progStart = parseTime(attrs.getValue("start").orEmpty())
                        progStop = parseTime(attrs.getValue("stop").orEmpty())
                        progTitle = ""
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                textBuf.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val text = textBuf.toString().trim()
                when (qName) {
                    "display-name" -> if (currentChId.isNotBlank() && text.isNotBlank()) idToName[currentChId] = text
                    "channel" -> currentChId = ""
                    "title" -> if (progChId.isNotBlank()) progTitle = text
                    "programme" -> {
                        if (progChId.isNotBlank() && progTitle.isNotBlank() && progStart > 0L && progStop > progStart) {
                            val chName = idToName[progChId] ?: progChId
                            byChannel.getOrPut(chName) { mutableListOf() }.add(
                                EpgProgram(chName, progTitle, progStart, progStop)
                            )
                        }
                        progChId = ""
                    }
                }
            }
        })

        return byChannel.mapValues { (name, list) ->
            val sorted = list.sortedBy { it.startEpochMs }
            val current = sorted.firstOrNull { nowEpochMs in it.startEpochMs until it.endEpochMs }
            val next = sorted.firstOrNull { it.startEpochMs >= (current?.endEpochMs ?: nowEpochMs) }
            ChannelEpg(channelName = name, current = current, next = next, allToday = sorted)
        }
    }

    internal fun parseTime(raw: String): Long {
        val normalized = raw.trim().let {
            if (it.contains(" ")) it else "${it.take(14)} +0800"
        }
        return runCatching {
            OffsetDateTime.parse(normalized, XMLTV_FORMAT).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }
}
