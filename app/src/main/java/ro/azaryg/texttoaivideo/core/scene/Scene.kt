package ro.azaryg.texttoaivideo.core.scene

data class Scene(
    val index: Int,
    val sourceText: String,
    val startOffset: Int,
    val endOffsetExclusive: Int
)
