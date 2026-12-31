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

        // The One UI libraries (SESL androidx, SESL material, oneui-design) are published on GitHub Packages, which
        // refuses anonymous reads. The token needs read:packages only. Where it comes from, first hit wins:
        //   1. gpr.user / gpr.key in ~/.gradle/gradle.properties (never in this repo's gradle.properties)
        //   2. environment GPR_USER / GPR_KEY (CI: a personal token stored as a repo secret)
        //   3. environment GITHUB_ACTOR / GITHUB_TOKEN
        fun credential(property: String, env: String, fallbackEnv: String): Provider<String> =
            providers.gradleProperty(property)
                .orElse(providers.environmentVariable(env))
                .filter { it.isNotBlank() }
                .orElse(providers.environmentVariable(fallbackEnv))
        val packagesUser = credential("gpr.user", "GPR_USER", "GITHUB_ACTOR")
        val packagesKey = credential("gpr.key", "GPR_KEY", "GITHUB_TOKEN")

        // The One UI groups come only from these three repositories, and these repositories serve nothing else: Google Maven and
        // Maven Central are never asked for them (no wasted lookups, and no copy of these groups from elsewhere can win).
        exclusiveContent {
            forRepositories(
                *listOf("sesl-androidx", "sesl-material-components-android", "oneui-design").map { repo ->
                    maven {
                        name = repo
                        url = uri("https://maven.pkg.github.com/tribalfs/$repo")
                        credentials {
                            username = packagesUser.orNull
                            password = packagesKey.orNull
                        }
                    }
                }.toTypedArray()
            )
            filter {
                includeGroupByRegex("sesl\\..*")
                includeGroupByRegex("io\\.github\\.tribalfs.*")
            }
        }

        // JitPack builds GitHub repositories on demand, so it is asked only for the groups named here (the YouTube clients the app
        // will need) and never for anything else.
        exclusiveContent {
            forRepository {
                maven {
                    name = "JitPack"
                    url = uri("https://jitpack.io")
                }
            }
            filter {
                includeGroup("com.github.MetrolistGroup.innertubex")
                includeGroup("com.github.TeamNewPipe")
            }
        }
    }
}

rootProject.name = "OneMusic"
include(":app")
include(":engine")
