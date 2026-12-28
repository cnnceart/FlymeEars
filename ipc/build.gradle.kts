plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.cnnceart.flymeears.ipc"
    compileSdk = 37

    defaultConfig {
        minSdk = 31
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(project(":core"))
    testImplementation("junit:junit:4.13.2")
}
