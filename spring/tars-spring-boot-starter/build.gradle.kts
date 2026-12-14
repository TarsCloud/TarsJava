plugins {
    `java-library`
}

description = "Tars Spring Boot Starter - Spring Boot 4.2 Native AOT starter for Tars"

dependencies {
    api(project(":tars-core"))
    api(project(":tars-netty"))

    api(libs.spring.boot.starter)
    api(libs.spring.boot.autoconfigure)

    compileOnly(libs.spring.boot.starter.webmvc)
    compileOnly(libs.spring.boot.configuration.processor)
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
