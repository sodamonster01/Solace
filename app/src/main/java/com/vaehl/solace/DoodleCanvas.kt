package com.vaehl.solace

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class MessageSegment {
    data class TextPart(val text: String) : MessageSegment()
    data class DoodlePart(val title: String, val svgMarkup: String) : MessageSegment()
    data class SketchingInProgress(val title: String, val shapeCount: Int) : MessageSegment()
}

object DoodleParser {

    // Matches:
    // 1) <doodle title="..."> ... <svg ...>...</svg> ... </doodle>
    // 2) ```svg ... <svg ...>...</svg> ... ```
    // 3) bare <svg ...>...</svg>
    private val COMPLETE_DOODLE_REGEX = Regex(
        """(?:<doodle(?:\s+title\s*=\s*["']([^"']*)["'])?\s*>\s*(?:```(?:svg|xml)?\s*)?(<svg\b[\s\S]*?</svg>)\s*(?:```\s*)?</doodle>)|(?:```(?:svg|xml)\s*(<svg\b[\s\S]*?</svg>)\s*```)|(<svg\b[\s\S]*?</svg>)""",
        setOf(RegexOption.IGNORE_CASE),
    )

    private val OPEN_DOODLE_START = Regex(
        """<doodle(?:\s+title\s*=\s*["']([^"']*)["'])?[^>]*>|```(?:svg|xml)\b|<svg\b""",
        setOf(RegexOption.IGNORE_CASE),
    )

    private val SHAPE_TAG_REGEX = Regex(
        """<(?:path|circle|ellipse|rect|line|polygon|polyline|text)\b""",
        setOf(RegexOption.IGNORE_CASE),
    )

    private val SVG_TITLE_TAG = Regex(
        """<title[^>]*>([^<]{1,80})</title>""",
        setOf(RegexOption.IGNORE_CASE),
    )

    fun parseMessageSegments(raw: String, isStreaming: Boolean = false): List<MessageSegment> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<MessageSegment>()
        var cursor = 0

        for (match in COMPLETE_DOODLE_REGEX.findAll(raw)) {
            val start = match.range.first
            if (start > cursor) {
                val before = raw.substring(cursor, start).trim()
                if (before.isNotEmpty()) out.add(MessageSegment.TextPart(before))
            }

            val explicitTitle = match.groups[1]?.value?.trim().orEmpty()
            val svg = (match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value).orEmpty().trim()
            if (svg.isNotEmpty() && SHAPE_TAG_REGEX.containsMatchIn(svg)) {
                val innerTitle = SVG_TITLE_TAG.find(svg)?.groups?.get(1)?.value?.trim().orEmpty()
                val title = explicitTitle.ifEmpty { innerTitle.ifEmpty { "Sandbox Doodle" } }
                out.add(MessageSegment.DoodlePart(title = title, svgMarkup = svg))
            }
            cursor = match.range.last + 1
        }

        val tail = raw.substring(cursor)
        if (tail.isNotEmpty()) {
            if (isStreaming) {
                val openMatch = OPEN_DOODLE_START.find(tail)
                if (openMatch != null) {
                    val beforeOpen = tail.substring(0, openMatch.range.first).trim()
                    if (beforeOpen.isNotEmpty()) out.add(MessageSegment.TextPart(beforeOpen))
                    val partialChunk = tail.substring(openMatch.range.first)
                    val title = openMatch.groups[1]?.value?.trim().orEmpty().ifEmpty { "Sketching..." }
                    val shapes = SHAPE_TAG_REGEX.findAll(partialChunk).count()
                    out.add(MessageSegment.SketchingInProgress(title = title, shapeCount = shapes))
                    return out
                }
            }
            val cleanTail = tail.trim()
            if (cleanTail.isNotEmpty()) out.add(MessageSegment.TextPart(cleanTail))
        }

        return out
    }

    /**
     * Strips complete and in-progress doodle/SVG markup so Kokoro TTS never reads raw XML aloud.
     */
    fun stripDoodlesForSpeech(raw: String, isStreaming: Boolean = false): String {
        if (raw.isEmpty()) return ""
        var text = COMPLETE_DOODLE_REGEX.replace(raw, " ")
        val openMatch = OPEN_DOODLE_START.find(text)
        if (openMatch != null) {
            text = text.substring(0, openMatch.range.first)
        }
        if (isStreaming) {
            // Guard against half-streamed opening tags like "<", "<d", "<sv", or "``"
            text = text.replace(Regex("(?:<[a-zA-Z/!?]*|`{1,3}[a-zA-Z]*)$"), "")
        }
        return text
            .replace(Regex("```[a-zA-Z]*"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Returns index in [raw] where any unfinished doodle/svg tag starts, or -1 if none.
     * Used during live streaming TTS to pause speaking right before XML starts.
     */
    fun findFirstUnclosedDoodleStart(raw: String, fromIndex: Int = 0): Int {
        if (fromIndex >= raw.length) return -1
        val sub = raw.substring(fromIndex)
        val open = OPEN_DOODLE_START.find(sub) ?: return -1
        return fromIndex + open.range.first
    }

    /**
     * Replaces heavy SVG markup with a compact note for KV-cache rollover and Obsidian journal distillation.
     */
    fun summarizeDoodlesForContext(raw: String): String {
        if (raw.isEmpty()) return ""
        return COMPLETE_DOODLE_REGEX.replace(raw) { m ->
            val explicitTitle = m.groups[1]?.value?.trim().orEmpty()
            val svg = (m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value).orEmpty()
            val innerTitle = SVG_TITLE_TAG.find(svg)?.groups?.get(1)?.value?.trim().orEmpty()
            val title = explicitTitle.ifEmpty { innerTitle.ifEmpty { "sketch" } }
            "[Drew a doodle: \"$title\"]"
        }.trim()
    }

    fun sanitizeSvg(rawSvg: String): String {
        var s = rawSvg.trim()
        // Strip accidental markdown fences if any crept inside
        s = s.replace(Regex("^```(?:svg|xml)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

        // Normalize curly/smart quotes that break XML attribute parsing
        s = s.replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')

        // Normalize common HTML entities unsupported by Android SAX XML parser
        s = s.replace("&nbsp;", " ")
            .replace("&mdash;", "-")
            .replace("&ndash;", "-")
            .replace("&copy;", "(c)")

        // Sandbox safety: strip scripts, inline event handlers, and external http(s)/javascript refs
        s = s.replace(Regex("<script\\b[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("<foreignObject\\b[\\s\\S]*?</foreignObject>", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\son[a-z]+\\s*=\\s*\"[^\"]*\"", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\son[a-z]+\\s*=\\s*'[^']*'", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("(?:xlink:)?href\\s*=\\s*[\"'](?:https?:|javascript:)[^\"']*[\"']", RegexOption.IGNORE_CASE), "")

        // Escape bare ampersands that break XML parsers (e.g. "Cats & Coffee")
        s = s.replace(Regex("&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)"), "&amp;")

        // Ensure opening <svg ...> has exact W3C http:// namespace (https:// causes "SVG document is empty" in AndroidSVG!)
        val svgTagMatch = Regex("<svg\\b([^>]*)>", RegexOption.IGNORE_CASE).find(s)
        if (svgTagMatch != null) {
            var attrs = svgTagMatch.groups[1]?.value.orEmpty()
            // Remove any malformed/https xmlns and force exact canonical http://www.w3.org/2000/svg
            attrs = attrs.replace(Regex("""\s*xmlns\s*=\s*["'][^"']*["']""", RegexOption.IGNORE_CASE), "")
            attrs += """ xmlns="http://www.w3.org/2000/svg""""
            if (!attrs.contains("viewBox=", ignoreCase = true)) {
                val w = Regex("""width\s*=\s*["'](\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE).find(attrs)?.groups?.get(1)?.value ?: "400"
                val h = Regex("""height\s*=\s*["'](\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE).find(attrs)?.groups?.get(1)?.value ?: "300"
                attrs += """ viewBox="0 0 $w $h""""
            }
            // Remove percentage width/height so AndroidSVG sizes cleanly from viewBox
            attrs = attrs.replace(Regex("""\s+(?:width|height)\s*=\s*["'][^"']*%["']""", RegexOption.IGNORE_CASE), "")
            s = s.replaceRange(svgTagMatch.range, "<svg$attrs>")
        }

        // Auto-self-close void SVG primitive tags when the model forgot "/>" and didn't write a closing tag
        val voidTags = listOf("rect", "circle", "ellipse", "line", "polygon", "polyline", "path", "stop")
        for (tag in voidTags) {
            if (!s.contains("</$tag>", ignoreCase = true)) {
                s = s.replace(Regex("<($tag\\b[^>]*?)(?<!/)>", RegexOption.IGNORE_CASE), "<$1/>")
            }
        }

        return s
    }
}

object DoodleRenderer {

    private const val PAPER_BG_COLOR = 0xFFFAF6EE.toInt() // Warm sketchbook cream paper

    suspend fun renderSvgToBitmap(
        svgMarkup: String,
        targetWidthPx: Int = 800,
    ): Result<Bitmap> = withContext(Dispatchers.Default) {
        runCatching {
            val clean = DoodleParser.sanitizeSvg(svgMarkup)
            val svg = SVG.getFromString(clean)
            val vb = svg.documentViewBox
            val aspect = if (vb != null && vb.width() > 1f && vb.height() > 1f) {
                (vb.height() / vb.width()).coerceIn(0.45f, 1.8f)
            } else {
                0.75f // default 4:3
            }

            val width = targetWidthPx.coerceIn(256, 1280)
            val height = (width * aspect).toInt().coerceIn(180, 1280)

            svg.setDocumentWidth(width.toFloat())
            svg.setDocumentHeight(height.toFloat())

            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(PAPER_BG_COLOR)
            svg.renderToCanvas(canvas)
            bmp
        }
    }

    fun encodePngBytes(bitmap: Bitmap): ByteArray {
        val bos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    fun slugifyTitle(title: String): String {
        val cleaned = title.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(28)
        return cleaned.ifEmpty { "doodle" }
    }

    suspend fun saveToGallery(context: Context, title: String, bitmap: Bitmap): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "Solace_${ts}_${slugifyTitle(title)}.png"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Solace")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Could not create Gallery entry")
                    resolver.openOutputStream(uri)?.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            error("PNG compression failed")
                        }
                    } ?: error("Could not open Gallery stream")

                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Pictures/Solace/$fileName"
                } else {
                    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Solace").apply { mkdirs() }
                    val file = File(dir, fileName)
                    FileOutputStream(file).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    file.name
                }
            }
        }
}
