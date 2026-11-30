pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // NewPipeExtractor (personal-build previews) is published only on JitPack; nothing else may come from there.
        exclusiveContent { forRepository { maven("https://jitpack.io") }; filter { includeGroup("com.github.TeamNewPipe") } }
    }
}
rootProject.name = "MusicPlayerAndroid"
include(":usb-core", ":app", ":player-core", ":player-data")
include(":player", ":baselineprofile")
