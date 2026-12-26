import net.fabricmc.loom.task.RemapJarTask

plugins {
    bluemap.implementation
    bluemap.modrinth
    bluemap.curseforge
    alias ( libs.plugins.loom )
}

val supportedMinecraftVersions = listOf(
    "1.21.1"
)

val minecraftVersion = "1.21.1"
val fabricLoaderVersion = "0.17.2"
val fabricApiVersion = "0.116.7+1.21.1"

val shadowInclude: Configuration = configurations.create("shadowInclude")
configurations.api.get().extendsFrom(shadowInclude)

dependencies {

    shadowInclude ( project( ":common" ) ) {
        exclude ( group = "com.google.code.gson", module = "gson" )
    }

    minecraft ("com.mojang:minecraft:${minecraftVersion}")
    mappings ("net.fabricmc:yarn:1.21.1+build.3:v2")
    modImplementation ("net.fabricmc:fabric-loader:${fabricLoaderVersion}")
    modCompileOnly (libs.fabric.permissions) { isTransitive = false }
    modImplementation ("net.fabricmc.fabric-api:fabric-api:${fabricApiVersion}")

    shadowInclude ( libs.bluecommands.brigadier ) {
        exclude ( group = "com.mojang", module = "brigadier" )
    }
    shadowInclude ( libs.adventure.gson ) {
        exclude ( group = "com.google.code.gson", module = "gson" )
    }

    // jarInJar
    include ( libs.flow.math )
    include ( libs.bluenbt )

}

tasks.shadowJar {
    exclude("META-INF/services/net.kyori.adventure*", "META-INF/services/org.spongepowered.configurate*")
    configurations = listOf(shadowInclude)

    // exclude jarInJar
    dependencies {
        exclude( dependency ( libs.flow.math.get() ) )
        exclude( dependency ( libs.bluenbt.get() ) )
    }

    // adventure
    relocate ("net.kyori", "de.bluecolored.shadow.adventure")

    // airlift
    relocate ("io.airlift", "de.bluecolored.shadow.airlift")

    // caffeine
    relocate ("com.github.benmanes.caffeine", "de.bluecolored.shadow.caffeine")
    relocate ("org.checkerframework", "de.bluecolored.shadow.checkerframework")
    relocate ("com.google.errorprone", "de.bluecolored.shadow.errorprone")

    // dbcp2
    relocate ("org.apache.commons", "de.bluecolored.shadow.apache.commons")

    // configurate
    relocate ("org.spongepowered.configurate", "de.bluecolored.shadow.configurate")
    relocate ("com.typesafe.config", "de.bluecolored.shadow.typesafe.config")
    relocate ("io.leangen.geantyref", "de.bluecolored.shadow.geantyref")

    // lz4
    relocate ("net.jpountz", "de.bluecolored.shadow.jpountz")

    // bstats
    relocate ("org.bstats", "de.bluecolored.shadow.bstats")

}

tasks.withType(ProcessResources::class).configureEach {
    val replacements = mapOf(
        "version" to project.version,
        "fabric_loader_version" to fabricLoaderVersion,
        "java_version" to java.toolchain.languageVersion.get()
    )
    inputs.properties(replacements)
    filesMatching(listOf(
        "fabric.mod.json",
    )) { expand(replacements) }
}

// Use Loom's configured task so the two include dependencies are nested in the release.
val remappedShadowJar = tasks.named<RemapJarTask>("remapJar") {
    dependsOn(tasks.shadowJar)
    archiveFileName = "${project.name}-${project.version}-shadow-remapped.jar"
    inputFile = tasks.shadowJar.flatMap { it.archiveFile }
    addNestedDependencies = true
}

tasks.getByName<CopyFileTask>("release") {
    dependsOn(remappedShadowJar)
    inputFile = remappedShadowJar.flatMap { it.archiveFile }
}

modrinth {
    gameVersions.addAll(supportedMinecraftVersions)
    dependencies { required.project("P7dR8mSH") } // Fabric API
}

curseforgeBlueMap {
    modLoaderGameVersion("fabric")
    supportedMinecraftVersions.forEach {
        minecraftGameVersion(it)
    }
    artifacts.named("main") {
        relations {
            requiredDependency("fabric-api")
        }
    }
}
