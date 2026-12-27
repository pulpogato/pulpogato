package io.github.pulpogato.restcodegen

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

class GeneratorFunctionalTest {
    @TempDir
    lateinit var tempDir: File

    @ParameterizedTest
    @ValueSource(strings = ["type", "owner", "schema"])
    fun `should ignore nested deletions in missing objects before adding an enum`(missing: String) {
        val directory = generatorFixture(tempDir, "missing-$missing")
        val schemaName = if (missing == "schema") "account" else "thing"
        if (missing == "type") {
            val schema = File(directory, "schema.json")
            schema.writeText(
                schema.readText().replace(
                    """"name":{"type":"string"}""",
                    """"owner":{"type":"object","properties":{"login":{"type":"string"}}}""",
                ),
            )
        }
        File(directory, "common/owner.del.schema.json").writeText(
            """{"components":{"schemas":{"$schemaName":{"properties":{"owner":{"properties":{"type":{"enum":null}}}}}}}}""",
        )

        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        val generated = File(directory, "build/main/com/example/rest/schemas/${schemaName.replaceFirstChar { it.uppercase() }}.java")
        if (missing == "schema") {
            assertThat(generated).doesNotExist()
        } else {
            assertThat(generated.readText()).doesNotContain("getType()")
            if (missing == "owner") assertThat(generated.readText()).doesNotContain("class Owner")
        }

        File(directory, "common/owner.schema.json").writeText(
            """{"components":{"schemas":{"$schemaName":{"type":"object","properties":{"owner":{"type":"object","properties":{"type":{"type":"string","enum":["User","enterprise",null]}}}}}}}}""",
        )

        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(generated.readText()).contains("""ENTERPRISE("enterprise")""", """USER("User")""", """NULL("null")""")
    }

    @Test
    fun `should validate nested property sources independently of top level names`() {
        val directory = generatorFixture(tempDir, "owner-id")
        val schema = File(directory, "schema.json")
        schema.writeText(
            schema.readText().replace(
                """"name":{"type":"string"}""",
                """"owner":{"type":"object","properties":{"login":{"type":"string"}}}""",
            ),
        )
        File(directory, "common/a-id.schema.json").writeText(
            """{"components":{"schemas":{"thing":{"properties":{"id":{"type":"integer"}}}}}}""",
        )
        File(directory, "common/b-owner-id.schema.json").writeText(
            """{"components":{"schemas":{"thing":{"properties":{"owner":{"properties":{"id":{"type":"integer"}}}}}}}}""",
        )

        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(File(directory, "build/main/com/example/rest/schemas/Thing.java").readText())
            .contains("""sourceFile = "a-id.schema.json"""", """schemaRef = "#/components/schemas/thing/properties/owner/properties/id"""")
    }

    @Test
    fun `should replace a nested owner enum without losing sibling properties`() {
        val directory = generatorFixture(tempDir, "nested-owner")
        val schema = File(directory, "schema.json")
        schema.writeText(
            schema.readText().replace(
                """"name":{"type":"string"}""",
                """"owner":{"type":"object","properties":{"login":{"type":"string"},"type":{"type":"string","enum":["Organization","Bot","User"]}}}""",
            ),
        )
        File(directory, "common/owner.del.schema.json").writeText(
            """{"components":{"schemas":{"thing":{"properties":{"owner":{"properties":{"type":{"enum":null}}}}}}}}""",
        )
        File(directory, "common/owner.schema.json").writeText(
            """{"components":{"schemas":{"thing":{"properties":{"owner":{"properties":{"type":{"enum":["Organization","Bot","User","enterprise"]}}}}}}}}""",
        )

        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        val generated = File(directory, "build/main/com/example/rest/schemas/Thing.java").readText()
        assertThat(generated).contains("""ENTERPRISE("enterprise")""", """ORGANIZATION("Organization")""", """BOT("Bot")""", """USER("User")""")
        assertThat(generated).contains("String login")
    }

    @Test
    fun `generation reuses configuration and removes stale outputs after schema changes`() {
        val directory = generatorFixture(tempDir, "project")
        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        val second = runGeneratorFixture(directory)
        assertThat(second.output).contains("Reusing configuration cache")
        assertThat(second.task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.UP_TO_DATE)
        assertThat(File(directory, "build/main/com/example/rest/api/RestClients.java").readText())
            .contains("RedirectExchangeFunction", "getThingsApi")
        assertThat(File(directory, "build/main/com/example/rest/webhooks/WebhookHeaders.java").readText())
            .contains("class WebhookHeaders")

        val staleFiles =
            listOf("build/main/Obsolete.java", "build/test/java/ObsoleteTest.java", "build/test/resources/obsolete.json")
                .map { File(directory, it).apply { writeText("stale") } }
        val schema = File(directory, "schema.json")
        val originalSchema = schema.readText()
        val updatedSchema = originalSchema.replace(""""name":{"type":"string"}""", """"renamed":{"type":"string"}""")
        assertThat(updatedSchema).isNotEqualTo(originalSchema)
        schema.writeText(updatedSchema)
        assertThat(runGeneratorFixture(directory).task(":generateFixture")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
        staleFiles.forEach { assertThat(it).doesNotExist() }
        assertThat(File(directory, "build/main/com/example/rest/schemas/Thing.java").readText()).contains("renamed")
    }
}

internal fun generatorFixture(
    tempDir: File,
    name: String,
    cases: List<String> = emptyList(),
): File {
    val directory = File(tempDir, name).apply { mkdirs() }
    val includes = cases.joinToString("\n") { "include '$it'" }
    File(directory, "settings.gradle").writeText(
        """
        rootProject.name = 'codegen-fixture'
        buildCache { local { directory = file('${File(tempDir, "cache").invariantSeparatorsPath}') } }
        """.trimIndent() + "\n" + includes,
    )
    if (cases.isEmpty()) {
        writeGeneratorProject(directory)
    } else {
        cases.forEach { writeGeneratorProject(directory.resolve(it)) }
    }
    return directory
}

private fun writeGeneratorProject(directory: File) {
    File(directory, "common").mkdirs()
    File(directory, "module").mkdirs()
    File(directory, "build.gradle").writeText(
        """
        import io.github.pulpogato.restcodegen.GenerateJavaTask
        plugins { id 'io.github.pulpogato.rest-codegen' }
        tasks.register('generateFixture', GenerateJavaTask) {
            schema = objects.property(File).value(file('schema.json'))
            packageName = objects.property(String).value('com.example')
            mainDir = objects.property(File).value(file('build/main'))
            testDir = objects.property(File).value(file('build/test/java'))
            testResourcesDir = objects.property(File).value(file('build/test/resources'))
            rootProjectDir.set(layout.projectDirectory.asFile)
            projectDir.set(layout.projectDirectory.asFile)
            commonResourcesDir.set(file('common'))
            moduleResourcesDir.set(file('module'))
        }
        """.trimIndent(),
    )
    File(directory, "schema.json").writeText(
        $$"""
        {
          "openapi":"3.1.0", "info":{"title":"Fixture","version":"1"},
          "tags":[{"name":"things","description":"Things"}],
          "paths":{"/things":{"get":{"operationId":"things/get","tags":["things"],
            "responses":{"200":{"description":"OK","content":{"application/json":{
              "schema":{"$ref":"#/components/schemas/thing"}}}}}}}},
          "webhooks":{"thing":{"post":{"operationId":"webhooks/thing", "parameters":[],
            "x-github":{"subcategory":"thing"},
            "requestBody":{"content":{"application/json":{"schema":{"$ref":"#/components/schemas/thing"}}}},
            "responses":{"200":{"description":"OK"}}}}},
          "components":{"schemas":{"thing":{"type":"object","properties":{"name":{"type":"string"}}}}}
        }
        """.trimIndent(),
    )
}

internal fun runGeneratorFixture(
    directory: File,
    task: String = "generateFixture",
) = GradleRunner
    .create()
    .withProjectDir(directory)
    .withPluginClasspath()
    .withArguments(
        buildList {
            addAll(listOf(task, "--build-cache", "--configuration-cache", "--no-scan", "--no-watch-fs", "--max-workers=2"))
            if (java.lang.Boolean.getBoolean("generatorFixture.offline")) add("--offline")
        },
    ).build()