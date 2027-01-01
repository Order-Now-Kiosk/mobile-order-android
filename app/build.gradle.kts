import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// FCM 은 설정 파일을 넣은 사람만 켠다. 없으면 앱이 직접 확인한다
val fcm = file("google-services.json").exists()
if (fcm) apply(plugin = "com.google.gms.google-services")

// 배포용 키는 저장소 밖에 둔다. 없으면 개발 키로 서명한다
val keys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.ordernow.mobile"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        applicationId = "app.ordernow.mobile"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionName = providers.gradleProperty("appVersion").get()
        versionCode = versionName!!.split(".").fold(0) { code, n -> code * 100 + n.toInt() }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val appDomain = providers.gradleProperty("appDomain").get()
        buildConfigField("String", "API_BASE", "\"${providers.gradleProperty("apiBase").get().trimEnd('/')}\"")
        buildConfigField("String", "APP_DOMAIN", "\"$appDomain\"")
        manifestPlaceholders["appDomain"] = appDomain
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    signingConfigs {
        if (keys != null) {
            create("own") {
                storeFile = rootProject.file(keys.getProperty("storeFile"))
                storePassword = keys.getProperty("storePassword")
                keyAlias = keys.getProperty("keyAlias")
                keyPassword = keys.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keys != null) "own" else "debug")
        }
    }
    sourceSets["main"].kotlin.directories += if (fcm) "src/fcm/kotlin" else "src/nofcm/kotlin"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

if (fcm) androidComponents { onVariants { it.sources.manifests.addStaticManifestFile("src/fcm/AndroidManifest.xml") } }

dependencies {
    implementation(project(":core"))
    implementation(project(":widget"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.zxing.core)
    if (fcm) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.messaging)
    }

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.uiautomator)
    debugImplementation(libs.compose.ui.test.manifest)
}
