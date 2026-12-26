plugins {
    bluemap.java
}

dependencies {
    api(libs.flow.math)
    api(libs.gson)
}

val apiDir = rootProject.file("api")
sourceSets.main {
    java.srcDir(apiDir.resolve("src/main/java"))
    resources.srcDir(apiDir.resolve("src/main/resources"))
}

fun apiRevision(vararg args: String) = providers.exec {
    workingDir(apiDir)
    commandLine("git", *args)
}.standardOutput.asText.get().trim()

tasks.processResources {
    val info = mapOf(
        "version" to apiRevision("describe", "--tags", "--always").removePrefix("v"),
        "gitHash" to apiRevision("rev-parse", "HEAD")
    )
    inputs.properties(info)
    filesMatching("de/bluecolored/bluemap/api/version.json") { expand(info) }
}
