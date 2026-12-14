// Parent module for examples
description = "Tars Examples - Example projects demonstrating Tars usage"

// This is just a parent module, no source code
tasks.withType<Jar> {
    enabled = false
}

tasks.withType<Javadoc> {
    enabled = false
}

subprojects {
    // Examples should not be published
    tasks.withType<PublishToMavenRepository> {
        enabled = false
    }
    tasks.withType<PublishToMavenLocal> {
        enabled = false
    }
}
