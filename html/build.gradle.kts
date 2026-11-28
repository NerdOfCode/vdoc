val fxVersion = libs.versions.javafx.get()
val fxPlatform = rootProject.extra["fxPlatform"] as String

dependencies {
    api(project(":core"))
    implementation(project(":renderer")) // FxRuntime
    for (m in listOf("web", "media")) implementation("org.openjfx:javafx-$m:$fxVersion:$fxPlatform")
}

tasks.withType<Test>().configureEach {
    // WebKit's legacy loader honors ProxySelector, which is how remote requests are blocked
    systemProperty("com.sun.webkit.useHTTP2Loader", "false")
}

