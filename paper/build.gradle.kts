plugins {
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

dependencies {
    // Oldest supported API: 1.21.8, as for every new plugin here.
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    implementation(project(":core"))
    testImplementation("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
}

tasks {
    jar {
        archiveFileName = "FeatherMap-${project.version}.jar"
        dependsOn(":core:classes")
        from(project(":core").the<SourceSetContainer>()["main"].output)
    }

    processResources {
        val props = mapOf("version" to project.version)
        inputs.properties(props)
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    runServer {
        minecraftVersion("1.21.8")
    }
}
