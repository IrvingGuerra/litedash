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

rootProject.name = "litedash"

include(":app")
include(":core:ui")
include(":core:vehicle")
include(":feature:apps")
include(":feature:dashboard")
include(":feature:music")
include(":feature:player")
include(":feature:car")
include(":feature:updater")
include(":feature:navigation")
include(":feature:map")
include(":feature:obd")
include(":feature:tpms")
include(":feature:link")
include(":benchmark")

// Módulo Pro (repo privado litedash-pro, junto a esta carpeta): solo entra en la APK oficial. Sin él todo compila
// igual y las funciones de paga no existen (feature/car solo trae el enchufe, CarExtras).
val proModule = file("../litedash-pro/pro")
if (proModule.isDirectory) {
    include(":pro")
    project(":pro").projectDir = proModule
}
