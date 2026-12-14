package com.example.domain

enum class AppCaseMode(
    val id: String,
    val displayName: String,
    val defaultUrl: String
) {
    MYCODE_G7F(
        id = "mycode_g7f",
        displayName = "MyCodeG7f",
        defaultUrl = "https://shop2game.com"
    ),
    GARENA_CODE(
        id = "garena_code",
        displayName = "garenaCode",
        defaultUrl = "https://reward.ff.garena.com"
    ),
    BOTH(
        id = "both",
        displayName = "Both",
        defaultUrl = "https://shop2game.com"
    );

    companion object {
        fun fromId(id: String?): AppCaseMode {
            return entries.firstOrNull { it.id == id } ?: MYCODE_G7F
        }
    }
}

enum class SourceApp(
    val displayName: String,
    val packages: Set<String>
) {
    WHATSAPP(
        displayName = "WhatsApp",
        packages = setOf("com.whatsapp", "com.whatsapp.w4b")
    ),
    INSTAGRAM(
        displayName = "Instagram",
        packages = setOf("com.instagram.android")
    ),
    OCR(
        displayName = "Screen OCR",
        packages = emptySet()
    ),
    TEAM_CODE(
        displayName = "TeamCode",
        packages = emptySet()
    );

    companion object {
        fun fromPackageName(packageName: String): SourceApp? {
            return entries.firstOrNull { packageName in it.packages }
        }
    }
}

object CodeExtractor {
    private val linePrefixRegex = Regex("^(\\d{1,3})\\s*([.\\-)])\\s*(.+)$")
    private val tokenPrefixRegex = Regex("^(\\d{1,3})([.\\-)])(.+)$")
    private val segmentLabelPrefixRegex = Regex("^\\s*\\d{1,3}\\s*[:.\\-)]\\s*(.+)$")
    private val standaloneLabelPrefixRegex = Regex("^\\s*\\d{1,3}\\s*[:.\\-)]\\s*$")
    private val timestampOnlyRegex = Regex("^\\d{1,2}:\\d{2}(?:\\s?[APap][Mm])?$")
    private val timestampInlineRegex = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[APap][Mm])?\\b")
    private val dateInlineRegex = Regex("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b")
    private val urlRegex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val proseWordRegex = Regex("\\b[A-Za-z]*[a-z][A-Za-z]*\\b")
    private val whitespaceRegex = Regex("\\s+")
    private val numericSeparatorBreakRegex = Regex("[A-Za-z\\p{L}]+")
    private val suspectLabelDigitWhitespaceRegex =
        Regex("^(?:[A-Z]{3,}\\s+\\d{5,}|\\d{5,}\\s+[A-Z]{3,})$")
    private val pureUpperWordPrefixWithSpaceDigitsRegex =
        Regex("(?:^|\\s)[A-Z]{3,}\\s+\\d{5,}(?:\\s|$)")

    // Matches 7-digit spans possibly separated by dots/spaces/dashes in the middle (e.g. "123........4567" or "1.2.3.4.5.6.7")
    private val teamCodeCandidateRegex = Regex("(?<!\\d)(?:\\d[\\.\\-\\s]{0,12}){6}\\d(?!\\d)")

    fun extractCodes(
        text: CharSequence?,
        mode: AppCaseMode = AppCaseMode.GARENA_CODE
    ): List<String> {
        return when (mode) {
            AppCaseMode.MYCODE_G7F -> extractNumericCodes(text)
            AppCaseMode.GARENA_CODE -> extractGarenaCodes(text)
            AppCaseMode.BOTH -> {
                val combined = LinkedHashSet<String>()
                combined.addAll(extractNumericCodes(text))
                combined.addAll(extractGarenaCodes(text))
                combined.toList()
            }
        }
    }

    /**
     * Strict OCR extractor that operates on individual ML Kit text lines within a single
     * cohesive text block. Avoids stitching unrelated blocks across the screen together.
     */
    fun extractCodesFromOcrBlocks(
        blockLinesList: List<List<String>>,
        mode: AppCaseMode
    ): List<String> {
        if (blockLinesList.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()

        for (rawBlockLines in blockLinesList) {
            val cleanLines = rawBlockLines
                .map { stripTimestampsAndUrls(it.trim()) }
                .filter { it.isNotBlank() }
            if (cleanLines.isEmpty()) continue

            // Pass 1: Extract complete codes per individual OCR line
            val unmatchedShortChunks = ArrayList<String>(4)
            for (line in cleanLines) {
                val lineHits = extractCodes(line, mode)
                if (lineHits.isNotEmpty()) {
                    found.addAll(lineHits)
                    unmatchedShortChunks.clear()
                } else if (isPlausibleOcrSplitChunk(line)) {
                    unmatchedShortChunks.add(line)
                    if (unmatchedShortChunks.size in 2..4) {
                        val joinedHits = extractCodes(unmatchedShortChunks.joinToString("\n"), mode)
                        if (joinedHits.isNotEmpty()) {
                            found.addAll(joinedHits)
                            unmatchedShortChunks.clear()
                        }
                    } else if (unmatchedShortChunks.size > 4) {
                        unmatchedShortChunks.removeAt(0)
                    }
                } else {
                    unmatchedShortChunks.clear()
                }
            }
        }
        return found.toList()
    }

    /**
     * Strict OCR TeamCode extractor operating per ML Kit line/block (including middle dot stripping
     * such as `123........4567`) without cross-screen numeric hallucination.
     */
    fun extractTeamCodesFromOcrBlocks(blockLinesList: List<List<String>>): List<String> {
        if (blockLinesList.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (rawBlockLines in blockLinesList) {
            for (rawLine in rawBlockLines) {
                val cleaned = stripTimestampsAndUrls(rawLine.trim())
                if (cleaned.isBlank()) continue
                found.addAll(extractTeamCodes(cleaned))
            }
            if (rawBlockLines.size in 2..3) {
                val combinedSameBlock = rawBlockLines.joinToString(" ") { stripTimestampsAndUrls(it.trim()) }
                if (combinedSameBlock.length <= 28) {
                    found.addAll(extractTeamCodes(combinedSameBlock))
                }
            }
        }
        return found.toList()
    }

    private fun stripTimestampsAndUrls(line: String): String {
        if (line.isEmpty()) return ""
        var s = urlRegex.replace(line, " ")
        s = timestampInlineRegex.replace(s, " ")
        s = dateInlineRegex.replace(s, " ")
        return s.trim()
    }

    private fun isPlausibleOcrSplitChunk(line: String): Boolean {
        if (line.length > 22) return false
        var digitOrUpper = 0
        var lowerWords = 0
        for (i in 0 until line.length) {
            val ch = line[i]
            if (ch in '0'..'9' || ch in 'A'..'Z') digitOrUpper++
            if (ch in 'a'..'z') lowerWords++
        }
        return digitOrUpper in 2..10 && lowerWords <= 8
    }

    fun classifyCodeTargetMode(code: String): AppCaseMode? {
        return when {
            isValidNumericCode(code) -> AppCaseMode.MYCODE_G7F
            isValidGarenaCode(code) -> AppCaseMode.GARENA_CODE
            else -> null
        }
    }

    /**
     * Independent TeamCode mode:
     * Extracts 7-digit numeric team codes. If dots (`.`, e.g. up to 8 dots in the middle like `123........4567`)
     * or light separators appear between digits, strips them to recover the clean 7-digit code.
     */
    fun extractTeamCodes(text: CharSequence?): List<String> {
        if (text.isNullOrBlank() || text.length < 7) return emptyList()

        var digitTotal = 0
        for (i in 0 until text.length) {
            if (text[i] in '0'..'9') {
                digitTotal++
                if (digitTotal >= 7) break
            }
        }
        if (digitTotal < 7) return emptyList()

        val found = LinkedHashSet<String>()
        val lines = text.toString().lines()
        for (rawLine in lines) {
            val cleanedLine = stripTimestampsAndUrls(rawLine.trim())
            if (cleanedLine.isEmpty() || timestampOnlyRegex.matches(cleanedLine)) continue

            for (match in teamCodeCandidateRegex.findAll(cleanedLine)) {
                val digits = digitsOnly(match.value)
                if (digits.length == 7) {
                    found.add(digits)
                }
            }
        }
        return found.toList()
    }

    fun isValidTeamCode(code: String): Boolean {
        if (code.length != 7) return false
        for (i in 0 until code.length) {
            if (code[i] !in '0'..'9') return false
        }
        return true
    }

    /**
     * MyCodeG7f mode:
     * Extracts and cleans 15-16 digit numeric codes, stripping letters, emojis, dots, dashes,
     * and numbering prefixes like 1. / 5- while merging multiline chunks into a single code
     * and keeping separate codes distinct.
     */
    fun extractNumericCodes(text: CharSequence?): List<String> {
        if (text.isNullOrBlank() || text.length < 15) return emptyList()

        var digitTotal = 0
        for (i in 0 until text.length) {
            if (text[i] in '0'..'9') {
                digitTotal++
                if (digitTotal >= 15) break
            }
        }
        if (digitTotal < 15) return emptyList()

        val found = LinkedHashSet<String>()
        val multilineBuffer = StringBuilder(20)

        fun flushMultilineIfValid() {
            if (multilineBuffer.length in 15..16) {
                found.add(multilineBuffer.toString())
            }
            multilineBuffer.clear()
        }

        val lines = text.toString().lines()
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                flushMultilineIfValid()
                continue
            }

            val lineWithoutUrls = stripTimestampsAndUrls(trimmed)
            if (lineWithoutUrls.isEmpty() || timestampOnlyRegex.matches(lineWithoutUrls)) {
                flushMultilineIfValid()
                continue
            }

            val completeOnLine = extractNumericCodesFromLine(lineWithoutUrls)
            if (completeOnLine.isNotEmpty()) {
                flushMultilineIfValid()
                found.addAll(completeOnLine)
                continue
            }

            val strippedLine = stripNumericLinePrefixIfApplicable(lineWithoutUrls)
            val lineDigits = digitsOnly(strippedLine)
            if (lineDigits.isEmpty()) {
                flushMultilineIfValid()
                continue
            }

            if (lineDigits.length > 16) {
                flushMultilineIfValid()
                continue
            }

            multilineBuffer.append(lineDigits)
            if (multilineBuffer.length in 15..16) {
                flushMultilineIfValid()
            } else if (multilineBuffer.length > 16) {
                multilineBuffer.clear()
                multilineBuffer.append(lineDigits)
            }
        }

        flushMultilineIfValid()
        return found.toList()
    }

    private fun extractNumericCodesFromLine(rawLine: String): List<String> {
        val results = LinkedHashSet<String>()
        val lineNoPrefix = stripNumericLinePrefixIfApplicable(rawLine)

        val collapsedAll = digitsOnly(lineNoPrefix)
        val hasMultipleLongProseWords = proseWordRegex.findAll(lineNoPrefix)
            .count { it.value.length >= 4 } >= 2

        if (!hasMultipleLongProseWords && isValidNumericCode(collapsedAll)) {
            results.add(collapsedAll)
            return results.toList()
        }

        val tokens = lineNoPrefix.split(whitespaceRegex)
        for (token in tokens) {
            if (token.isBlank()) continue
            val stripped = stripNumericTokenPrefixIfApplicable(token)
            val d = digitsOnly(stripped)
            if (isValidNumericCode(d)) {
                results.add(d)
            }
        }

        val segments = numericSeparatorBreakRegex.split(lineNoPrefix)
        for (seg in segments) {
            val cleanedSeg = digitsOnly(stripNumericLabelPrefix(seg))
            if (isValidNumericCode(cleanedSeg)) {
                results.add(cleanedSeg)
            }
        }

        return results.toList()
    }

    private fun stripNumericLinePrefixIfApplicable(line: String): String {
        val match = linePrefixRegex.matchEntire(line) ?: return line
        val sep = match.groupValues[2]
        val rest = match.groupValues[3]
        val restDigits = digitsOnly(rest)
        val fullDigits = digitsOnly(line)

        if (isValidNumericCode(restDigits)) return rest
        if ((sep == "." || sep == ")") && restDigits.isNotEmpty() && fullDigits.length !in 15..16) {
            return rest
        }
        if (sep == "-" && line.substring(match.groupValues[1].length + 1).startsWith(" ") &&
            restDigits.isNotEmpty() && fullDigits.length !in 15..16
        ) {
            return rest
        }
        return line
    }

    private fun stripNumericTokenPrefixIfApplicable(token: String): String {
        val match = tokenPrefixRegex.matchEntire(token) ?: return token
        val rest = match.groupValues[3]
        return if (isValidNumericCode(digitsOnly(rest))) rest else token
    }

    private fun stripNumericLabelPrefix(segment: String): String {
        val trimmed = segment.trim()
        if (trimmed.isEmpty() || standaloneLabelPrefixRegex.matches(trimmed)) return ""
        val rawDigits = digitsOnly(trimmed)
        if (isValidNumericCode(rawDigits)) return rawDigits
        val match = segmentLabelPrefixRegex.matchEntire(trimmed)
        if (match != null) {
            val restDigits = digitsOnly(match.groupValues[1])
            if (restDigits.isNotEmpty()) return restDigits
        }
        return rawDigits
    }

    private fun digitsOnly(input: CharSequence): String {
        val sb = StringBuilder(input.length)
        for (i in 0 until input.length) {
            val ch = input[i]
            if (ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    fun isValidNumericCode(code: String): Boolean {
        if (code.length !in 15..16) return false
        for (i in 0 until code.length) {
            if (code[i] !in '0'..'9') return false
        }
        return true
    }

    fun extractGarenaCodes(text: CharSequence?): List<String> {
        if (text.isNullOrBlank() || text.length < 12) return emptyList()

        var upperCount = 0
        var digitCount = 0
        for (i in 0 until text.length) {
            val ch = text[i]
            if (ch in 'A'..'Z') {
                upperCount++
            } else if (ch in '0'..'9') {
                digitCount++
            }
        }
        if (upperCount == 0 || digitCount == 0 || upperCount + digitCount < 12) {
            return emptyList()
        }

        val found = LinkedHashSet<String>()
        val multilineBuffer = StringBuilder(16)

        fun flushMultilineIfValid() {
            if (multilineBuffer.length == 12) {
                val candidate = multilineBuffer.toString()
                if (isValidGarenaCode(candidate)) {
                    found.add(candidate)
                }
            }
            multilineBuffer.clear()
        }

        val lines = text.toString().lines()
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                flushMultilineIfValid()
                continue
            }

            val lineWithoutUrls = stripTimestampsAndUrls(trimmed)
            if (lineWithoutUrls.isEmpty() || timestampOnlyRegex.matches(lineWithoutUrls)) {
                flushMultilineIfValid()
                continue
            }

            val lineCompleteCodes = extractCompleteGarenaCodesFromLine(lineWithoutUrls)
            if (lineCompleteCodes.isNotEmpty()) {
                flushMultilineIfValid()
                found.addAll(lineCompleteCodes)
                continue
            }

            val lineNoPrefix = stripLinePrefixIfApplicable(lineWithoutUrls)
            val segments = proseWordRegex.split(lineNoPrefix)
            val lineChunks = ArrayList<String>(2)
            for (seg in segments) {
                val cleanedSeg = cleanGarenaSegment(seg)
                if (cleanedSeg.isNotEmpty()) {
                    lineChunks.add(cleanedSeg)
                }
            }

            if (lineChunks.isEmpty()) {
                flushMultilineIfValid()
                continue
            }

            val combinedLineChunk = lineChunks.joinToString("")
            if (combinedLineChunk.length > 12) {
                flushMultilineIfValid()
                continue
            }

            multilineBuffer.append(combinedLineChunk)
            if (multilineBuffer.length == 12) {
                flushMultilineIfValid()
            } else if (multilineBuffer.length > 12) {
                multilineBuffer.clear()
                multilineBuffer.append(combinedLineChunk)
            }
        }

        flushMultilineIfValid()
        return found.toList()
    }

    private fun extractCompleteGarenaCodesFromLine(line: String): List<String> {
        val results = LinkedHashSet<String>()
        val lineWithoutPrefix = stripLinePrefixIfApplicable(line)

        val tokens = lineWithoutPrefix.split(whitespaceRegex)
        for (token in tokens) {
            if (token.isBlank()) continue
            val stripped = stripTokenPrefixIfApplicable(token)
            val cleaned = upperAlnumOnly(stripped)
            if (isValidGarenaCode(cleaned)) {
                results.add(cleaned)
            }
        }

        val segments = proseWordRegex.split(lineWithoutPrefix)
        for (seg in segments) {
            val trimmedSeg = seg.trim()
            if (suspectLabelDigitWhitespaceRegex.matches(trimmedSeg) ||
                pureUpperWordPrefixWithSpaceDigitsRegex.containsMatchIn(trimmedSeg)
            ) {
                continue
            }
            val cleaned = cleanGarenaSegment(trimmedSeg)
            if (isValidGarenaCode(cleaned)) {
                results.add(cleaned)
            }
        }

        return results.toList()
    }

    private fun cleanGarenaSegment(segment: String): String {
        val trimmed = segment.trim()
        if (trimmed.isEmpty() || standaloneLabelPrefixRegex.matches(trimmed)) return ""
        if (suspectLabelDigitWhitespaceRegex.matches(trimmed)) return ""
        val rawAlnum = upperAlnumOnly(trimmed)
        if (rawAlnum.length == 12 && isValidGarenaCode(rawAlnum)) {
            return rawAlnum
        }
        val match = segmentLabelPrefixRegex.matchEntire(trimmed)
        if (match != null) {
            val restAlnum = upperAlnumOnly(match.groupValues[1])
            if (restAlnum.isNotEmpty()) {
                return restAlnum
            }
        }
        return rawAlnum
    }

    private fun stripLinePrefixIfApplicable(line: String): String {
        val match = linePrefixRegex.matchEntire(line) ?: return line
        val sep = match.groupValues[2]
        val rest = match.groupValues[3]
        val restCleaned = upperAlnumOnly(rest)
        val fullCleaned = upperAlnumOnly(line)

        if (isValidGarenaCode(restCleaned)) {
            return rest
        }
        if ((sep == "." || sep == ")") && restCleaned.isNotEmpty() && fullCleaned.length != 12) {
            return rest
        }
        if (sep == "-" && line.substring(match.groupValues[1].length + 1).startsWith(" ") &&
            restCleaned.isNotEmpty() && fullCleaned.length != 12
        ) {
            return rest
        }
        return line
    }

    private fun stripTokenPrefixIfApplicable(token: String): String {
        val match = tokenPrefixRegex.matchEntire(token) ?: return token
        val rest = match.groupValues[3]
        val restCleaned = upperAlnumOnly(rest)
        return if (isValidGarenaCode(restCleaned)) rest else token
    }

    private fun upperAlnumOnly(input: CharSequence): String {
        val sb = StringBuilder(input.length)
        for (i in 0 until input.length) {
            val ch = input[i]
            if (ch in 'A'..'Z' || ch in '0'..'9') {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun isValidGarenaCode(code: String): Boolean {
        if (code.length != 12) return false
        var hasUpper = false
        var hasDigit = false
        for (i in 0 until code.length) {
            val ch = code[i]
            when (ch) {
                in 'A'..'Z' -> hasUpper = true
                in '0'..'9' -> hasDigit = true
                else -> return false
            }
        }
        return hasUpper && hasDigit
    }

    fun formatForDisplay(code: String): String {
        return code.chunked(4).joinToString(" ")
    }
}
