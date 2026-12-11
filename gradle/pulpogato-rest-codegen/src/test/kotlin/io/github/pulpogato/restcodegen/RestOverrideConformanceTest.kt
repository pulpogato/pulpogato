package io.github.pulpogato.restcodegen

import io.github.rahulsom.formal.support.StateTable
import io.github.rahulsom.formal.support.TlcStates
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class RestOverrideConformanceTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `generated Java agrees with the REST override models`() {
        val inputColumns = listOf("base", "deletion", "addition")
        val columns = inputColumns + listOf("result", "login")
        val tla =
            TlcStates
                .read(export("tlaplus", "dump"), columns + "stage")
                .filter { it.getValue("stage") == "2" }
        val alloy = StateTable.read(export("alloy", "tsv"), columns)
        val allium = StateTable.read(export("allium", "tsv"), columns)

        val expectedInputs =
            listOf("MissingOwner", "MissingType", "PlainType", "OldEnum").flatMap { base ->
                listOf("Keep", "Delete").flatMap { deletion ->
                    listOf("Skip", "Add").map { addition -> listOf(base, deletion, addition) }
                }
            }
        mapOf("TLA+" to tla, "Alloy" to alloy, "Allium" to allium).forEach { (model, rows) ->
            assertThat(rows.map { row -> inputColumns.map(row::getValue) })
                .describedAs("%s input coverage", model)
                .containsExactlyInAnyOrderElementsOf(expectedInputs)
        }
        val expected = tla.map { row -> columns.map(row::getValue) }
        assertThat(alloy.map { row -> columns.map(row::getValue) })
            .describedAs("Alloy results")
            .containsExactlyInAnyOrderElementsOf(expected)
        assertThat(allium.map { row -> columns.map(row::getValue) })
            .describedAs("Allium results")
            .containsExactlyInAnyOrderElementsOf(expected)

        val cases =
            tla.flatMap { row ->
                val split = OverrideCase(row, "common/z-delete", "module/a-add", "split")
                if (row.getValue("deletion") == "Delete" && row.getValue("addition") == "Add") {
                    val reversed = row + ("result" to "PlainType")
                    val sameDirectory =
                        if (row.getValue("base") == "OldEnum") {
                            listOf(
                                OverrideCase(row, "common/a-delete", "common/z-add", "common"),
                                OverrideCase(row, "module/a-delete", "module/z-add", "variant"),
                            )
                        } else {
                            emptyList()
                        }
                    listOf(
                        split,
                        OverrideCase(reversed, "module/a-delete", "common/z-add", "split-reversed"),
                        OverrideCase(reversed, "common/z-delete", "common/a-add", "common-reversed"),
                        OverrideCase(reversed, "module/z-delete", "module/a-add", "variant-reversed"),
                    ) + sameDirectory
                } else {
                    listOf(split)
                }
            }
        val build = generatorFixture(tempDir, "rest-override-conformance", cases.map { it.name })
        cases.forEach { writeOverrides(build.resolve(it.name), it) }
        val generated = runGeneratorFixture(build)
        cases.forEach {
            assertThat(generated.task(":${it.name}:generateFixture")?.outcome)
                .describedAs(it.name)
                .isEqualTo(TaskOutcome.SUCCESS)
            assertGeneratedJava(build.resolve(it.name), it)
        }
    }

    private data class OverrideCase(
        val row: Map<String, String>,
        val deleteFile: String,
        val addFile: String,
        val placement: String,
    ) {
        val name = listOf(row.getValue("base"), row.getValue("deletion"), row.getValue("addition"), placement).joinToString("-")
    }

    private fun export(
        language: String,
        extension: String,
    ): Path = Path.of(checkNotNull(System.getProperty("formal.$language.exportDirectory")), "RestOverrides.states.$extension")

    private fun writeOverrides(
        directory: File,
        case: OverrideCase,
    ) {
        val base = case.row.getValue("base")
        val deletion = case.row.getValue("deletion")
        val addition = case.row.getValue("addition")
        val type =
            when (base) {
                "MissingOwner", "MissingType" -> ""
                "PlainType" -> ""","type":{"type":"string"}"""
                "OldEnum" -> ""","type":{"type":"string","enum":["User","Bot"]}"""
                else -> error("Unexpected base shape $base")
            }
        if (base != "MissingOwner") {
            val schema = File(directory, "schema.json")
            schema.writeText(
                schema.readText().replace(
                    """"name":{"type":"string"}""",
                    """"owner":{"type":"object","properties":{"login":{"type":"string"}$type}}""",
                ),
            )
        }

        // Exercise filename ordering independently of the order in which the fixture writes files.
        if (addition == "Add") {
            writeOwnerOverride(
                directory,
                case.addFile,
                """{"type":"object","properties":{"type":{"type":"string","enum":["User","enterprise",null]}}}""",
            )
        }
        if (deletion == "Delete") {
            writeOwnerOverride(directory, case.deleteFile, """{"properties":{"type":{"enum":null}}}""")
        }
    }

    private fun assertGeneratedJava(
        directory: File,
        case: OverrideCase,
    ) {
        val row = case.row
        val generated = File(directory, "build/main/com/example/rest/schemas/Thing.java")
        val java = assertThat(generated.readText()).describedAs(case.name)
        if (row.getValue("login").lowercase().toBooleanStrict()) {
            java.contains("String login")
        } else {
            java.doesNotContain("String login")
        }
        when (val result = row.getValue("result")) {
            "MissingOwner" -> {
                java.doesNotContain(" owner;", "getOwner()", "class Owner", "getType()")
            }

            "MissingType" -> {
                java.contains("class Owner").doesNotContain("getType()")
            }

            "PlainType" -> {
                java.contains("String type").doesNotContain("USER(\"User\")")
            }

            "OldEnum" -> {
                java.contains("USER(\"User\")", "BOT(\"Bot\")").doesNotContain("ENTERPRISE(\"enterprise\")")
            }

            "NewEnum" -> {
                java
                    .contains(
                        "USER(\"User\")",
                        "ENTERPRISE(\"enterprise\")",
                        "NULL(\"null\")",
                        "#/components/schemas/thing/properties/owner/properties/type",
                    ).doesNotContain("BOT(\"Bot\")")
            }

            else -> {
                error("Unexpected result shape $result")
            }
        }
    }

    private fun writeOwnerOverride(
        directory: File,
        path: String,
        owner: String,
    ) {
        File(directory, "$path.schema.json").writeText(
            """{"components":{"schemas":{"thing":{"properties":{"owner":$owner}}}}}""",
        )
    }
}