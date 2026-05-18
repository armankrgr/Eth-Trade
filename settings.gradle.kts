pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "market-signal-dashboard"

include("market")
include("ai-advisor")
include("eth")
include("btc")
include("web-app")
