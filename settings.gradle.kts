pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "market-signal-dashboard"

include("market")
include("eth")
include("btc")
include("web-app")
