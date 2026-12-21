import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

plugins {
    java
}

fun prop(name: String): String = checkNotNull(providers.gradleProperty(name).orNull) {
    "gradle.properties is missing required property '$name'"
}

val paperVersion: String = prop("paperVersion")
val aspVersion: String = prop("aspVersion")
val tabApiVersion: String = prop("tabApiVersion")
val customNameplatesVersion: String = prop("customNameplatesVersion")
val junitVersion: String = prop("junitVersion")

group = prop("group")
version = prop("version")

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.infernalsuite.com/repository/maven-releases/")
    maven("https://repo.momirealms.net/releases/")
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperVersion")
    compileOnly("com.infernalsuite.asp:api:$aspVersion")
    compileOnly("com.infernalsuite.asp:file-loader:$aspVersion")
    compileOnly("com.github.NEZNAMY:TAB-API:$tabApiVersion")
    compileOnly("net.momirealms:custom-nameplates:$customNameplatesVersion")

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.code.gson:gson:2.11.0")
    testCompileOnly("io.papermc.paper:paper-api:$paperVersion")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:-options", "-parameters"))
}

val buildTime = providers.provider {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'")
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    fmt.format(Date())
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand(
            "version" to version,
            "buildTime" to buildTime.get(),
        )
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.jar {
    archiveBaseName = "HappyGhastWar"
    manifest {
        attributes(
            "Implementation-Title" to "HappyGhastWar",
            "Implementation-Version" to version,
        )
    }
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
}
