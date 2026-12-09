import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.orbit.browser"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.cihkill.qtie"
        minSdk = 29
        targetSdk = 36
        // 버전 (docs/release/versioning.md). 값은 gradle.properties에 적는다(W28부터 1.0.0 체계).
        // 두 값이 없으면 예전 시험 빌드의 2700 / "2.7"을 쓴다.
        //   appVersionName=1.0.0   (MAJOR.MINOR.PATCH)
        //   appVersionBuild=1      (같은 이름으로 다시 올릴 때 1씩 올린다, 0~99)
        // versionCode = MAJOR*1000000 + MINOR*10000 + PATCH*100 + BUILD. -PappVersionCode=…로 직접 줄 수도 있다.
        val vName = (project.findProperty("appVersionName") as String?)?.trim().orEmpty()
        val vBuild = (project.findProperty("appVersionBuild") as String?)?.trim()?.toIntOrNull() ?: 0
        val vParts = vName.split('.').map { it.toIntOrNull() }
        val vCode = (project.findProperty("appVersionCode") as String?)?.trim()?.toIntOrNull()
            ?: if (vParts.size == 3 && vParts.all { it != null && it in 0..99 } && vBuild in 0..99)
                vParts[0]!! * 1_000_000 + vParts[1]!! * 10_000 + vParts[2]!! * 100 + vBuild else null
        versionCode = vCode ?: 2700
        versionName = if (vCode != null && vName.isNotEmpty()) vName else "2.7"
        vectorDrawables.useSupportLibrary = true
        // 시험 빌드에서만 WebView 원격 디버깅(chrome://inspect) 켜기: ./gradlew assembleRelease -PwebDebug=true (W12).
        // 정식 빌드는 옵션 없이 만들므로 false.
        buildConfigField("boolean", "WEB_DEBUG", (project.findProperty("webDebug") == "true").toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 서명 (docs/release/signing.md, 명세 13.3): 키와 비밀번호는 저장소 밖에 둔다.
            // 1) 저장소 최상위의 keystore.properties(.gitignore에 있음, 틀은 keystore.properties.example)
            // 2) 없으면 환경 변수 RELEASE_STORE_FILE / RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
            // 둘 다 없으면 서명하지 않은 APK·AAB가 나온다(시험 빌드는 따로 서명한다).
            val ks = rootProject.file("keystore.properties")
            val props = Properties()
            if (ks.exists()) ks.inputStream().use { props.load(it) }
            fun secret(key: String, env: String): String? =
                props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() } ?: System.getenv(env)?.trim()?.takeIf { it.isNotEmpty() }
            val storePath = secret("storeFile", "RELEASE_STORE_FILE")
            val storePass = secret("storePassword", "RELEASE_STORE_PASSWORD")
            val alias = secret("keyAlias", "RELEASE_KEY_ALIAS")
            val keyPass = secret("keyPassword", "RELEASE_KEY_PASSWORD")
            if (storePath != null && storePass != null && alias != null && keyPass != null) {
                signingConfigs.create("release") {
                    // 상대 경로는 저장소 최상위 기준
                    storeFile = rootProject.file(storePath)
                    storePassword = storePass
                    keyAlias = alias
                    keyPassword = keyPass
                }
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    // ABI별 작은 APK를 만든다(직접 설치·시험용). AAB를 만들 때는 끈다: AGP는 여러 APK와 app bundle을 한 번에 만들지 못하고
    // (bundleRelease가 "Multiple shrunk-resources files found"로 실패, issuetracker 402800800), ABI 나누기는 Play가 한다.
    // 그래서 bundle 작업과 assemble 작업은 따로 실행한다 (docs/release/signing.md).
    val buildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    splits {
        abi {
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            // Kotlin'in her genel metoda eklediği null denetimi çağrıları
            // (Intrinsics.checkNotNullParameter vb.) kaldırılır: daha küçük
            // dex, daha az çağrı. Çağıran taraf zaten Kotlin'dir.
            freeCompilerArgs.addAll(
                "-Xno-param-assertions",
                "-Xno-call-assertions",
                "-Xno-receiver-assertions"
            )
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    lint {
        // 오류가 있으면 빌드를 멈춘다 (FIX P2-13). 경고는 별도로 줄여 간다.
        abortOnError = true
    }
}

// ---------------------------------------------------------------------------
// Yerel motor (Brave adblock-rust) derlemesi.
//
// Üretilen .so dosyaları depoda tutulduğu için Rust kurulu olmayan bir
// makinede de derleme yapılabilir; cargo-ndk varsa kütüphane tazelenir.
// ---------------------------------------------------------------------------
val rustDir = rootProject.file("rust/adblock-jni")
val jniLibsDir = layout.projectDirectory.dir("src/main/jniLibs")
val ndkAbis = listOf("arm64-v8a", "x86_64")

// Yapılandırma anında çözülür: görev içinde betik nesnesine kapanış (closure)
// tutulmaz, böylece yapılandırma önbelleği bozulmaz.
// PATH에서 cargo-ndk 실행 파일을 직접 찾는다 (W32). 전에는 sh -c "command -v …"를 불렀는데, Git Bash가 PATH에 없는
// Windows에서는 sh를 찾지 못해 configuration이 실패했다. 못 찾으면 false(저장소에 든 .so를 그대로 쓴다).
val cargoNdkAvailable = providers.environmentVariable("PATH").orElse("").map { path ->
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    val names = if (windows) listOf("cargo-ndk.exe", "cargo-ndk.cmd", "cargo-ndk.bat") else listOf("cargo-ndk")
    path.split(File.pathSeparator).map { it.trim().trim('"') }.filter { it.isNotEmpty() }
        .any { dir -> names.any { n -> File(dir, n).isFile } }
}.get()

val canBuildNative = cargoNdkAvailable && rustDir.isDirectory

val buildNativeAdblock = tasks.register<Exec>("buildNativeAdblock") {
    group = "build"
    description = "adblock-jni kütüphanesini Android ABI'leri için derler"
    workingDir = rustDir
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            ndkAbis.forEach { add("-t"); add(it) }
            add("-P"); add("29")
            add("-o"); add(jniLibsDir.asFile.absolutePath)
            add("build"); add("--release")
        }
    )
    enabled = canBuildNative
    inputs.dir(rustDir.resolve("src"))
    inputs.file(rustDir.resolve("Cargo.toml"))
    // 의존성 고정과 내장한 adblock-rust 소스가 바뀌어도 다시 빌드한다 (FIX 검토: 빌드 입력 누락)
    inputs.file(rustDir.resolve("Cargo.lock"))
    inputs.dir(rustDir.resolve("vendor"))
    outputs.dir(jniLibsDir)
}

tasks.named("preBuild") { dependsOn(buildNativeAdblock) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.material)

    // 단위 시험 (app/src/test). org.json 은 android.jar 의 빈 껍데기 대신 실제 구현을 쓴다(백업 시험).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
