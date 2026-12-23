group = "dev.telephonykit.telephony_kit"
version = "1.0"

buildscript {
    repositories {
        google()
        mavenCentral()
    }

    dependencies {
        classpath("com.android.tools.build:gradle:9.3.1")
    }
}

allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

plugins {
    id("com.android.library")
}

android {
    namespace = "dev.telephonykit.telephony_kit"

    compileSdk = 36

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    lint {
        // Fails when Java calls something newer than the phone's Android
        // version without checking SDK_INT first. That crashes the app.
        checkOnly += "NewApi"
    }

    testOptions {
        // Robolectric needs the package's drawables.
        unitTests.isIncludeAndroidResources = true
    }
}

// Java unit tests. Run them from example/android:
//   ./gradlew :telephony_kit:testDebugUnitTest
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
