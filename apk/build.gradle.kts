plugins {
    id("com.android.application") version "8.9.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false
}

val kotlinFormatter by configurations.creating {
    attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED)) }
}

dependencies { kotlinFormatter("com.facebook:ktfmt:0.64") }

val kotlinSources =
    fileTree("app/src") { include("**/*.kt") }
        .plus(files("build.gradle.kts", "settings.gradle.kts", "app/build.gradle.kts"))

fun registerKotlinFormatTask(taskName: String, checkOnly: Boolean) =
    tasks.register<JavaExec>(taskName) {
        group = "verification"
        description = if (checkOnly) "Check Kotlin formatting" else "Format Kotlin source"
        classpath = kotlinFormatter
        mainClass.set("com.facebook.ktfmt.cli.Main")
        args("--kotlinlang-style")
        if (checkOnly) args("--dry-run", "--set-exit-if-changed")
        args(kotlinSources.files.sortedBy { it.path }.map { it.path })
    }

registerKotlinFormatTask("formatKotlin", false)

registerKotlinFormatTask("checkKotlinFormat", true)
