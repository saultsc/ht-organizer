import groovy.json.JsonSlurper

plugins {
// Uncomment if you are using IntelliJ.
//  idea
    java
    id("com.azuredoom.hytale-tools") version "1.+"
}


tasks.withType<Javadoc>().configureEach {
    (options as org.gradle.external.javadoc.StandardJavadocDocletOptions).addStringOption("Xdoclint:-missing", "-quiet")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(property("java_version").toString().toInt()))
}

val manifestFile = layout.projectDirectory.file("src/main/resources/manifest.json")
val pluginManifest = JsonSlurper().parseText(providers.fileContents(manifestFile).asText.get()) as Map<*, *>
val pluginGroup = pluginManifest["Group"] as String
group = pluginGroup

val manifestAuthors = (pluginManifest["Authors"] as List<*>?).orEmpty().joinToString(",") { entry ->
    val author = entry as Map<*, *>
    listOf("Name", "Email", "Url").joinToString("|") { field -> author[field]?.toString().orEmpty() }
}

fun manifestDependencyList(field: String): String =
    (pluginManifest[field] as Map<*, *>?).orEmpty().entries.joinToString(",") { (id, version) ->
        "$id=$version"
    }

hytaleTools {
    hytaleVersion = property("hytale_version").toString()
    manifestServerVersion = pluginManifest["ServerVersion"] as String
    manifestGroup = pluginGroup
    modId = property("mod_id").toString()
    modDescription = pluginManifest["Description"] as String
    modUrl = pluginManifest["Website"] as String
    mainClass = pluginManifest["Main"] as String
    modCredits = manifestAuthors
    manifestDependencies = manifestDependencyList("Dependencies")
    manifestOptionalDependencies = manifestDependencyList("OptionalDependencies")
    disabledByDefault = pluginManifest["DisabledByDefault"] as Boolean
    includesPack = pluginManifest["IncludesAssetPack"] as Boolean
    patchline = property("patchline").toString()
    generateAssetsBinary = false
}

repositories {
    mavenCentral()
}

tasks.named<Jar>("jar") {
    archiveBaseName.set(project.name)
    archiveVersion.set(project.property("version").toString())
    from("src/main/licenses/custom-inventory/LICENSE.md") {
        into("META-INF/licenses/custom-inventory")
    }
}

// Uncomment if you are using IntelliJ.
// idea {
//     module {
//         isDownloadSources = true
//         isDownloadJavadoc = true
//     }
// }
