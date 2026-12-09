import java.util.zip.ZipFile

// CS host agent: a tiny java agent the game is started with (-javaagent) that lifts the LAN player limit of the
// integrated server to the host's setting and, on 26.x, reports Open-to-LAN publish/unpublish on stdout.
// Java 8 bytecode (Minecraft 1.16 still runs on Java 8); ASM is shaded and relocated so it never clashes with the
// ASM that Fabric / Forge put on the classpath.
plugins {
    `java-library`
    id("com.gradleup.shadow")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
tasks.withType<JavaCompile>().configureEach { options.release.set(8); options.encoding = "UTF-8" }

dependencies {
    implementation("org.ow2.asm:asm:9.11.1")
    implementation("org.ow2.asm:asm-tree:9.11.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.test { useJUnit(); maxHeapSize = "256m" }

tasks.jar { archiveClassifier.set("thin") }

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    archiveBaseName.set("cs-host-agent")
    archiveClassifier.set("")
    archiveVersion.set("")
    relocate("org.objectweb.asm", "pro.cslauncher.hostagent.shaded.asm")
    exclude("module-info.class", "META-INF/versions/**", "META-INF/maven/**")
    manifest {
        attributes(
            "Premain-Class" to "pro.cslauncher.hostagent.HostAgent",
            "Can-Retransform-Classes" to "false",
            "Implementation-Title" to "CS Launcher Pro host agent",
        )
    }
    // An unrelocated ASM inside the agent would sit on the system class path next to Fabric's copy and stop the game.
    doLast {
        val jar = archiveFile.get().asFile
        ZipFile(jar).use { z ->
            val leaked = z.entries().asSequence().map { it.name }.filter { it.startsWith("org/objectweb/asm/") }.toList()
            check(leaked.isEmpty()) { "cs-host-agent.jar leaks unrelocated ASM: ${leaked.take(3)}" }
            check(z.getEntry("pro/cslauncher/hostagent/shaded/asm/ClassReader.class") != null) { "relocated ASM missing from cs-host-agent.jar" }
        }
    }
}
tasks.named("assemble") { dependsOn("shadowJar") }
