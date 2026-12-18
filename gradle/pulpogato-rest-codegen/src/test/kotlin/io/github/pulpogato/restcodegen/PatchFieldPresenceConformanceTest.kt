package io.github.pulpogato.restcodegen

import io.github.pulpogato.restcodegen.conformance.PatchFieldPresenceState
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PatchFieldPresenceConformanceTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `generated PATCH requests preserve owner presence when archived changes`() {
        val cases = PatchFieldPresenceState.stream().use { states -> states.filter { it.stage() == 3 }.toList() }
        val inputs = listOf("Missing", "JsonNull", "Object").flatMap { owner -> listOf(owner to false, owner to true) }
        assertThat(cases.map { it.input() to it.archived() }).containsExactlyInAnyOrderElementsOf(inputs)

        val directory = generatorFixture(tempDir, "patch-field-presence")
        directory.resolve("schema.json").writeText(fixtureResource("schema.json"))
        directory.resolve("build.gradle").appendText("\n" + fixtureResource("build.gradle"))
        directory.resolve("gradle").mkdir()
        File(checkNotNull(System.getProperty("patchFixture.catalog"))).copyTo(directory.resolve("gradle/libs.versions.toml"))
        val commonSources = checkNotNull(System.getProperty("patchFixture.commonSources"))
        directory.resolve("gradle.properties").writeText("commonSources=${File(commonSources).invariantSeparatorsPath}\n")
        directory.resolve("src/test/java").mkdirs()
        directory.resolve("src/test/java/PatchFieldPresenceTest.java").writeText(fixtureResource("PatchFieldPresenceTest.java"))
        directory.resolve("src/test/resources").mkdirs()
        directory.resolve("src/test/resources/patch-field-presence.csv").writeText(
            cases.joinToString("\n", postfix = "\n") { state ->
                "${state.input()},${state.archived()},${state.output()},${state.editedArchived()}"
            },
        )

        assertThat(runGeneratorFixture(directory, "test").task(":test")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
    }

    private fun fixtureResource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/patch-field-presence/$name")).bufferedReader().use { it.readText() }
}