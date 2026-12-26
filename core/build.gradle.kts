plugins {
    bluemap.java
}

dependencies {
    api ( "de.bluecolored:bluemap-api" )

    api ( libs.aircompressor )
    api ( libs.bluenbt )
    api ( libs.caffeine ) {
        exclude ( group = "org.jspecify", module = "jspecify" )
    }
    api ( libs.commons.dbcp2 ) {
        exclude ( group = "jakarta.transaction", module = "jakarta.transaction-api" )
    }
    api ( libs.configurate.hocon ) {
        exclude ( group = "org.jspecify", module = "jspecify" )
    }
    api ( libs.configurate.gson ) {
        exclude ( group = "org.jspecify", module = "jspecify" )
    }
    api ( libs.lz4 )
}

tasks.register("zipResourceExtensions", type = Zip::class) {
    from(fileTree("src/main/resourceExtensions"))
    archiveFileName = "resourceExtensions.zip"
    destinationDirectory = file("src/main/resources/de/bluecolored/bluemap/")
}

tasks.processResources {
    dependsOn("zipResourceExtensions")
    val buildInfo = mapOf(
        "version" to project.version,
        "gitHash" to gitHash() + if (gitClean()) "" else " (dirty)",
    )
    inputs.properties(buildInfo)

    from("src/main/resources") {
        include("de/bluecolored/bluemap/version.json")
        duplicatesStrategy = DuplicatesStrategy.INCLUDE

        expand(buildInfo)
    }
}

tasks.getByName("sourcesJar") {
    dependsOn("zipResourceExtensions")
}

tasks.test {
    // Include the optional vanilla comparison in Gradle's up-to-date checks.
    providers.environmentVariable("MINECRAFT_CLIENT_JAR").orNull?.let {
        inputs.file(it)
        inputs.dir("src/main/resourceExtensions")
    }
    outputs.dir(layout.buildDirectory.dir("surface-test"))
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            groupId = project.group.toString()
            artifactId = "bluemap-${project.name}"
            version = project.version.toString()

            from(components["java"])

            versionMapping {
                usage("java-api") {
                    fromResolutionResult()
                }
            }
        }
    }
}
