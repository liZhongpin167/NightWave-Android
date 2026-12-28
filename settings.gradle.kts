pluginManagement { repositories {
    if(System.getenv("NIGHTWAVE_USE_MIRROR") == "1") {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/central")
    }
    google(); mavenCentral(); gradlePluginPortal()
} }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if(System.getenv("NIGHTWAVE_USE_MIRROR") == "1") {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/central")
        }
        google(); mavenCentral()
    }
}
rootProject.name = "NightWave-Android"
include(":app")
