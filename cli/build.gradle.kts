plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
}
application { mainClass.set("wasummary.cli.MainKt") }
