import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Versión: solo en version.properties; el versionCode se calcula.
val appVersionName: String = Properties().run {
    rootProject.file("version.properties").inputStream().use { load(it) }
    getProperty("VERSION_NAME")
}

// Novedades de esta versión (su sección del CHANGELOG), para mostrarlas en Acerca de.
// En inglés (CHANGELOG.en.md) para quien no tiene la app en español; sin sección, se muestran las de español.
fun changelogSection(file: String): String = rootProject.file(file).takeIf { it.exists() }?.readText().orEmpty()
    .substringAfter("## [$appVersionName]", "")
    .substringAfter("\n").substringBefore("\n## [").trim()
val releaseNotes: String = changelogSection("CHANGELOG.md")
val releaseNotesEn: String = changelogSection("CHANGELOG.en.md")
fun buildConfigText(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

/**
 * El único cálculo del versionCode (X.Y.Z; nunca beta/rc): MAYOR×10 000 000 + MENOR×100 000 + PARCHE×100 + 99. Desde la
 * 1.4.100 (antes ×1 000 000 / ×10 000: la 1.4.100 chocaba con la 1.5.0); el 99 final se queda para no bajar de número. El
 * actualizador compara versiones por su nombre, no con este número.
 */
fun versionCodeFrom(name: String): Int {
    val (major, minor, patch) = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(name)?.destructured
        ?: error("VERSION_NAME inválido: $name (formato X.Y.Z)")
    require(patch.toInt() <= 999) { "el parche va de 0 a 999" }
    return major.toInt() * 10_000_000 + minor.toInt() * 100_000 + patch.toInt() * 100 + 99
}

// Firma: key.properties fuera del repo (local) o variables de entorno (CI). Sin ellas, firma de depuración.
val signing = Properties().apply {
    val f = rootProject.file("key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = signing.getProperty(key) ?: System.getenv(env)
// Catálogo de autos (solo imágenes y datos; ver feature/car): igual en Play y en GitHub (va en defaultConfig).
// Publicado en el release "catalogo" (prerelease). Para probar uno local en el
// emulador: ./gradlew ... -Pcatalog=http://10.0.2.2:8765/catalogo.json
val CATALOG_URL = (findProperty("catalog") as String?)
    ?: "https://github.com/IrvingGuerra/litedash/releases/download/catalogo/catalogo.json"
// Idiomas descargables (lista + paquetes, ver tools/lang.py). Para probar uno local en el emulador (solo debug deja http):
// ./gradlew ... -Planguages=http://10.0.2.2:8765/
val LANGUAGES_URL = (findProperty("languages") as String?) ?: "https://litedash.dev/lang/"
// Llave pública (X.509 en base64) que comprueba el pase de la cuenta (ver AccountPass). No es secreta: solo comprueba, no firma.
// Para probar con un servidor local: ./gradlew ... -PpassKey=<llave pública de prueba>
val PASS_KEY = (findProperty("passKey") as String?)
    ?: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEFf6PSAK9OFhbF2OZxYlr4PQsOO8p9K3EXLErrHzGZUmDk6MD8AlDdRT3GqztmOUCYSpfnM9RmAUAYAI5LF5CHA=="
val hasSigning = signingValue("storeFile", "LITEDASH_STORE_FILE") != null

android {
    namespace = "com.irvingguerra.litedash"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.irvingguerra.litedash"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = versionCodeFrom(appVersionName)
        versionName = appVersionName
        buildConfigField("String", "CATALOG_URL", "\"$CATALOG_URL\"")
        buildConfigField("String", "LANGUAGES_URL", "\"$LANGUAGES_URL\"")
        buildConfigField("String", "PASS_KEY", "\"$PASS_KEY\"")
        buildConfigField("String", "RELEASE_NOTES", buildConfigText(releaseNotes))
        buildConfigField("String", "RELEASE_NOTES_EN", buildConfigText(releaseNotesEn))
    }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = file(signingValue("storeFile", "LITEDASH_STORE_FILE")!!)
                storePassword = signingValue("storePassword", "LITEDASH_STORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "LITEDASH_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "LITEDASH_KEY_PASSWORD")
            }
        }
    }

    // Solo los idiomas de LiteDash: sin esto vienen los ~80 idiomas de las librerías de AndroidX.
    androidResources {
        localeFilters += listOf("es", "en")
    }

    // Mismo código, dos canales, mismo applicationId y versionCode. Lo que solo es de un canal vive en app/src/<canal>.
    flavorDimensions += "channel"
    productFlavors {
        create("play") {
            dimension = "channel"
            buildConfigField("String", "CHANNEL", "\"play\"")
        }
        create("github") {
            dimension = "channel"
            buildConfigField("String", "CHANNEL", "\"github\"")
            buildConfigField("String", "UPDATES_URL", "\"https://api.github.com/repos/IrvingGuerra/litedash/releases?per_page=20\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sin META-INF/version-control-info.textproto: el commit ya lo dice la etiqueta del release.
            vcsInfo.include = false
            signingConfig = if (hasSigning) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        // Igual que release pero firmable en local: es lo que mide el módulo :benchmark.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            // Sin ofuscar: el Baseline Profile se genera con esta variante y debe traer los nombres reales.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "benchmark-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jvm.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jvm.get())
    }

    lint {
        // Las versiones se fijan a mano; no son errores.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        warningsAsErrors = false
    }

    // El idioma se elige dentro de la app: Play debe traer español e inglés siempre.
    bundle {
        language { enableSplit = false }
    }

    packaging {
        // Lo que la app no usa al correr: licencias y versiones sueltas de las librerías (los
        // créditos van en Sistema) y los metadatos de Kotlin para reflexión (no se usa).
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "DebugProbesKt.bin",
            "/META-INF/androidx/**/LICENSE.txt",
            "/META-INF/*.version",
            "/kotlin/**.kotlin_builtins",
        )
        // Las .so (la de trazos de Compose, ~10 KB por arquitectura) van comprimidas y Android las
        // extrae al instalar: sin comprimir, cada una se alinea a 16 KB y el relleno pesaba más
        // que ellas (hasta ~45 KB de hueco en la APK).
        jniLibs.useLegacyPackaging = true
        // x86_64 se queda aunque ninguna pantalla de auto lo use: Play rechaza un bundle con x86 (32 bits) sin su par de
        // 64 bits («Play 64-bit requirement», 1.5.16).
    }
}

kotlin {
    jvmToolchain(libs.versions.jvm.get().toInt())
}

dependencies {
    // El módulo Pro, si está (ver settings.gradle.kts).
    if (findProject(":pro") != null) implementation(project(":pro"))
    implementation(project(":core:ui"))
    implementation(project(":feature:apps"))
    implementation(project(":feature:dashboard"))
    implementation(project(":feature:music"))
    implementation(project(":feature:player"))
    implementation(project(":feature:car"))
    // Play prohíbe actualizarse por fuera de la tienda: el actualizador solo viaja en la versión de GitHub.
    "githubImplementation"(project(":feature:updater"))
    implementation(project(":feature:navigation"))
    implementation(project(":feature:map"))
    implementation(project(":core:vehicle"))
    implementation(project(":feature:obd"))
    implementation(project(":feature:tpms"))
    implementation(project(":feature:link"))

    // Compose (foundation y ui) llega de core:ui; el BOM fija la versión de lo de Compose que trae activity-compose.
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.core)
    implementation(libs.profileinstaller)
    testImplementation(libs.junit)
    // org.json de verdad en las pruebas (el de Android es solo un esqueleto fuera del equipo).
    testImplementation(libs.json)
}
