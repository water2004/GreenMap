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

includeBuild("api")

include(":core")
include(":common")

include(":fabric")
project(":fabric").projectDir = file("implementations/fabric")
