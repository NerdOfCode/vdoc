val fxVersion = libs.versions.javafx.get()
val fxPlatform = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    when {
        os.contains("mac") -> if (arm) "mac-aarch64" else "mac"
        os.contains("win") -> "win"
        else -> if (arm) "linux-aarch64" else "linux"
    }
}

dependencies {
    api(project(":core"))
    for (m in listOf("base", "graphics", "controls", "swing")) {
        api("org.openjfx:javafx-$m:$fxVersion:$fxPlatform")
    }
}
