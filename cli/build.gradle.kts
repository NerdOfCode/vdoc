plugins { application }

dependencies {
    implementation(project(":interpreter"))
    implementation(project(":renderer"))
    implementation(project(":html"))
    runtimeOnly(libs.slf4j.nop)
    testImplementation(testFixtures(project(":interpreter")))
}

application {
    applicationName = "vdoc"
    mainClass.set("vdoc.cli.Main")
    applicationDefaultJvmArgs = listOf(
        "-Djna.library.path=/opt/homebrew/lib:/usr/local/lib",
        "--enable-native-access=ALL-UNNAMED",
        "-Dprism.lcdtext=false",
        "-Dcom.sun.webkit.useHTTP2Loader=false",
    )
}
