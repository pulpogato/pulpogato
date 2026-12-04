package io.github.pulpogato.githubfilescodegen

import com.palantir.javapoet.ClassName
import io.github.pulpogato.restcodegen.Types
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class JsonSchemaTypeResolverTest {
    @ParameterizedTest
    @CsvSource("true, false", "false, false", "true, true", "false, true")
    fun `boolean property constraints preserve the parent object types`(
        allowOtherFields: Boolean,
        nullable: Boolean,
    ) {
        val nullableBranch = if (nullable) ", { \"type\": \"null\" }" else ""
        val parentType = if (nullable) """["object", "null"]""" else """"object""""
        val schema =
            """
            {
              "type": $parentType,
              "additionalProperties": false,
              "properties": {
                "run": { "type": "string" },
                "shell": { "type": "string", "enum": ["bash", "pwsh"] },
                "uses": { "type": "string" },
                "with": { "type": "object", "additionalProperties": { "type": "string" } },
                "working-directory": { "type": "string" },
                "continue-on-error": { "type": "boolean" }
              },
              "oneOf": [
                {
                  "type": "object",
                  "properties": { "run": true, "shell": true, "uses": $allowOtherFields, "with": $allowOtherFields },
                  "required": ["run", "shell"]
                },
                {
                  "type": "object",
                  "properties": { "run": $allowOtherFields, "shell": $allowOtherFields, "uses": true, "working-directory": $allowOtherFields },
                  "required": ["uses"]
                }$nullableBranch
              ]
            }
            """.trimIndent()
        val ctx = context(schema)

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "RunsCompositeStep", ctx.rootSchema, "com.example")
        val typeSpec = requireNotNull(resolved.typeSpec)

        assertThat(typeSpec.fieldSpecs().map { it.name() })
            .containsExactly("run", "shell", "uses", "with", "workingDirectory", "continueOnError")
        val fields = typeSpec.fieldSpecs().associate { it.name() to it.type() }
        assertThat(fields["run"]).isEqualTo(Types.STRING)
        assertThat(fields["shell"]).isEqualTo(ClassName.get("com.example", "RunsCompositeStepShell"))
        assertThat(fields["continueOnError"]).isEqualTo(Types.BOOLEAN)
        assertThat(ctx.generatedTypes["com.example.RunsCompositeStepShell"]!!.enumConstants().keys)
            .containsExactly("BASH", "PWSH")
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["{\"type\":[\"null\"]}", "{\"anyOf\":[{\"required\":[\"run\"]},{\"type\":\"null\"}]}", "{\"type\":\"null\",\"required\":[\"extra\"]}"],
    )
    fun `nullable validation alternatives preserve parent accessors`(alternative: String) {
        val ctx =
            context(
                """
                {
                  "type": ["object", "null"],
                  "additionalProperties": false,
                  "properties": { "run": { "type": "string" }, "uses": { "type": "string" } },
                  "oneOf": [
                    { "properties": { "run": true, "uses": false }, "required": ["run"] },
                    $alternative
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(Types.STRING, Types.STRING)
    }

    @ParameterizedTest
    @ValueSource(strings = ["allOf", "anyOf"])
    fun `composed parents retain the existing union path`(composition: String) {
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "additionalProperties": false,
                  "properties": { "run": true, "uses": { "type": "string" } },
                  "$composition": [{ "properties": { "run": { "type": "string" } } }],
                  "oneOf": [
                    { "properties": { "run": true, "uses": false }, "required": ["run"] },
                    { "properties": { "run": false, "uses": true }, "required": ["uses"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "StepVariant0"), ClassName.get("com.example", "StepVariant1"))
    }

    @Test
    fun `colliding parent field names retain the existing union path`() {
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "additionalProperties": false,
                  "properties": { "foo-bar": { "type": "string" }, "fooBar": { "type": "string" }, "flag": { "type": "boolean" } },
                  "oneOf": [
                    { "properties": { "foo-bar": true, "flag": false }, "required": ["foo-bar"] },
                    { "properties": { "fooBar": true }, "required": ["fooBar"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Value", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "ValueVariant0"), ClassName.get("com.example", "ValueVariant1"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["then", "else"])
    fun `conditional parent refinements retain the existing union path`(branch: String) {
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "additionalProperties": false,
                  "properties": { "run": { "type": "string" }, "uses": { "type": "string" } },
                  "if": { "required": ["run"] },
                  "$branch": { "properties": { "run": { "type": "string", "enum": ["echo", "exit"] } } },
                  "oneOf": [
                    { "properties": { "run": true, "uses": false }, "required": ["run"] },
                    { "properties": { "run": false, "uses": true }, "required": ["uses"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "StepVariant0"), ClassName.get("com.example", "StepVariant1"))
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `branches missing from the parent retain their existing union types`(booleanConstraints: Boolean) {
        val propertySchema = if (booleanConstraints) "true" else """{ "type": "string" }"""
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "properties": { "name": { "type": "string" } },
                  "oneOf": [
                    { "properties": { "run": $propertySchema, "uses": false }, "required": ["run"] },
                    { "properties": { "run": false, "uses": $propertySchema }, "required": ["uses"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        assertThat(resolved.typeSpec!!.fieldSpecs().map { it.type().toString() })
            .containsExactly("com.example.StepVariant0", "com.example.StepVariant1")
        val runField = ctx.generatedTypes["com.example.StepVariant0"]!!.fieldSpecs().single { it.name() == "run" }
        val usesField = ctx.generatedTypes["com.example.StepVariant1"]!!.fieldSpecs().single { it.name() == "uses" }
        val expectedType = if (booleanConstraints) Types.OBJECT else Types.STRING
        assertThat(runField.type()).isEqualTo(expectedType)
        assertThat(usesField.type()).isEqualTo(expectedType)
    }

    @Test
    fun `conditional-only field types retain their existing union representation`() {
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "properties": { "name": { "type": "string" } },
                  "if": { "properties": { "name": { "const": "run" } }, "required": ["name"] },
                  "then": { "properties": { "run": { "type": "string" } } },
                  "else": { "properties": { "uses": { "type": "string" } } },
                  "oneOf": [
                    { "properties": { "run": true, "uses": false }, "required": ["run"] },
                    { "properties": { "run": false, "uses": true }, "required": ["uses"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "StepVariant0"), ClassName.get("com.example", "StepVariant1"))
    }

    @Test
    fun `required-only alternatives preserve typed maps`() {
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "additionalProperties": { "type": "string" },
                  "oneOf": [{ "required": ["a"] }, { "required": ["b"] }]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Values", ctx.rootSchema, "com.example")

        assertThat(resolved.typeName.toString()).isEqualTo("java.util.Map<java.lang.String, java.lang.String>")
    }

    @Test
    fun `validation constraints preserve multi-type parent unions`() {
        val ctx =
            context(
                """
                {
                  "type": ["object", "string"],
                  "properties": { "name": { "type": "string" } },
                  "oneOf": [{ "required": ["name"] }, { "not": { "required": ["name"] } }]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Value", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "ValueVariant0"), Types.STRING)
    }

    @Test
    fun `validation constraints without an object type preserve non-object values`() {
        val ctx =
            context(
                """
                {
                  "oneOf": [
                    { "properties": { "x": true }, "required": ["x"] },
                    { "not": { "required": ["x"] } }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Value", ctx.rootSchema, "com.example")

        assertThat(resolved.typeName).isEqualTo(Types.OBJECT)
        assertThat(resolved.typeSpec).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["true", "{\"type\":\"integer\"}", "unspecified"])
    fun `open objects retain the existing union path`(additionalProperties: String) {
        val additionalPropertiesDeclaration =
            if (additionalProperties == "unspecified") "" else """"additionalProperties": $additionalProperties,"""
        val ctx =
            context(
                """
                {
                  "type": "object",
                  $additionalPropertiesDeclaration
                  "properties": { "a": { "type": "string" }, "b": { "type": "string" } },
                  "oneOf": [
                    { "properties": { "a": true, "b": false }, "required": ["a"] },
                    { "not": { "required": ["a"] } }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Value", ctx.rootSchema, "com.example")

        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(ClassName.get("com.example", "ValueVariant0"), Types.OBJECT)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `unmodeled false and negated property names retain the union path`(negated: Boolean) {
        val firstBranch =
            if (negated) {
                """{ "not": { "properties": { "run": true, "extra": false }, "required": ["run"] } }"""
            } else {
                """{ "properties": { "run": true, "uses": false, "extra": false }, "required": ["run"] }"""
            }
        val ctx =
            context(
                """
                {
                  "type": "object",
                  "additionalProperties": false,
                  "properties": { "run": { "type": "string" }, "uses": { "type": "string" } },
                  "oneOf": [
                    $firstBranch,
                    { "properties": { "run": false, "uses": true }, "required": ["uses"] }
                  ]
                }
                """.trimIndent(),
            )

        val resolved = JsonSchemaTypeResolver.resolveType(ctx, "Step", ctx.rootSchema, "com.example")

        val firstType = if (negated) Types.OBJECT else ClassName.get("com.example", "StepVariant0")
        assertThat(requireNotNull(resolved.typeSpec).fieldSpecs().map { it.type() })
            .containsExactly(firstType, ClassName.get("com.example", "StepVariant1"))
    }

    private fun context(schema: String) = JsonSchemaContext(JsonMapper().readTree(schema) as ObjectNode, "github-action.json")
}