pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror reduces transient 429 failures from repo.maven.apache.org.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Keep Maven Central as fallback if the mirror is temporarily unavailable.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}
rootProject.name = "TextToAIVideoAndroid"
include(":app")
