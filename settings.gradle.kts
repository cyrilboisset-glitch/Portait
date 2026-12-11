// Dépôts : Google est restreint aux groupes Android/AndroidX pour que les
// dépendances « génériques » (JUnit, Kotlin…) ne dépendent que de Maven Central.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "PostFocus"

// :core = algorithmes purs (flou, profondeur, empilement…) testables sur JVM, sans SDK Android.
include(":core")

// Option pratique : « ./gradlew -PcoreOnly :core:test » lance les tests JVM sans SDK Android installé.
if (!providers.gradleProperty("coreOnly").isPresent) {
    include(":app")
}
