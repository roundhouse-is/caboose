pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // sherpa-onnx is published on its release page only. Its checksum is in gradle/verification-metadata.xml.
        ivy {
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("com.k2fsa") }
        }
        // Tesseract for Android is published on JitPack only, and its language files on GitHub. Their checksums are in the same file.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("cz.adaptech.tesseract4android") }
        }
        ivy {
            url = uri("https://github.com/tesseract-ocr/tessdata_fast/raw")
            patternLayout { artifact("[revision]/[artifact].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("org.tesseract-ocr") }
        }
    }
}
rootProject.name = "caboose"
include(":app")
