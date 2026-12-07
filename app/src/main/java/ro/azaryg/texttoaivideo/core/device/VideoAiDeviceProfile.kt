package ro.azaryg.texttoaivideo.core.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VideoAiDeviceProfile(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val appMemoryClassMb: Int,
    val appMaxHeapMb: Long,
    val internalStorageAvailableMb: Long,
    val cpuCores: Int,
    val abi: String,
    val glRenderer: String,
    val glVersion: String,
    val vulkanVersion: String,
    val vulkanLevel: String,
    val nativeVulkan: NativeVulkanInfo
) {
    companion object {
        suspend fun inspect(context: Context): VideoAiDeviceProfile = withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
            val packageManager = appContext.packageManager
            val features = packageManager.systemAvailableFeatures.orEmpty()

            fun featureVersion(name: String): Int? =
                features.firstOrNull { it.name == name }?.version

            val encodedVulkan = featureVersion(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
            val vulkanVersion = encodedVulkan?.let { encoded ->
                val major = (encoded shr 22) and 0x7f
                val minor = (encoded shr 12) and 0x3ff
                val patch = encoded and 0xfff
                "$major.$minor.$patch"
            } ?: "Nedisponibil"

            val renderer = readGlInfo()
            VideoAiDeviceProfile(
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                androidVersion = Build.VERSION.RELEASE.orEmpty(),
                totalRamMb = memory.totalMem / (1024L * 1024L),
                availableRamMb = memory.availMem / (1024L * 1024L),
                appMemoryClassMb = activityManager.memoryClass,
                appMaxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L),
                internalStorageAvailableMb = appContext.filesDir.usableSpace / (1024L * 1024L),
                cpuCores = Runtime.getRuntime().availableProcessors(),
                abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "necunoscut",
                glRenderer = renderer.first,
                glVersion = renderer.second,
                vulkanVersion = vulkanVersion,
                vulkanLevel = featureVersion(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)?.toString()
                    ?: "Nedisponibil",
                nativeVulkan = NativeVulkanProbe.run(appContext)
            )
        }

        private fun readGlInfo(): Pair<String, String> {
            var display = EGL14.EGL_NO_DISPLAY
            var surface = EGL14.EGL_NO_SURFACE
            var eglContext = EGL14.EGL_NO_CONTEXT
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display == EGL14.EGL_NO_DISPLAY) return "Indisponibil" to "Indisponibil"
                val versions = IntArray(2)
                if (!EGL14.eglInitialize(display, versions, 0, versions, 1)) {
                    return "Indisponibil" to "Indisponibil"
                }

                val configAttributes = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                if (!EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, count, 0) || count[0] == 0) {
                    return "Indisponibil" to "Indisponibil"
                }
                val config = configs[0] ?: return "Indisponibil" to "Indisponibil"
                eglContext = EGL14.eglCreateContext(
                    display, config, EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
                )
                if (eglContext == EGL14.EGL_NO_CONTEXT) return "Indisponibil" to "Indisponibil"
                surface = EGL14.eglCreatePbufferSurface(
                    display, config,
                    intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
                )
                if (surface == EGL14.EGL_NO_SURFACE ||
                    !EGL14.eglMakeCurrent(display, surface, surface, eglContext)
                ) return "Indisponibil" to "Indisponibil"

                val glRenderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Necunoscut"
                val glVersion = GLES20.glGetString(GLES20.GL_VERSION) ?: "Necunoscut"
                return glRenderer to glVersion
            } catch (_: Exception) {
                return "Indisponibil" to "Indisponibil"
            } finally {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
                    EGL14.eglMakeCurrent(
                        display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                    )
                    EGL14.eglTerminate(display)
                }
            }
        }
    }
}
