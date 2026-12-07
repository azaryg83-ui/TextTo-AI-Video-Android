package ro.azaryg.texttoaivideo.core.scene

/** Deterministic first-stage segmenter. It preserves exact source substrings; it is not an AI model. */
class SceneSegmenter(private val maxCharsPerScene: Int = 280) {
    init { require(maxCharsPerScene >= 40) }

    fun segment(text: String): List<Scene> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<Scene>()
        val sentenceSpans = sentenceSpans(text)
        var groupStart: Int? = null
        var groupEnd = 0

        fun flush() {
            val start = groupStart ?: return
            // Keep every character (including separators) in a contiguous source range.
            // UI may trim for display, but the stored source passage remains byte-for-byte faithful.
            result += Scene(result.size + 1, text.substring(start, groupEnd), start, groupEnd)
            groupStart = null
        }

        for ((start, end) in sentenceSpans) {
            val sentence = text.substring(start, end)
            if (sentence.isBlank()) continue
            if (groupStart == null) {
                groupStart = start
                groupEnd = end
            } else if (end - groupStart!! <= maxCharsPerScene) {
                groupEnd = end
            } else {
                flush()
                groupStart = start
                groupEnd = end
            }
            if (groupEnd - groupStart!! >= maxCharsPerScene) flush()
        }
        flush()
        return result
    }

    private fun sentenceSpans(text: String): List<Pair<Int, Int>> {
        val spans = mutableListOf<Pair<Int, Int>>()
        var start = 0
        for (i in text.indices) {
            if (text[i] == '.' || text[i] == '!' || text[i] == '?' || text[i] == '\n') {
                var end = i + 1
                while (end < text.length && text[end].isWhitespace()) end++
                spans += start to end
                start = end
            }
        }
        if (start < text.length) spans += start to text.length
        return spans
    }
}
