plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("org.graalvm.buildtools:native-gradle-plugin:${libs.versions.graalvm.native.get()}")
}
