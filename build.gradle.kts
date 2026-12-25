plugins {
    java
    `maven-publish`
    alias(libs.plugins.lavalink)
}

group = "dev.milkeyyy.l3n"
version = System.getenv("VERSION") ?: "0.1.0"

lavalinkPlugin {
    name = "L3N-Plugin"
    apiVersion = libs.versions.lavalink.api
    serverVersion = libs.versions.lavalink.server
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks {
    compileJava {
        options.encoding = "UTF-8"
    }
}

repositories {
    mavenCentral()
    maven(url = "https://maven.lavalink.dev/releases")
}

dependencies {
    testImplementation("dev.arbjerg.lavalink:plugin-api:${libs.versions.lavalink.api.get()}")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
