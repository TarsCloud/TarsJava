plugins {
    `java-library`
}

description = "Tars Spring Cloud Starter - Spring Boot 4.2 / Spring Cloud 5.1 integration for Tars"

dependencies {
    api(project(":spring:tars-spring-boot-starter"))
    api(project(":tars-core"))

    api(libs.spring.boot.starter)
    api(libs.eureka.client)
    api(libs.spring.cloud.netflix.eureka.client)
    api(libs.spring.cloud.commons)

    testImplementation(libs.junit)
}
