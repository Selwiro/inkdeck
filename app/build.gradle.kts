plugins {
    alias(libs.plugins.android.application)
    // AGP 9 起内置 Kotlin 支持：不要 apply org.jetbrains.kotlin.android，
    // 否则构建会报 "no longer required for Kotlin support since AGP 9.0"。
    // Compose 仍需编译器插件。
    alias(libs.plugins.kotlin.compose)
}

// 关于页展示的上游版本；与 rslib/build-android.sh 的默认 ANKI_TAG 保持一致。
val ankiTag = providers.environmentVariable("ANKI_TAG").orNull
    ?.takeIf { it.isNotBlank() }
    ?: "26.09.4"

// 签名：release 的密钥库与口令只从环境变量或用户级 gradle 属性（~/.gradle/gradle.properties）
// 读取，绝不写进仓库。未配置完整时不允许打 release 包（见 verifyReleaseSigning），绝不回落到 debug。
fun secret(envName: String, propertyName: String): String? =
    (System.getenv(envName) ?: providers.gradleProperty(propertyName).orNull)
        ?.takeIf { it.isNotBlank() }

val releaseKeystore = secret("INKDECK_RELEASE_KEYSTORE", "inkdeck.releaseKeystore")
val releaseStorePassword = secret("INKDECK_RELEASE_STORE_PASSWORD", "inkdeck.releaseStorePassword")
val releaseKeyAlias = secret("INKDECK_RELEASE_KEY_ALIAS", "inkdeck.releaseKeyAlias")
val releaseKeyPassword = secret("INKDECK_RELEASE_KEY_PASSWORD", "inkdeck.releaseKeyPassword")
val releaseReady = listOf(
    releaseKeystore,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "ink.inkdeck"
    compileSdk = 37
    // 本机只装了 build-tools 36.0.0，显式声明，避免回落到 AGP 默认的未安装版本。
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "ink.inkdeck"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        buildConfigField("String", "ANKI_TAG", "\"$ankiTag\"")
        // 运行时通道的验收靠 instrumentation 测试（模拟器上真加载 .so、真跑一次 protobuf 往返）。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            providers.gradleProperty("inkdeck.debugKeystore").orNull?.let { path ->
                storeFile = file(path)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (releaseReady) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // minSdk 26 起 v2 足够；额外开 v3 以便将来密钥轮换（v1 已无必要）。
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // 日常调试只装 arm64（模拟器/主力机），避免两个 ABI 的 .so 让 debug 包涨到 48MB；
            // 发布包保留两个 ABI，见 docs/build/packaging.md。
            ndk { abiFilters += listOf("arm64-v8a") }
        }
        release {
            // R8 打开：JNI 类与异常类在 proguard-rules.pro 里显式 keep。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // 未配置完整时保持 unsigned；verifyReleaseSigning 会在任何 release 打包任务前失败。
            signingConfig = signingConfigs.findByName(if (releaseReady) "release" else "no-release-signing")
        }
    }

    // ABI split 默认关闭：日常调试/测试仍装同一个 universal 包。
    // 打发布矩阵时用 -Pinkdeck.abiSplits=true 打开（arm64-v8a + armeabi-v7a + universal）。
    splits {
        abi {
            isEnable = providers.gradleProperty("inkdeck.abiSplits").orNull == "true"
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // 关于页读取 BuildConfig.VERSION_NAME / VERSION_CODE，保证与当前构建一致。
        buildConfig = true
    }

}

// 原生库与 protobuf descriptor 由 rslib/build-android.sh 生成、不入库。
// 任何 assemble/unit test 之前都先核对，避免干净 clone 产出「能装但打不开集合」的 APK。
val verifyNativeArtifacts = tasks.register("verifyNativeArtifacts") {
    group = "verification"
    description = "核对 rslib 原生库（arm64-v8a / armeabi-v7a）与 protobuf descriptor 已生成"
    val descriptor = layout.projectDirectory.file("src/main/assets/anki_descriptors.bin")
    val jniRoot = layout.projectDirectory.dir("src/main/jniLibs")
    doLast {
        val missing = mutableListOf<String>()
        if (!descriptor.asFile.isFile || descriptor.asFile.length() == 0L) {
            missing += descriptor.asFile.relativeTo(projectDir).path
        }
        listOf("arm64-v8a", "armeabi-v7a").forEach { abi ->
            val so = jniRoot.file("$abi/librslib_bridge.so").asFile
            if (!so.isFile || so.length() == 0L) {
                missing += so.relativeTo(projectDir).path
            }
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "缺少原生产物：${missing.joinToString(", ")}。\n" +
                    "请先在 work/app 下执行：\n" +
                    "  ABI=arm64-v8a,armeabi-v7a ./rslib/build-android.sh\n" +
                    "（需要 NDK、Rust、cargo-ndk、protoc；详见 docs/build/environment.md）",
            )
        }
    }
}

val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
    group = "verification"
    description = "release 构建必须配置完整的签名，禁止回落到 debug 签名"
    doLast {
        if (!releaseReady) {
            throw GradleException(
                "Release 构建缺少签名配置。请设置以下环境变量或 ~/.gradle/gradle.properties 属性：\n" +
                    "  INKDECK_RELEASE_KEYSTORE / inkdeck.releaseKeystore\n" +
                    "  INKDECK_RELEASE_STORE_PASSWORD / inkdeck.releaseStorePassword\n" +
                    "  INKDECK_RELEASE_KEY_ALIAS / inkdeck.releaseKeyAlias\n" +
                    "  INKDECK_RELEASE_KEY_PASSWORD / inkdeck.releaseKeyPassword\n" +
                    "开发验证请使用 assembleDebug，不要用 release 包冒充发布包。",
            )
        }
    }
}

// preBuild 是 debug/release 所有变体的共同前置；单元测试本身不依赖它。
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(verifyNativeArtifacts)
}

// 任何 release 的打包/组装/App Bundle 任务之前都先校验签名。
tasks.matching {
    it.name.contains("Release") && (
        it.name.startsWith("package") ||
            it.name.startsWith("assemble") ||
            it.name.startsWith("bundle")
        )
}.configureEach {
    dependsOn(verifyReleaseSigning)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    // 动态解析 anki 的 descriptor 集合：只读 protobuf，不生成代码。
    implementation(libs.protobuf.java)

    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
