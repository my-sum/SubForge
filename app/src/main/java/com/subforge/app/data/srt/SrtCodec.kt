package com.subforge.app.data.srt

import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleDisplayMode

/**
 * Pure Kotlin SRT & WebVTT parser and serializer.
 */
object SrtCodec {

    private val TIMECODE_REGEX = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})"""
    )

    fun parse(content: String, projectId: Long = 0L): List<SubtitleCue> {
        val normalized = content
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val blocks = normalized.split(Regex("""\n{2,}"""))
        val cues = mutableListOf<SubtitleCue>()
        var runningIndex = 1

        for (rawBlock in blocks) {
            val lines = rawBlock.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines.first().startsWith("WEBVTT", ignoreCase = true) ||
                lines.first().startsWith("NOTE", ignoreCase = true)
            ) {
                continue
            }

            val timeLineIdx = lines.indexOfFirst { TIMECODE_REGEX.containsMatchIn(it) }
            if (timeLineIdx < 0) continue

            val match = TIMECODE_REGEX.find(lines[timeLineIdx]) ?: continue
            val startMs = parseTimestampGroup(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4]
            )
            val endMs = parseTimestampGroup(
                match.groupValues[5],
                match.groupValues[6],
                match.groupValues[7],
                match.groupValues[8]
            ).coerceAtLeast(startMs + 100L)

            val textLines = lines.drop(timeLineIdx + 1)
                .map { stripInlineTags(it) }
                .filter { it.isNotBlank() }
            if (textLines.isEmpty()) continue

            cues += SubtitleCue(
                projectId = projectId,
                cueIndex = runningIndex++,
                startMs = startMs,
                endMs = endMs,
                originalText = textLines.joinToString("\n"),
                translatedText = ""
            )
        }
        return cues
    }

    fun encodeSrt(
        cues: List<SubtitleCue>,
        mode: SubtitleDisplayMode = SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP
    ): String {
        val sb = StringBuilder()
        cues.sortedBy { it.startMs }.forEachIndexed { idx, cue ->
            val body = formatCueBody(cue, mode)
            if (body.isBlank()) return@forEachIndexed
            sb.append(idx + 1).append('\n')
            sb.append(formatSrtTime(cue.startMs))
                .append(" --> ")
                .append(formatSrtTime(cue.endMs))
                .append('\n')
            sb.append(body).append("\n\n")
        }
        return sb.toString()
    }

    fun formatCueBody(cue: SubtitleCue, mode: SubtitleDisplayMode): String {
        val orig = cue.originalText.trim()
        val trans = cue.translatedText.trim()
        return when (mode) {
            SubtitleDisplayMode.ORIGINAL_ONLY -> orig
            SubtitleDisplayMode.TRANSLATED_ONLY -> trans.ifBlank { orig }
            SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP -> when {
                trans.isNotBlank() && orig.isNotBlank() -> "$trans\n$orig"
                trans.isNotBlank() -> trans
                else -> orig
            }
            SubtitleDisplayMode.BILINGUAL_ORIGINAL_TOP -> when {
                orig.isNotBlank() && trans.isNotBlank() -> "$orig\n$trans"
                orig.isNotBlank() -> orig
                else -> trans
            }
        }
    }

    fun formatSrtTime(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val hours = safeMs / 3_600_000
        val minutes = (safeMs % 3_600_000) / 60_000
        val seconds = (safeMs % 60_000) / 1_000
        val millis = safeMs % 1_000
        return String.format("%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatShortTime(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val hours = safeMs / 3_600_000
        val minutes = (safeMs % 3_600_000) / 60_000
        val seconds = (safeMs % 60_000) / 1_000
        val tenths = (safeMs % 1_000) / 100
        return if (hours > 0) {
            String.format("%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
        } else {
            String.format("%02d:%02d.%d", minutes, seconds, tenths)
        }
    }

    private fun parseTimestampGroup(
        hoursPart: String,
        minutesPart: String,
        secondsPart: String,
        millisPart: String
    ): Long {
        val hours = hoursPart.removeSuffix(":").toLongOrNull() ?: 0L
        val minutes = minutesPart.toLongOrNull() ?: 0L
        val seconds = secondsPart.toLongOrNull() ?: 0L
        val millis = millisPart.toLongOrNull() ?: 0L
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun stripInlineTags(line: String): String =
        line.replace(Regex("""<[^>]+>"""), "")
            .replace(Regex("""\{\\[^}]+\}"""), "")
            .trim()
}
