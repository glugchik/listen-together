plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.glugchik.listentogether"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.glugchik.listentogether"
        minSdk = 26
        targetSdk = 36
        // Версию задаёт сборка релиза на GitHub (из тега вида v0.2.0); дома — 0.1.0.
        versionName = providers.environmentVariable("LT_VERSION_NAME").getOrElse("0.1.0")
        versionCode = versionCodeOf(versionName!!)
    }

    // Ключ подписи берётся только из переменных окружения (на GitHub — из Secrets).
    // В репозитории ключа нет и никогда не будет.
    val keystorePath = providers.environmentVariable("LT_KEYSTORE_FILE").orNull
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("LT_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("LT_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("LT_KEY_PASSWORD").get()
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // В тестовой сборке тоже сервер в интернете; адрес можно поменять на экране «Вместе»
            // (ws:// без шифрования разрешён только здесь, например для своего компьютера).
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"wss://listen-together-ywnb.onrender.com\"")
            buildConfigField("boolean", "ALLOW_INSECURE_WS", "true")
        }
        release {
            // без ключа release-сборка получается неподписанной (поставить её нельзя — так и задумано)
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // сервер комнат на Render (TLS даёт хостинг). В release — только wss://.
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"wss://listen-together-ywnb.onrender.com\"")
            buildConfigField("boolean", "ALLOW_INSECURE_WS", "false")
        }
    }

    compileOptions {
        // NewPipeExtractor использует новые функции Java, которых нет в старых Android — добавляем их.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.newpipe.extractor)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.palette)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.security.crypto)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/** «1.2.3» → 10203: у каждой следующей версии номер больше, иначе Android не даст обновиться. */
fun versionCodeOf(name: String): Int {
    val parts = name.split('.').map { it.toIntOrNull() ?: error("Версия должна быть вида 1.2.3, а не $name") }
    require(parts.size == 3 && parts.all { it in 0..99 }) { "Версия должна быть вида 1.2.3 (числа до 99), а не $name" }
    return parts[0] * 10000 + parts[1] * 100 + parts[2]
}
