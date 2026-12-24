import com.bytedance.android.plugin.extensions.AabResGuardExtension
import com.github.megatronking.stringfog.plugin.StringFogExtension
import com.github.megatronking.stringfog.plugin.StringFogMode
import com.github.megatronking.stringfog.plugin.kg.RandomKeyGenerator

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.bytedance.android.aabResGuard")
    id("stringfog")
}

configure<StringFogExtension> {
    implementation = "com.github.megatronking.stringfog.xor.StringFogImpl"
    enable = true
    fogPackages = arrayOf("com.aiyifan.app")
    kg = RandomKeyGenerator()
    mode = StringFogMode.bytes
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xstring-concat=inline")
    }
}

configure<AabResGuardExtension> {
    mappingFile = file("mapping.txt").toPath()
    whiteList = setOf("*.R.raw.*", "*.R.drawable.icon")
    obfuscatedBundleFileName = "app_build.aab"
    mergeDuplicatedRes = true
    enableFilterFiles = true
    filterList = setOf("META-INF/*", "BUNDLE-METADATA/*")
    enableFilterStrings = false
    unusedStringPath = file("unused.txt").toPath().toString()
    languageWhiteList = setOf("en", "zh")
}

val appConfigFile = rootProject.file("app-config.gradle")
apply(from = appConfigFile.takeIf { it.isFile } ?: rootProject.file("app-config.gradle.example"))

val APPLICATION_ID: String by project.extra
val VERSION_NAME: String by project.extra
val VERSION_CODE: String by project.extra
val STORE_PATH: String by project.extra
val STORE_PASSWORD: String by project.extra
val KEY_ALIAS: String by project.extra
val KEY_PASSWORD: String by project.extra
val ROTATION_DIR: String by project.extra

val hasReleaseSigning = listOf(STORE_PATH, STORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD).all { it.isNotBlank() }

android {
    namespace = "com.aiyifan.app"
    compileSdk = 36

    flavorDimensions += "device"

    productFlavors {
        create("mobile") {
            dimension = "device"
        }
        create("tv") {
            dimension = "device"
            applicationIdSuffix = ".tv"
            versionName = "0.1.0"
            versionCode = 1
        }
    }

    defaultConfig {
        applicationId = APPLICATION_ID
        minSdk = 24
        targetSdk = 36
        versionCode = VERSION_CODE.toInt()
        versionName = VERSION_NAME

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "boolean",
            "ANIME_ENABLED",
            providers.gradleProperty("enableAnime").map(String::toBooleanStrict).orElse(true).get().toString(),
        )
        ndk {
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a"))
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                keyAlias = KEY_ALIAS
                keyPassword = KEY_PASSWORD
                storeFile = file(STORE_PATH)
                storePassword = STORE_PASSWORD
            }
        }
    }
    buildTypes {
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric 的 android-all jar 合计约 400MB，Maven Central 对大文件按来源 IP
            // 限流（429），默认解析会让整套单测失败。jar 放在本机目录后离线读取，
            // 目录由 -ProbolectricDepsDir=<path> 或环境变量 ROBOLECTRIC_DEPS_DIR 指定。
            val depsDir = robolectricDepsDir()
            if (depsDir != null) {
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty("robolectric.dependency.dir", depsDir.absolutePath)
            }
            // 用例之间无共享可变全局状态：Gradle 的 fork 是独立 JVM，实测失败集与串行一致。
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        }
    }

    sourceSets {
        getByName("test").java.srcDir("src/sharedTest/java")
        getByName("androidTest").java.srcDir("src/sharedTest/java")
        // PlaybackTrace 的实现在 debug 源集，只有 debug 的单测能引用它。
        // 放在 src/test 里会让 :app:compileReleaseUnitTestKotlin 编译失败。
        getByName("testDebug").java.srcDir("src/testDebug/java")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

/**
 * Robolectric 的 android-all jar 体积大（合计约 400MB），且 Maven Central 会按来源 IP
 * 限流。jar 由本机准备一次，之后测试 JVM 离线读取；未配置时退回 Robolectric 默认行为。
 * 准备方式见 [Android 开发指南](../../docs/android-development.md)。
 */
fun robolectricDepsDir(): File? {
    val configured = providers.gradleProperty("robolectricDepsDir").orNull
        ?: providers.environmentVariable("ROBOLECTRIC_DEPS_DIR").orNull
        ?: return null
    return file(configured).takeIf { it.isDirectory }
}

// Rotate the finished APK in place so assembleRelease and Hermes use the same artifact.
if (hasReleaseSigning && ROTATION_DIR.isNotBlank()) {
    val signingDir = file(ROTATION_DIR)
    val lineage = signingDir.resolve("lineage.bin")
    val newKey = signingDir.resolve("yingmu.p12")
    val password = signingDir.resolve("password.txt")
    val oldKey = file(STORE_PATH)
    val signer = androidComponents.sdkComponents.sdkDirectory.map {
        it.file("build-tools/${android.buildToolsVersion}/lib/apksigner.jar")
    }
    val javaBin = File(System.getProperty("java.home"), "bin/java")
    tasks.matching { it.name == "packageMobileRelease" || it.name == "packageTvRelease" }.configureEach {
        val device = if (name == "packageMobileRelease") "mobile" else "tv"
        val apk = layout.buildDirectory.file("outputs/apk/$device/release/app-$device-release.apk")
        inputs.file(lineage)
        inputs.file(newKey)
        inputs.file(signer)
        doLast {
            // TV has no legacy installations. Sign on every API level with the current certificate.
            val process = if (device == "tv") ProcessBuilder(
                javaBin.absolutePath, "-jar", signer.get().asFile.absolutePath, "sign",
                "--ks", newKey.absolutePath, "--ks-pass", "file:${password.absolutePath}",
                "--v4-signing-enabled", "false", apk.get().asFile.absolutePath,
            ) else ProcessBuilder(
                javaBin.absolutePath, "-jar", signer.get().asFile.absolutePath, "sign",
                "--rotation-min-sdk-version", "33", "--lineage", lineage.absolutePath,
                "--ks", oldKey.absolutePath, "--ks-key-alias", KEY_ALIAS,
                "--ks-pass", "env:OLD_STORE_PASSWORD", "--key-pass", "env:OLD_KEY_PASSWORD",
                "--next-signer", "--ks", newKey.absolutePath,
                "--ks-pass", "file:${password.absolutePath}",
                "--v4-signing-enabled", "false", apk.get().asFile.absolutePath,
            )
            process.environment()["OLD_STORE_PASSWORD"] = STORE_PASSWORD
            process.environment()["OLD_KEY_PASSWORD"] = KEY_PASSWORD
            check(process.inheritIO().start().waitFor() == 0) { "Release APK signing rotation failed" }
        }
    }
}

tasks.configureEach {
    if (!hasReleaseSigning && name in setOf(
            "packageMobileRelease", "packageTvRelease",
            "bundleMobileRelease", "bundleTvRelease",
            "validateSigningMobileRelease", "validateSigningTvRelease",
        )
    ) {
        doFirst {
            throw GradleException(
                "Release signing requires STORE_PATH, STORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD in app-config.gradle",
            )
        }
    }
}

// Keep the mobile output paths consumed by the existing Hermes publisher.
for (variant in listOf("Debug", "Release")) {
    val kind = variant.lowercase()
    val legacyApk = tasks.register<Copy>("copyMobile${variant}Apk") {
        dependsOn("packageMobile$variant")
        from(layout.buildDirectory.file("outputs/apk/mobile/$kind/app-mobile-$kind.apk"))
        into(layout.buildDirectory.dir("outputs/apk/$kind"))
        rename { "app-$kind.apk" }
    }
    tasks.matching { it.name == "assembleMobile$variant" }.configureEach { dependsOn(legacyApk) }
}

afterEvaluate {
    mapOf("testDebugUnitTest" to "testMobileDebugUnitTest", "lintDebug" to "lintMobileDebug").forEach { (alias, target) ->
        if (tasks.findByName(alias) == null) tasks.register(alias) { dependsOn(target) }
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.github.mobcoding.StringFog:xor:5.3.5")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("com.github.bumptech.glide:glide:4.16.0")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.json:json:20260814")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
}
