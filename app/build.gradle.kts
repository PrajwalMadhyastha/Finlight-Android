// =================================================================================
// FILE: ./app/src/main/java/io/pm/finlight/app/build.gradle.kts
// REASON: FIX (Testing) - Added the 'mockito-inline' dependency. This is
// essential for Mockito to be able to mock final classes and methods, which is
// standard in Kotlin. This resolves potential Mockito errors in our unit tests.
// =================================================================================
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties
import java.util.TimeZone

// It's good practice to define versions in one place.
val roomVersion = "2.7.0-alpha11"
val lifecycleVersion = "2.8.2"
val activityComposeVersion = "1.9.0"
val coreKtxVersion = "1.13.1"
val navigationVersion = "2.7.7"
val androidxTestVersion = "1.6.1"
val testExtJunitVersion = "1.2.1"
val espressoVersion = "3.6.1"
val tracingVersion = "1.2.0"
val workVersion = "2.9.0"
val robolectricVersion = "4.13"
val coroutinesTestVersion = "1.8.1"
val gsonVersion = "2.10.1"
val coilVersion = "2.6.0"
val imageCropperVersion = "4.5.0"
val mockitoVersion = "5.11.0"
val sqlcipherVersion = "4.10.0"
val turbineVersion = "1.2.0"
val dataStoreVersion = "1.1.1"

val mockitoInlineVersion = "5.2.0"
val mockitoKotlinVersion = "5.2.1"

// Read properties from local.properties
val keystorePropertiesFile = rootProject.file("local.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

// A signing value comes from local.properties first, then from the environment
// (CI supplies FINLIGHT_KEYSTORE_PATH and friends from the release-build environment).
fun signingValue(
    propertyKey: String,
    envName: String,
): String? = (keystoreProperties[propertyKey] as String?) ?: System.getenv(envName)

// Read version properties
val versionPropertiesFile = rootProject.file("version.properties")
val versionProperties = Properties()
if (versionPropertiesFile.exists()) {
    versionProperties.load(FileInputStream(versionPropertiesFile))
} else {
    throw GradleException("Could not find version.properties!")
}

// Runs git in the repository root and returns its trimmed stdout.
// Fails the build when git is missing or exits non-zero, so a wrong version is never built silently.
fun gitOutput(vararg args: String): String {
    val execution =
        providers.exec {
            workingDir = rootDir
            commandLine("git", *args)
            isIgnoreExitValue = true
        }
    val exitValue =
        try {
            execution.result.get().exitValue
        } catch (e: Exception) {
            throw GradleException("git is unavailable, so versionName can't be computed from release tags: ${e.message}")
        }
    if (exitValue != 0) {
        throw GradleException(
            "git ${args.joinToString(" ")} failed (exit $exitValue): ${execution.standardError.asText.get().trim()}",
        )
    }
    return execution.standardOutput.asText.get().trim()
}

// versionName = MAJOR.MINOR from version.properties + a patch number derived from release tags vMAJOR.MINOR.PATCH:
// the highest patch tagged on HEAD if any, otherwise one above the highest matching tag (0 when none exist).
// Only tags matching ^vM.m.(\d+)$ count, and patches compare as integers.
fun computeVersionName(): String {
    val major =
        versionProperties["VERSION_MAJOR"]?.toString()?.toIntOrNull()
            ?: throw GradleException("version.properties: VERSION_MAJOR must be an integer")
    val minor =
        versionProperties["VERSION_MINOR"]?.toString()?.toIntOrNull()
            ?: throw GradleException("version.properties: VERSION_MINOR must be an integer")
    if (gitOutput("rev-parse", "--is-shallow-repository") == "true") {
        throw GradleException("shallow clone: fetch tags (fetch-depth: 0) to compute versionName")
    }
    val tagPattern = Regex("""^v$major\.$minor\.(\d+)$""")

    fun patchesIn(tagList: String): List<Int> =
        tagList.lines().mapNotNull { tagPattern.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }

    val headPatch = patchesIn(gitOutput("tag", "--points-at", "HEAD", "--list", "v$major.$minor.*")).maxOrNull()
    val patch = headPatch ?: ((patchesIn(gitOutput("tag", "--list", "v$major.$minor.*")).maxOrNull() ?: -1) + 1)
    return "$major.$minor.$patch"
}

val computedVersionName = computeVersionName()

// Function to generate versionCode from date
fun generateVersionCode(): Int {
    val sdf = SimpleDateFormat("yyMMddHH")
    sdf.timeZone = TimeZone.getTimeZone("UTC")
    return sdf.format(Date()).toInt()
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint") version "12.1.1"
    id("org.jetbrains.kotlinx.kover")
    id("org.sonarqube")
}

sonar {
    properties {
        property("sonar.projectKey", "PrajwalMadhyastha_Finlight-Android")
        property("sonar.organization", "prajwalmadhyastha-1")
        property("sonar.host.url", "https://sonarcloud.io")

        // Securely read token from Environment Variable (CI) or local.properties (Local)
        val sonarToken =
            System.getenv("SONAR_TOKEN") ?: project.rootProject.file("local.properties").let { file ->
                if (file.exists()) {
                    val props = Properties()
                    props.load(FileInputStream(file))
                    props.getProperty("sonar.token")
                } else {
                    null
                }
            }
        property("sonar.token", sonarToken ?: "")

        // Point to Kover report - FIXED: Use variant-specific report for Debug
        property("sonar.coverage.jacoco.xmlReportPaths", "build/reports/kover/reportDebug.xml")

        // Android Lint reports are not imported into Sonar; clear path to suppress missing report warning
        property("sonar.androidLint.reportPaths", "")

        // Exclude from coverage (will be tested with instrumented tests later)
        // These exclusions match Kover's exclusions to ensure consistent coverage reporting
        property(
            "sonar.coverage.exclusions",
            "**/*ViewModelFactory*.kt," +
                "**/*Screen.kt," +
                "**/*Scaffold*.kt," +
                "**/ui/screens/**," +
                "**/ui/components/**," +
                "**/ui/theme/**," +
                "**/ui/NavItems.kt," +
                "**/ui/navigation/**," +
                "**/MainActivity.kt," +
                "**/MainApplication.kt," +
                "**/utils/ShareImageGenerator.kt," +
                // Exclude DB package
                "**/data/db/**," +
                // Exclude generated implementations
                "**/*_Impl*",
        )
        property("sonar.exclusions", "**/*ViewModelFactory*.kt")
        property("sonar.cpd.exclusions", "**/ui/screens/**,**/ui/components/HelpSystem.kt,**/ui/navigation/**,**/*Scaffold*.kt")
        property("sonar.issue.ignore.multicriteria", "e1,e2")
        property("sonar.issue.ignore.multicriteria.e1.ruleKey", "kotlin:S6293")
        property("sonar.issue.ignore.multicriteria.e1.resourceKey", "**/LockScreen.kt")
        property("sonar.issue.ignore.multicriteria.e2.ruleKey", "kotlin:S3776")
        property("sonar.issue.ignore.multicriteria.e2.resourceKey", "**/*Scaffold*.kt")
    }
}

// WORKAROUND: SonarQube Gradle Plugin crashes when querying KSP generated source sets
// before the KSP tasks have finished executing.
tasks.matching { it.name == "sonarResolver" }.configureEach {
    dependsOn(tasks.matching { it.name.startsWith("ksp") })
}

// Prints only the computed versionName; the release workflow reads it with `./gradlew -q :app:printVersionName`.
tasks.register("printVersionName") {
    val versionNameToPrint = computedVersionName
    doLast { println(versionNameToPrint) }
}

// --- Kover configuration: Exclude files that will be tested with instrumented tests ---
kover {
    reports {
        filters {
            excludes {
                classes(
                    "*ViewModelFactory*",
                    "*Screen",
                    "*Screen$*",
                    "*Scaffold*",
                )
                packages(
                    "io.pm.finlight.ui.screens",
                    "io.pm.finlight.ui.components",
                    "io.pm.finlight.ui.theme",
                    "io.pm.finlight.ui.navigation",
                    // Exclude DB package from unit tests
                    "io.pm.finlight.data.db",
                    "io.pm.finlight.data.db.dao",
                    "io.pm.finlight.data.db.entity",
                )
                classes(
                    "*_Impl",
                    "*_Impl$*",
                )
                // Exclude navigation items (defined in NavItems.kt)
                classes(
                    "io.pm.finlight.ui.BottomNavItem",
                    "io.pm.finlight.ui.BottomNavItem$*",
                    "io.pm.finlight.ui.NavItemsKt",
                )
                // Exclude MainActivity (Pure Compose UI)
                classes(
                    "io.pm.finlight.MainActivity",
                    "io.pm.finlight.MainActivity$*",
                    "io.pm.finlight.MainActivityKt",
                    "io.pm.finlight.MainActivityKt$*",
                    "io.pm.finlight.ComposableSingletons$*MainActivityKt*",
                )
                // Exclude MainApplication (Framework initialization)
                classes("io.pm.finlight.MainApplication")
                // Exclude ShareImageGenerator (Complex Android graphics)
                classes(
                    "io.pm.finlight.utils.ShareImageGenerator",
                    "io.pm.finlight.utils.ShareImageGenerator$*",
                    "io.pm.finlight.utils.ShareImageGeneratorKt",
                    "io.pm.finlight.utils.ShareImageGeneratorKt$*",
                )
            }
        }
    }
}
android {
    namespace = "io.pm.finlight"
    compileSdk = 36

    signingConfigs {
        create("release") {
            keyAlias = signingValue("key.alias", "FINLIGHT_KEY_ALIAS")
            keyPassword = signingValue("key.password", "FINLIGHT_KEY_PASSWORD")
            storeFile = signingValue("keystore.path", "FINLIGHT_KEYSTORE_PATH")?.let { rootProject.file(it) }
            storePassword = signingValue("keystore.password", "FINLIGHT_KEYSTORE_PASSWORD")
        }
    }

    defaultConfig {
        applicationId = "io.pm.finlight"
        minSdk = 24
        targetSdk = 36
        versionCode = generateVersionCode()
        versionName = computedVersionName
        testInstrumentationRunner = "io.pm.finlight.FinlightTestRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        //noinspection WrongGradleMethod
        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
            ndk {
                debugSymbolLevel = "FULL"
            }
            buildConfigField("boolean", "ENABLE_DEV_TOOLS", "false")
        }
        debug {
            isDebuggable = true
            buildConfigField("boolean", "ENABLE_DEV_TOOLS", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // Include Room schema files in androidTest assets for migration testing
    sourceSets {
        getByName("androidTest") {
            assets.srcDirs("schemas")
        }
    }

    @Suppress("UnstableApiUsage")
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            // The whole Robolectric suite runs in one worker JVM; Gradle's default 512 MiB heap is exhausted
            // near the end of the run (OutOfMemoryError surfacing in PotentialTransactionNavArgTest).
            all { it.maxHeapSize = "2g" }
        }
    }
}

// --- UPDATED: Added a resolution strategy to force a single version of Guava ---
configurations.all {
    resolutionStrategy {
        force("androidx.core:core-ktx:$coreKtxVersion")
        force("androidx.core:core:$coreKtxVersion")
        force("androidx.tracing:tracing-ktx:$tracingVersion")
        // This forces Gradle to use the Android-compatible version of Guava for all dependencies,
        // resolving the conflict between WorkManager and the Google Drive API.
        force("com.google.guava:guava:32.0.1-android")
    }
}

dependencies {
    // --- NEW: Add dependency on the core module ---
    implementation(project(":core"))
    implementation("androidx.work:work-testing:2.10.5")
    testImplementation(project(":core"))
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

    implementation("androidx.core:core-ktx:$coreKtxVersion")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-process:$lifecycleVersion")
    implementation("androidx.activity:activity-compose:$activityComposeVersion")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.runtime:runtime-livedata")

    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    implementation("androidx.appcompat:appcompat:1.7.1")

    // Disabling crashlytics until 16kb page size is supported
    // implementation("com.google.firebase:firebase-crashlytics-buildtools:3.0.6")

    ksp("androidx.room:room-compiler:$roomVersion")

    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:$lifecycleVersion")
    implementation("androidx.navigation:navigation-compose:$navigationVersion")

    implementation("com.google.android.material:material:1.12.0")

    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")

    implementation("com.google.code.gson:gson:$gsonVersion")
    implementation("androidx.datastore:datastore-preferences:$dataStoreVersion")

    implementation("androidx.tracing:tracing-ktx:$tracingVersion")

    implementation("io.coil-kt:coil-compose:$coilVersion")

    implementation("com.vanniktech:android-image-cropper:$imageCropperVersion")

    // --- MIGRATION: Swapped to the new SQLCipher for Android library ---
    implementation("net.zetetic:sqlcipher-android:$sqlcipherVersion")
    // Explicitly add the SQLite dependency as recommended by SQLCipher docs
    implementation("androidx.sqlite:sqlite-ktx:2.2.0")

    // Local unit tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:$mockitoVersion")
    testImplementation("org.mockito:mockito-inline:$mockitoInlineVersion")
    testImplementation("org.mockito.kotlin:mockito-kotlin:$mockitoKotlinVersion")
    testImplementation("io.mockk:mockk:1.13.11")
    testImplementation("androidx.test:core-ktx:$androidxTestVersion")
    testImplementation("androidx.test.ext:junit:$testExtJunitVersion")
    testImplementation("org.robolectric:robolectric:$robolectricVersion")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesTestVersion")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    testImplementation("net.zetetic:sqlcipher-android:$sqlcipherVersion")
    testImplementation("app.cash.turbine:turbine:$turbineVersion")

    // --- NEW: Add Room Testing dependency ---
    testImplementation("androidx.room:room-testing:$roomVersion")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    // Instrumented UI tests
    androidTestImplementation("androidx.tracing:tracing-ktx:$tracingVersion")
    androidTestImplementation("androidx.test:runner:$androidxTestVersion")
    androidTestImplementation("androidx.test:core-ktx:$androidxTestVersion")
    androidTestImplementation("androidx.test.ext:junit-ktx:$testExtJunitVersion")
    androidTestImplementation("androidx.test:rules:$androidxTestVersion")
    androidTestImplementation("androidx.test.espresso:espresso-core:$espressoVersion")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    // Room testing for migration tests
    androidTestImplementation("androidx.room:room-testing:$roomVersion")

    // Debug dependencies
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("androidx.biometric:biometric:1.2.0-alpha05")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    // --- REVERTED: The exclude rule is no longer needed due to the resolutionStrategy ---
    implementation("androidx.work:work-runtime-ktx:$workVersion")

    // Using LiteRT for 16kb page size Support
    implementation("com.google.ai.edge.litert:litert:1.4.0")
    implementation("com.google.ai.edge.litert:litert-api:1.4.0")
    implementation("com.google.ai.edge.litert:litert-support:1.4.0")
    implementation("com.google.ai.edge.litert:litert-metadata:1.4.0")
    // Flex Delegate removed — MobileBERT NER model uses only TFLITE_BUILTINS,
    // confirmed via flatbuffer inspection (0 Flex ops) and full F1 regression check.

    testImplementation(kotlin("test"))
    testImplementation("org.bouncycastle:bcprov-jdk15on:1.70")
}
