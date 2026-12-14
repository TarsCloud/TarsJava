plugins {
    `java-library`
}

description = "Tars HTTP Extension - Spring Boot 4.2 WebMVC HTTP extension for Tars"

dependencies {
    api(project(":spring:tars-spring-boot-starter"))
    api(libs.spring.boot.starter.webmvc)

    implementation(libs.commons.lang)

    testImplementation(libs.junit)
}
