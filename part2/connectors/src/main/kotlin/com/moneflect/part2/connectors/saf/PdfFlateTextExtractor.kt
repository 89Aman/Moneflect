package com.moneflect.part2.connectors.saf

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.Inflater

/**
 * Extracts text from binary PDFs by scanning `stream ... endstream` blocks,
 * decompressing `FlateDecode` streams via [Inflater] (falling back to raw bytes
 * when uncompressed), and parsing PDF `(...) Tj` and `[...] TJ` text operators.
 *
 * Falls back to UTF-8 plain text when no PDF `stream ... endstream` blocks are present.
 */
object PdfFlateTextExtractor : PdfTextExtractor {

    private val STREAM_KEYWORD = "stream".toByteArray(Charsets.ISO_8859_1)
    private val ENDSTREAM_KEYWORD = "endstream".toByteArray(Charsets.ISO_8859_1)

    override fun extractText(inputStream: InputStream): String {
        val bytes = inputStream.readBytes()
        if (bytes.isEmpty()) return ""

        val streams = findStreamBlocks(bytes)
        if (streams.isEmpty()) {
            return bytes.toString(Charsets.UTF_8)
        }

        val extracted = StringBuilder()
        for (block in streams) {
            val contentBytes = if (block.isFlateDecode) {
                inflateBytes(block.rawData) ?: block.rawData
            } else {
                block.rawData
            }
            val content = contentBytes.toString(Charsets.ISO_8859_1)
            val text = extractTextOperators(content)
            if (text.isNotBlank()) {
                if (extracted.isNotEmpty() && !extracted.endsWith('\n')) {
                    extracted.append('\n')
                }
                extracted.append(text)
            }
        }
        return extracted.toString().trim()
    }

    private data class StreamBlock(
        val isFlateDecode: Boolean,
        val rawData: ByteArray,
    )

    private fun findStreamBlocks(bytes: ByteArray): List<StreamBlock> {
        val blocks = mutableListOf<StreamBlock>()
        var searchFrom = 0
        while (searchFrom < bytes.size) {
            val streamPos = indexOfBytes(bytes, STREAM_KEYWORD, searchFrom)
            if (streamPos < 0) break

            // Ensure "stream" is a standalone token (not part of "endstream" or another word).
            val prevOk = streamPos == 0 || isPdfDelimiterOrWhitespace(bytes[streamPos - 1])
            val afterStream = streamPos + STREAM_KEYWORD.size
            val nextByte = bytes.getOrNull(afterStream)?.toInt()?.and(0xFF)
            val eolValid = nextByte == '\n'.code || nextByte == '\r'.code
            if (!prevOk || !eolValid) {
                searchFrom = afterStream
                continue
            }

            var dataStart = afterStream
            if (nextByte == '\r'.code && bytes.getOrNull(dataStart + 1)?.toInt()?.and(0xFF) == '\n'.code) {
                dataStart += 2
            } else {
                dataStart += 1
            }

            val endStreamPos = indexOfBytes(bytes, ENDSTREAM_KEYWORD, dataStart)
            if (endStreamPos < 0) break

            var dataEnd = endStreamPos
            if (dataEnd > dataStart && bytes[dataEnd - 1].toInt().and(0xFF) == '\n'.code) {
                dataEnd--
            }
            if (dataEnd > dataStart && bytes[dataEnd - 1].toInt().and(0xFF) == '\r'.code) {
                dataEnd--
            }

            val dictStart = maxOf(0, streamPos - 512)
            val dictSnippet = bytes.copyOfRange(dictStart, streamPos).toString(Charsets.ISO_8859_1)
            val isFlate = dictSnippet.contains("FlateDecode", ignoreCase = true)

            blocks.add(
                StreamBlock(
                    isFlateDecode = isFlate,
                    rawData = bytes.copyOfRange(dataStart, maxOf(dataStart, dataEnd)),
                ),
            )
            searchFrom = endStreamPos + ENDSTREAM_KEYWORD.size
        }
        return blocks
    }

    private fun inflateBytes(compressed: ByteArray): ByteArray? {
        if (compressed.isEmpty()) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val buffer = ByteArray(4096)
            val out = ByteArrayOutputStream()
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, count)
                }
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    internal fun extractTextOperators(content: String): String {
        val out = StringBuilder()
        var i = 0
        val len = content.length
        while (i < len) {
            when (content[i]) {
                '(' -> {
                    val (literal, nextIndex) = readPdfLiteralString(content, i)
                    val opIndex = skipWhitespace(content, nextIndex)
                    if (startsWithOperator(content, opIndex, "Tj") ||
                        startsWithOperator(content, opIndex, "'") ||
                        startsWithOperator(content, opIndex, "\"")
                    ) {
                        out.append(literal)
                        i = opIndex + if (content.startsWith("Tj", opIndex)) 2 else 1
                    } else {
                        i = nextIndex
                    }
                }

                '[' -> {
                    val (arrayText, nextIndex) = readPdfTextArray(content, i)
                    val opIndex = skipWhitespace(content, nextIndex)
                    if (startsWithOperator(content, opIndex, "TJ")) {
                        out.append(arrayText)
                        i = opIndex + 2
                    } else {
                        i = nextIndex
                    }
                }

                else -> {
                    // Preserve line breaks when PDF text positioning/end-text operators occur.
                    if (content[i] == 'T' || content[i] == 'E') {
                        val isLineBreakOp =
                            startsWithOperator(content, i, "T*") ||
                                startsWithOperator(content, i, "Td") ||
                                startsWithOperator(content, i, "TD") ||
                                startsWithOperator(content, i, "Tm") ||
                                startsWithOperator(content, i, "ET")
                        if (isLineBreakOp) {
                            if (out.isNotEmpty() && !out.endsWith('\n')) {
                                out.append('\n')
                            }
                            i += 2
                            continue
                        }
                    }
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun readPdfTextArray(content: String, startBracketIndex: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = startBracketIndex + 1
        val len = content.length
        val numberBuf = StringBuilder()

        while (i < len) {
            val ch = content[i]
            when {
                ch == ']' -> return sb.toString() to (i + 1)
                ch == '(' -> {
                    val adjustment = numberBuf.toString().trim().toDoubleOrNull()
                    numberBuf.clear()
                    if (adjustment != null && adjustment <= -100.0 && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                        sb.append(' ')
                    }
                    val (literal, nextIndex) = readPdfLiteralString(content, i)
                    sb.append(literal)
                    i = nextIndex
                }
                ch.isDigit() || ch == '-' || ch == '.' -> {
                    numberBuf.append(ch)
                    i++
                }
                else -> {
                    if (!ch.isWhitespace()) {
                        numberBuf.clear()
                    }
                    i++
                }
            }
        }
        return sb.toString() to i
    }

    private fun readPdfLiteralString(content: String, startParenIndex: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = startParenIndex + 1
        val len = content.length
        var depth = 1

        while (i < len && depth > 0) {
            val ch = content[i]
            when (ch) {
                '\\' -> {
                    if (i + 1 >= len) {
                        i++
                        break
                    }
                    when (val esc = content[i + 1]) {
                        'n' -> {
                            sb.append('\n')
                            i += 2
                        }
                        'r' -> {
                            sb.append('\r')
                            i += 2
                        }
                        't' -> {
                            sb.append('\t')
                            i += 2
                        }
                        'b' -> {
                            sb.append('\b')
                            i += 2
                        }
                        'f' -> {
                            sb.append('\u000C')
                            i += 2
                        }
                        '(', ')', '\\' -> {
                            sb.append(esc)
                            i += 2
                        }
                        '\r' -> {
                            i += if (i + 2 < len && content[i + 2] == '\n') 3 else 2
                        }
                        '\n' -> {
                            i += 2
                        }
                        in '0'..'7' -> {
                            var octEnd = i + 2
                            while (octEnd < len && octEnd < i + 4 && content[octEnd] in '0'..'7') {
                                octEnd++
                            }
                            val code = content.substring(i + 1, octEnd).toIntOrNull(8)
                            if (code != null) {
                                sb.append(code.toChar())
                            }
                            i = octEnd
                        }
                        else -> {
                            sb.append(esc)
                            i += 2
                        }
                    }
                }
                '(' -> {
                    depth++
                    sb.append('(')
                    i++
                }
                ')' -> {
                    depth--
                    if (depth > 0) {
                        sb.append(')')
                    }
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString() to i
    }

    private fun skipWhitespace(content: String, startIndex: Int): Int {
        var i = startIndex
        while (i < content.length && content[i].isWhitespace()) {
            i++
        }
        return i
    }

    private fun startsWithOperator(content: String, index: Int, op: String): Boolean {
        if (index < 0 || index + op.length > content.length) return false
        if (!content.startsWith(op, index)) return false
        val beforeOk = index == 0 || isPdfDelimiterOrWhitespace(content[index - 1].code.toByte()) || content[index - 1] == ')' || content[index - 1] == ']'
        val afterIdx = index + op.length
        val afterOk = afterIdx == content.length || isPdfDelimiterOrWhitespace(content[afterIdx].code.toByte())
        return beforeOk && afterOk
    }

    private fun isPdfDelimiterOrWhitespace(b: Byte): Boolean {
        val c = b.toInt().and(0xFF)
        return c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0 ||
            c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code ||
            c == '['.code || c == ']'.code || c == '{'.code || c == '}'.code ||
            c == '/'.code || c == '%'.code
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        if (needle.isEmpty()) return fromIndex
        val limit = haystack.size - needle.size
        for (i in maxOf(0, fromIndex)..limit) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
        }
        return -1
    }
}
