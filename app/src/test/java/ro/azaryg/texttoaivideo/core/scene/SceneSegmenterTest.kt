package ro.azaryg.texttoaivideo.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneSegmenterTest {
    @Test fun emptyInputReturnsNoScenes() {
        assertTrue(SceneSegmenter().segment("   ").isEmpty())
    }

    @Test fun preservesExactSourceTextAndOffsets() {
        val input = "Prima propoziție. A doua propoziție!"
        val scenes = SceneSegmenter(280).segment(input)
        assertEquals(input, scenes.joinToString("") { it.sourceText })
        scenes.forEach { scene -> assertEquals(scene.sourceText, input.substring(scene.startOffset, scene.endOffsetExclusive)) }
    }

    @Test fun preservesWhitespaceAndNewlinesAcrossSceneBoundaries() {
        val input = "Paragraf unu.\n\nParagraf doi!  Final."
        val scenes = SceneSegmenter(40).segment(input)
        assertEquals(input, scenes.joinToString("") { it.sourceText })
        scenes.forEach { scene -> assertEquals(scene.sourceText, input.substring(scene.startOffset, scene.endOffsetExclusive)) }
    }

    @Test fun splitsLongTextIntoMultipleScenes() {
        val input = (1..12).joinToString(" ") { "Aceasta este propoziția numărul $it." }
        val scenes = SceneSegmenter(80).segment(input)
        assertTrue(scenes.size > 1)
        assertEquals(input, scenes.joinToString("") { it.sourceText })
    }
}
