pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "LumenPlay"
include(":app")
include(":core")
include(":player")

// The app in parts, each on those above it (see "Modules" in CLAUDE.md)
include(":data")
include(":ui")
include(":music")
include(":titles")
include(":settings")
include(":video")
include(":phone")
