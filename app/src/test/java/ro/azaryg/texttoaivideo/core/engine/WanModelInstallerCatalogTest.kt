package ro.azaryg.texttoaivideo.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WanModelInstallerCatalogTest {
    @Test
    fun catalogContainsExactlyTheThreeWan21T2vComponents() {
        assertEquals(
            setOf(
                "Wan2.1-T2V-1.3B-calibrated-Q4_K_S.gguf",
                "umt5-xxl-encoder-Q4_K_M.gguf",
                "wan_2.1_vae.safetensors"
            ),
            WanModelInstaller.catalog.map { it.fileName }.toSet()
        )
    }

    @Test
    fun catalogUsesOfficialHuggingFaceRepositoriesAndShaManifests() {
        WanModelInstaller.catalog.forEach { component ->
            assertTrue(component.downloadUrl.startsWith("https://huggingface.co/"))
            assertTrue(component.checksumUrl.endsWith("/SHA256SUMS"))
            assertTrue(component.repository.startsWith("off-grid-ai/"))
            assertTrue(component.revision == "main" || component.revision.matches(Regex("[a-fA-F0-9]{40}")))
            assertTrue(component.downloadUrl.contains("/resolve/${component.revision}/"))
        }
    }

    @Test
    fun q4PackSizeMatchesPublishedDecimalDownloadSize() {
        assertEquals(4_725_000_000L, WanModelInstaller.catalog.sumOf { it.sizeBytes })
    }
}
