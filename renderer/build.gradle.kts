val fxVersion = libs.versions.javafx.get()
val fxPlatform = rootProject.extra["fxPlatform"] as String

dependencies {
    api(project(":core"))
    for (m in listOf("base", "graphics", "controls", "swing")) {
        api("org.openjfx:javafx-$m:$fxVersion:$fxPlatform")
    }
}
