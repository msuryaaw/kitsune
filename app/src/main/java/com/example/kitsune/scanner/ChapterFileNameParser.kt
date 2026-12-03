package com.example.kitsune.scanner

/**
 * Result of parsing a chapter file name (e.g. "Chapter 1.cbz", "One Piece 001.cbz", "The Beginning.cbz").
 */
sealed class ChapterParseResult {
    /**
     * Successfully recognized a valid `.cbz` chapter file.
     *
     * @param fileName The original file name (e.g. "One Piece 001.cbz").
     * @param displayName The chapter title derived directly from [fileName] without `.cbz`.
     * @param chapterNumber Optional numeric hint extracted from [displayName] for legacy fallback, or 0 if none.
     */
    data class Valid(
        val fileName: String,
        val chapterNumber: Int,
        val displayName: String = fileName.dropLast(4)
    ) : ChapterParseResult()

    /**
     * File name is empty, blank, or not a `.cbz` archive.
     */
    data class Invalid(
        val fileName: String,
        val reason: String
    ) : ChapterParseResult()
}

/**
 * Pure parser for chapter CBZ file names.
 * Accepts any non-empty base file name ending in `.cbz` (case-insensitive) without requiring
 * a `Chapter` prefix or numeric suffix.
 */
object ChapterFileNameParser {

    private val NUMBER_HINT_REGEX = Regex("""(\d+)""")

    /**
     * Parses the given [fileName].
     * Returns [ChapterParseResult.Valid] for any non-blank `.cbz` file with a non-empty base name,
     * preserving the original base name as [ChapterParseResult.Valid.displayName].
     */
    fun parse(fileName: String?): ChapterParseResult {
        if (fileName.isNullOrBlank()) {
            return ChapterParseResult.Invalid(fileName.orEmpty(), "File name is empty or blank")
        }

        val trimmed = fileName.trim()
        if (!trimmed.endsWith(".cbz", ignoreCase = true)) {
            return ChapterParseResult.Invalid(
                fileName,
                "File does not have a .cbz extension"
            )
        }

        val baseName = trimmed.substring(0, trimmed.length - 4)
        if (baseName.isBlank()) {
            return ChapterParseResult.Invalid(
                fileName,
                "Chapter file name cannot be empty before .cbz"
            )
        }

        // Optional numeric hint for legacy compatibility (not required for validity or primary sort)
        val numberHint = NUMBER_HINT_REGEX.findAll(baseName)
            .lastOrNull()
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?: 0

        return ChapterParseResult.Valid(
            fileName = fileName,
            chapterNumber = numberHint,
            displayName = baseName
        )
    }

    /**
     * Convenience method returning whether [fileName] is a valid chapter file name.
     */
    fun isValidChapterFileName(fileName: String?): Boolean {
        return parse(fileName) is ChapterParseResult.Valid
    }
}

