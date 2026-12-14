pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "AlwaysMu"
include(":app")
// Piano N° 65: generatore del Baseline Profile e Macrobenchmark dell'avvio (solo con un telefono).
include(":baselineprofile")
