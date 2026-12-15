plugins {
    `java-library`
}

dependencies {
    testImplementation(platform(mn.micronaut.core.bom))
    testImplementation(projects.micronautDataR2dbc)
    // ahead of the platform, see gradle/libs.versions.toml
    testImplementation(libs.development.micronaut.r2dbc.core)
    testImplementation(mn.micronaut.dev.tck)
    // the reload harness compiles the application under test with the processors on the test classpath
    testImplementation(mn.micronaut.inject.java)
    testImplementation(projects.micronautDataProcessor)

    testImplementation(mnR2dbc.r2dbc.pool)
    testImplementation(mnR2dbc.r2dbc.h2)
    // the SQL schema of an entity is built with the Jackson annotations on the classpath
    testRuntimeOnly(mn.jackson.databind)

    // core defines its development access filter whenever micronaut-http is present, and that filter needs the router;
    // an application with micronaut-http and no router fails to resolve beans in development mode. Remove once core
    // also requires the router for the filter
    testRuntimeOnly(mn.micronaut.router)
    testImplementation(mnTest.junit.jupiter.api)
    testImplementation(mnTest.junit.jupiter.params)
    testRuntimeOnly(mnTest.junit.jupiter.engine)
    testRuntimeOnly(mnTest.junit.platform.launcher)
    testImplementation(mnLogging.logback.classic)
}

tasks.test {
    useJUnitPlatform()
}
