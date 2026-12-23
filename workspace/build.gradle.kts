plugins {
    id("com.android.library")
}

val compileSdkValue = (findProperty("butlerCompileSdk") as String?)?.toIntOrNull() ?: 37

android {
    namespace = "io.github.dryearth.Nanaya.workspace"
    compileSdk = compileSdkValue

    defaultConfig {
        minSdk = 33
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Provided by LSPosed at runtime inside the hooked processes.
    compileOnly("io.github.libxposed:api:102.0.0")

    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
