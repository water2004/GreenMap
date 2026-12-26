logger.lifecycle("""
## Building BlueMap ...
Java: ${System.getProperty("java.version")}
JVM: ${System.getProperty("java.vm.version")} (${System.getProperty("java.vendor")})
Arch: ${System.getProperty("os.arch")} 
""")

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven ("https://maven.fabricmc.net/" )
    }
}

rootProject.name = "bluemap"

// Compile the same API sources for Java 21. The API's standalone build targets Java 25.
include(":bluemap-api")
project(":bluemap-api").projectDir = file("gradle/bluemap-api")

include(":core")
include(":common")

include(":fabric")
project(":fabric").projectDir = file("implementations/fabric")
