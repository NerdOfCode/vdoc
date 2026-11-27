plugins { `java-test-fixtures` }

dependencies {
    api(project(":core"))
    implementation(libs.opencv)
    implementation(libs.tess4j)
}

tasks.register<JavaExec>("interpretFixtures") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("vdoc.interpreter.InterpretFixtures")
    args(layout.buildDirectory.dir("fixtures").get().asFile.absolutePath)
    systemProperty("jna.library.path", "/opt/homebrew/lib")
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
