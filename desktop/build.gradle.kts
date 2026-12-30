plugins {
    kotlin("jvm")
    application
}

version = "1.4.0"

kotlin {
    jvmToolchain(17)
    // Only the platform-independent engines. Never package the Android UI, data stores or key.
    sourceSets.main { kotlin.srcDir("../app/src/main/java/ai/flyinput/keyboard/engine") }
}

tasks.processResources {
    from("../app/src/main/assets") {
        include("dict/*.bin", "dictionary-notices.txt")
    }
}

dependencies {
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}

application { mainClass.set("ai.flyinput.desktop.MainKt") }

// One portable, offline executable for both the standalone editor and the Linux IBus worker.
val portableJar by tasks.registering(Jar::class) {
    archiveFileName.set("flyinput.jar")
    manifest.attributes("Main-Class" to application.mainClass.get(), "Multi-Release" to "true",
        "Implementation-Version" to project.version)
    from(sourceSets.main.get().output)
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF", "**/module-info.class", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.assemble { dependsOn(portableJar) }

tasks.register<Exec>("deb") {
    group = "distribution"
    description = "Build the Ubuntu / Debian IBus and desktop app package (no installation)."
    dependsOn(portableJar)
    commandLine("bash", "linux/package.sh", project.version, portableJar.get().archiveFile.get().asFile)
}
