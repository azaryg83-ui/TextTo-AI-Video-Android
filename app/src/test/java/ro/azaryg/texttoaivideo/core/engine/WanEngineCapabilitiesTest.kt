package ro.azaryg.texttoaivideo.core.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WanEngineCapabilitiesTest {
    @Test
    fun detectsMemoryOffloadOptionsWhenPresent() {
        val result = WanEngineRunner.parseCapabilities(
            "Options: --max-vram <N> --stream-layers --mmap --backend <spec> --params-backend <spec>"
        )
        assertTrue(result.maxVram)
        assertTrue(result.streamLayers)
        assertTrue(result.mmap)
        assertTrue(result.backendSelection)
    }

    @Test
    fun doesNotClaimUnsupportedMemoryOptions() {
        val result = WanEngineRunner.parseCapabilities("Usage: sd-cli --help")
        assertFalse(result.maxVram)
        assertFalse(result.streamLayers)
        assertFalse(result.mmap)
        assertFalse(result.backendSelection)
    }

    @Test
    fun recognizesNoMmapSwitchAsMmapCapability() {
        val result = WanEngineRunner.parseCapabilities("Options: --no-mmap")
        assertTrue(result.mmap)
    }
}
