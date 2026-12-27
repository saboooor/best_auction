plugins {
    kotlin("jvm") version "1.9.24"
    id("com.gradleup.shadow") version "8.3.0"
    id("xyz.jpenilla.run-paper") version "2.3.1"
}

group = "com.hacklab"
version = providers.gradleProperty("releaseVersion").getOrElse("1.2-SNAPSHOT")

repositories {
    mavenCentral()
    maven("https://repo.opencollab.dev/main/") {
        content { includeGroup("org.geysermc.cumulus") }
    }
    maven("https://repo.papermc.io/repository/maven-public/") {
        name = "papermc-repo"
    }
    maven("https://oss.sonatype.org/content/groups/public/") {
        name = "sonatype"
    }
    maven("https://jitpack.io")
}

dependencies {
    testImplementation(kotlin("test"))
    compileOnly("io.papermc.paper:paper-api:1.21.10-R0.1-SNAPSHOT")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8")
    testImplementation("org.geysermc.cumulus:cumulus:1.1.2")
    implementation("org.jetbrains.exposed:exposed-core:0.44.1")
    implementation("org.jetbrains.exposed:exposed-dao:0.44.1")
    implementation("org.jetbrains.exposed:exposed-jdbc:0.44.1")
    implementation("org.jetbrains.exposed:exposed-java-time:0.44.1")
    implementation("org.xerial:sqlite-jdbc:3.44.1.0")
    testImplementation("io.papermc.paper:paper-api:1.21.10-R0.1-SNAPSHOT")
    testImplementation("org.mockito:mockito-core:5.15.2")
}

tasks {
    runServer {
        // Configure the Minecraft version for our task.
        // This is the only required configuration besides applying the plugin.
        // Your plugin's jar (or shadowJar if present) will be used automatically.
        minecraftVersion("1.21.10")
        
        // Download and install dependency plugins
        downloadPlugins {
            // Vault - Economy API
            url("https://github.com/MilkBowl/Vault/releases/download/1.7.3/Vault.jar")
            
            // EssentialsX - Core plugin with economy support
            url("https://github.com/EssentialsX/Essentials/releases/download/2.21.1/EssentialsX-2.21.1.jar")
        }
    }
}

val targetJavaVersion = 21
kotlin {
    jvmToolchain(targetJavaVersion)
    compilerOptions {
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_1_9)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_1_9)
    }
}

tasks.build {
    dependsOn("shadowJar")
}

tasks.processResources {
    val props = mapOf("version" to version)
    inputs.properties(props)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand(props)
    }
}

// Keep the plugin off the harness classpath so Paper loads the packaged classes.
val smokeTest by sourceSets.creating
dependencies {
    add(smokeTest.implementationConfigurationName, kotlin("test-junit"))
    add(smokeTest.implementationConfigurationName, "org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.98.0")
    add(smokeTest.implementationConfigurationName, "io.papermc.paper:paper-api:1.21.10-R0.1-SNAPSHOT")
    // MockBukkit shares the test runner's Kotlin runtime with the plugin class loader.
    add(smokeTest.runtimeOnlyConfigurationName, kotlin("reflect"))
    add(smokeTest.runtimeOnlyConfigurationName, "org.xerial:sqlite-jdbc:3.44.1.0")
}

val pluginSmokeTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Load the shaded plugin in MockBukkit and complete a sale through player commands."
    val jar = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(jar)
    testClassesDirs = smokeTest.output.classesDirs
    classpath = smokeTest.runtimeClasspath
    systemProperty("auction.pluginJar", jar.get().asFile.absolutePath)
}

tasks.check {
    dependsOn(pluginSmokeTest)
}
