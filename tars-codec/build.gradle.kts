plugins {
    `java-library`
}

description = "Standalone TARS binary codec for Java, Kotlin and Android"

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
}

sourceSets.main {
    java.srcDir("src/shared/java")
}

dependencies {
    testImplementation(libs.junit)
}

sourceSets.test {
    java.srcDir(rootProject.file("tars-codec/src/sharedTest/java"))
}

publishing.publications.named<MavenPublication>("mavenJava") {
    pom.description.set(project.description)
}
