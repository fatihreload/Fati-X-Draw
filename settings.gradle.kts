pluginManagement {
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}
rootProject.name = "FatiXDraw"
include(":app")
include(":brush-engine")
include(":layer-engine")
include(":color-studio")
include(":animation-studio")
include(":export-engine")
include(":three-d-engine")
include(":drawing-engine")
