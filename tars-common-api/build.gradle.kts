plugins {
    `java-library`
}

description = "Tars Common API"

dependencies {
    api(libs.guava)
    api(libs.netty.all)
    api(libs.gson)
    api(libs.jsr305)

    implementation(libs.assertj.core)
    testImplementation(libs.junit)
}

// Publish the same field codecs with the existing Netty stream ABI. The
// standalone artifact supplies alternative stream implementations for Android.
sourceSets.main {
    java.srcDir(rootProject.file("tars-codec/src/shared/java"))
}

sourceSets.test {
    java.srcDir(rootProject.file("tars-codec/src/sharedTest/java"))
}
