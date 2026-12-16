repositories {
    // Declaring any repository here replaces the ones the project inherits.
    google()
    mavenCentral()
    maven("https://git.reseam.app/api/packages/reseam/maven") {
        mavenContent { includeGroup("app.reseam") }
    }
}

extension {
    name = "extensions/discord.mpe"
}

android {
    namespace = "app.bliola.extension.discord"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }
}

dependencies {
    compileOnly(project(":extensions:discord:stub"))
    implementation("app.reseam:phoenix-runtime:0.1.4")

    testImplementation(project(":extensions:discord:stub"))
    testImplementation(kotlin("test-junit"))
    // Android has org.json, but unit tests get only stubs of it.
    testImplementation("org.json:json:20240303")
}
