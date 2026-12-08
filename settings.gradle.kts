// Repositório local (só para build nesta VM, onde o Java não consegue
// baixar pelo proxy — ver bootstrap_repo.py). No GitHub Actions a pasta
// não existe e o build usa os repositórios normais.
pluginManagement {
    repositories {
        if (file("local-repo").exists()) {
            maven { url = uri("local-repo") }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (file("local-repo").exists()) {
            maven { url = uri("local-repo") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "motobomba-performance"
include(":app")
