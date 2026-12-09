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
        google()
        mavenCentral()
    }
}

rootProject.name = "Moneflect"
include(":app")
include(":part2:contracts")
include(
    ":part2:reconciliation",
    ":part2:connectors",
    ":part2:local-ai",
)
include(":core:backup-crypto")
include(":feature:backup-cloud")
include(":feature:ota-update")
include(":feature:settings-backup")
