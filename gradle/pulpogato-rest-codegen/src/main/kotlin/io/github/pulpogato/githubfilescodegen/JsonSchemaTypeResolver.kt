package io.github.pulpogato.githubfilescodegen

import com.palantir.javapoet.ClassName
import com.palantir.javapoet.ParameterizedTypeName
import com.palantir.javapoet.TypeName
import com.palantir.javapoet.TypeSpec
import io.github.pulpogato.restcodegen.Types
import io.github.pulpogato.restcodegen.ext.pascalCase
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.time.OffsetDateTime

/**
 * Core recursive type resolver for JSON Schema → Java type mapping.
 *
 * Returns a pair of (TypeName for fields, optional TypeSpec if a new type was generated).
 */
object JsonSchemaTypeResolver {
    /**
     * Resolves a JSON Schema node into a Java type.
     *
     * @param ctx The schema context
     * @param name The name to use for any generated class
     * @param node The JSON Schema node
     * @param parentPackage The package to place generated types in
     * @return The resolved Java type, and any newly generated TypeSpec
     */
    fun resolveType(
        ctx: JsonSchemaContext,
        name: String,
        node: JsonNode,
        parentPackage: String,
    ): ResolvedType {
        if (!node.isObject) {
            // Bare value like `true` or `false` (e.g., in additionalProperties)
            return ResolvedType(Types.OBJECT)
        }
        val obj = node as ObjectNode
        return tryResolveRef(ctx, name, obj, parentPackage)
            ?: tryResolvePatternProperties(ctx, name, obj, parentPackage)
            ?: tryResolveOneOf(ctx, name, obj, parentPackage)
            ?: tryResolveAnyOf(ctx, name, obj, parentPackage)
            ?: tryResolveAllOf(ctx, name, obj, parentPackage)
            ?: tryResolveEnum(ctx, name, obj, parentPackage)
            ?: tryResolveConst(obj)
            ?: tryResolveByType(ctx, name, obj, parentPackage)
            ?: tryResolveProperties(ctx, name, obj, parentPackage)
            ?: tryResolveAdditionalProperties(ctx, name, obj, parentPackage)
            ?: ResolvedType(Types.OBJECT)
    }

    private fun tryResolveRef(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val ref = obj[$$"$ref"] ?: return null
        return resolveRefWithSiblings(ctx, name, obj, parentPackage)
            ?: resolveRef(ctx, ref.asString(), parentPackage)
    }

    private fun tryResolvePatternProperties(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val patternProps = obj["patternProperties"]?.takeIf { it.isObject } ?: return null
        return resolvePatternProperties(ctx, name, patternProps as ObjectNode, parentPackage)
    }

    private fun tryResolveOneOf(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val oneOf = obj["oneOf"]?.takeIf { it.isArray } as? ArrayNode? ?: return null
        if (isValidationOnlyOneOf(oneOf) || canUseParentForBooleanValidation(obj, oneOf)) {
            // oneOf is only a validation constraint (e.g., required-field sets); dispatch on the real type instead
            val dispatched =
                tryResolveByType(ctx, name, obj, parentPackage)
                    ?: tryResolveProperties(ctx, name, obj, parentPackage)
            if (dispatched != null) return dispatched
        }
        return resolveOneOf(ctx, name, oneOf, parentPackage, obj)
    }

    private fun tryResolveAnyOf(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val anyOf = obj["anyOf"]?.takeIf { it.isArray } ?: return null
        // When explicit type is "array", treat as typed array regardless of anyOf variants
        val typeNode = obj["type"]
        if (typeNode != null && typeNode.asString() == "array") {
            return resolveByType(ctx, name, "array", obj, parentPackage)
        }
        return resolveAnyOf(ctx, name, anyOf as ArrayNode, parentPackage, obj)
    }

    private fun tryResolveAllOf(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val allOf = obj["allOf"]?.takeIf { it.isArray } ?: return null
        return resolveAllOf(ctx, name, allOf as ArrayNode, parentPackage, obj)
    }

    private fun tryResolveEnum(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val enumNode = obj["enum"]?.takeIf { it.isArray } ?: return null
        return resolveEnum(ctx, name, enumNode as ArrayNode, obj, parentPackage)
    }

    private fun tryResolveConst(obj: ObjectNode): ResolvedType? = if (obj.has("const")) ResolvedType(Types.STRING) else null

    private fun tryResolveByType(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val typeNode = obj["type"] ?: return null
        return if (typeNode.isArray) {
            resolveTypeArrayUnion(ctx, name, typeNode as ArrayNode, obj, parentPackage)
        } else {
            resolveByType(ctx, name, typeNode.asString(), obj, parentPackage)
        }
    }

    private fun tryResolveProperties(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        if (obj["properties"]?.isObject != true) return null
        return resolveObject(ctx, name, obj, parentPackage)
    }

    private fun tryResolveAdditionalProperties(
        ctx: JsonSchemaContext,
        name: String,
        obj: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        val additionalProps = obj["additionalProperties"]?.takeIf { it.isObject } ?: return null
        val valueType = resolveType(ctx.withSchemaStack("additionalProperties"), "${name}Value", additionalProps, parentPackage)
        return ResolvedType(
            ParameterizedTypeName.get(Types.MAP, Types.STRING, valueType.typeName),
            valueType.typeSpec,
        )
    }

    private fun resolveRefWithSiblings(
        ctx: JsonSchemaContext,
        name: String,
        node: ObjectNode,
        parentPackage: String,
    ): ResolvedType? {
        if (!hasTypeAffectingRefSiblings(node)) {
            return null
        }

        val overlayNode = node.deepCopy()
        overlayNode.remove($$"$ref")
        val overlayResolved = resolveType(ctx, name, overlayNode, parentPackage)
        return if (overlayResolved.typeSpec != null || overlayResolved.typeName != Types.OBJECT) {
            overlayResolved
        } else {
            null
        }
    }

    private fun hasTypeAffectingRefSiblings(node: ObjectNode): Boolean {
        val keysThatAffectType =
            setOf(
                "properties",
                "patternProperties",
                "oneOf",
                "anyOf",
                "allOf",
                "type",
                "items",
                "enum",
                "const",
            )
        return node.properties().any { (key, _) -> key in keysThatAffectType }
    }

    internal fun resolveRef(
        ctx: JsonSchemaContext,
        ref: String,
        parentPackage: String,
    ): ResolvedType {
        // e.g. "#/definitions/normalJob"
        val defName = ref.substringAfterLast("/")

        // If already fully resolved, return the known type
        if (defName in ctx.resolvedDefinitions) {
            val alias = ctx.typeAliases[defName]
            if (alias != null) {
                return ResolvedType(alias)
            }
            val registered = ctx.definitionRegistry[defName]
            if (registered != null) {
                return ResolvedType(registered, ctx.generatedTypes[registered.toString()])
            }
        }

        // If pre-registered but not yet resolved
        val registered = ctx.definitionRegistry[defName]
        if (registered != null && defName !in ctx.resolvedDefinitions) {
            // Mark as "being resolved" to detect cycles
            ctx.resolvedDefinitions.add(defName)

            val definitions = ctx.rootSchema["definitions"] ?: return ResolvedType(registered)
            val defNode = definitions[defName] ?: return ResolvedType(registered)

            val resolved =
                resolveType(
                    ctx.withSchemaStack("#", "definitions", defName),
                    defName.pascalCase(),
                    defNode,
                    parentPackage,
                )

            if (resolved.typeName != registered) {
                // This definition resolved to a simple type alias, not a generated class
                ctx.typeAliases[defName] = resolved.typeName
                return resolved
            }
            if (resolved.typeSpec != null) {
                ctx.generatedTypes[registered.toString()] = resolved.typeSpec
                return ResolvedType(registered, resolved.typeSpec)
            }

            // Resolution returned the same ClassName but no typeSpec — possible cycle placeholder
            return ResolvedType(registered)
        }

        // Not pre-registered at all — register and resolve
        val className = ClassName.get(parentPackage, defName.pascalCase())
        ctx.definitionRegistry[defName] = className
        ctx.resolvedDefinitions.add(defName)

        val definitions = ctx.rootSchema["definitions"] ?: return ResolvedType(Types.OBJECT)
        val defNode = definitions[defName] ?: return ResolvedType(Types.OBJECT)

        val resolved =
            resolveType(
                ctx.withSchemaStack("#", "definitions", defName),
                defName.pascalCase(),
                defNode,
                parentPackage,
            )

        if (resolved.typeName != className) {
            ctx.typeAliases[defName] = resolved.typeName
            return resolved
        }
        if (resolved.typeSpec != null) {
            ctx.generatedTypes[className.toString()] = resolved.typeSpec
        }

        return ResolvedType(className, resolved.typeSpec)
    }

    private fun resolvePatternProperties(
        ctx: JsonSchemaContext,
        name: String,
        patternProps: ObjectNode,
        parentPackage: String,
    ): ResolvedType {
        // Take the first (typically only) pattern's value schema
        val entry = patternProps.properties().iterator().next()
        val valueSchema = entry.value

        val valueName = "${name}Value"
        val valueResolved = resolveType(ctx.withSchemaStack("patternProperties", entry.key), valueName, valueSchema, parentPackage)

        val mapType = ParameterizedTypeName.get(Types.MAP, Types.STRING, valueResolved.typeName)
        return ResolvedType(mapType, valueResolved.typeSpec)
    }

    private fun resolveOneOf(
        ctx: JsonSchemaContext,
        name: String,
        oneOf: ArrayNode,
        parentPackage: String,
        parentNode: ObjectNode,
        preserveScalarUnions: Boolean = false,
    ): ResolvedType {
        // Filter out null type elements — they just mean the value is nullable
        val indexedElements =
            oneOf
                .toList()
                .withIndex()
                .filterNot { isMetadataOnlySchemaElement(it.value) }
                .filter {
                    !(it.value.has("type") && it.value["type"].asString() == "null")
                }
        val elements = indexedElements.map { it.value }

        // If only one element remains after filtering nulls, just resolve it
        if (indexedElements.size == 1) {
            val (originalIndex, element) = indexedElements.first()
            return resolveType(ctx.withSchemaStack("oneOf", originalIndex.toString()), name, element, parentPackage)
        }

        if (indexedElements.isEmpty()) {
            return ResolvedType(Types.OBJECT)
        }

        // If this is a validation-only oneOf (e.g., required-field sets), just resolve the parent as object
        if (isValidationOnlyOneOf(elements)) {
            // This is a validation constraint, not a type union
            return ResolvedType(Types.OBJECT)
        }

        // Build union variants
        val variantCandidates =
            indexedElements.mapIndexed { filteredIndex, indexedElement ->
                val element = indexedElement.value
                val elementCtx = ctx.withSchemaStack("oneOf", indexedElement.index.toString())
                val resolved = resolveVariantType(elementCtx, name, element, parentPackage, filteredIndex)
                resolved.typeName to generatedSchemaRef(elementCtx)
            }
        val variants = buildUnionVariants(variantCandidates)

        if (shouldCollapseSimpleOneOf(variants, preserveScalarUnions)) {
            return ResolvedType(Types.OBJECT)
        }

        // If there's only one non-simple variant left, just return it directly
        if (variants.size == 1) {
            return ResolvedType(variants[0].typeName)
        }

        // Map|Map oneOf cannot be deserialized via raw Map.class (value types are erased).
        // Prefer the richer Map value type, matching the old if/then/else merge behavior.
        collapseMapOnlyUnion(ctx, variants)?.let {
            return ResolvedType(it)
        }

        val description = parentNode["description"]?.asString()
        val unionSpec =
            UnionGenerator.generate(
                name,
                variants,
                description,
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        val className = ClassName.get(parentPackage, name)
        ctx.generatedTypes[className.toString()] = unionSpec
        return ResolvedType(className, unionSpec)
    }

    private fun shouldCollapseSimpleOneOf(
        variants: List<UnionGenerator.VariantSpec>,
        preserveScalarUnions: Boolean,
    ): Boolean {
        if (preserveScalarUnions) {
            return false
        }
        if (!variants.all { isSimpleTypeName(it.typeName) }) {
            return false
        }

        val uniqueSimpleTypes = variants.map { it.typeName.toString() }.distinct()
        val hasBoolean = variants.any { it.typeName == Types.BOOLEAN }
        val hasString = variants.any { it.typeName == Types.STRING }
        val hasNumeric =
            variants.any { variant ->
                variant.typeName == Types.INTEGER ||
                    variant.typeName == Types.LONG ||
                    variant.typeName == Types.BIG_DECIMAL
            }
        return !(uniqueSimpleTypes.size == 2 && hasString && (hasBoolean || hasNumeric))
    }

    private fun isValidationOnlyOneOf(oneOf: ArrayNode): Boolean = isValidationOnlyOneOf(oneOf.toList())

    private fun canUseParentForBooleanValidation(
        parent: ObjectNode,
        oneOf: ArrayNode,
    ): Boolean {
        val type = parent["type"] ?: return false
        val properties = parent["properties"] as? ObjectNode ?: return false
        val additionalProperties = parent["additionalProperties"] ?: return false
        val types =
            when {
                type.isString -> listOf(type.asString())
                type.isArray && type.toList().all { it.isString } -> type.toList().map { it.asString() }
                else -> return false
            }
        if ("object" !in types || types.any { it != "object" && it != "null" } || properties.isEmpty || parent["patternProperties"]?.isObject == true) {
            return false
        }
        if (!additionalProperties.isBoolean || additionalProperties.booleanValue() || listOf("then", "else", "allOf", "anyOf").any { parent.has(it) }) {
            return false
        }

        val parentProperties = properties.propertyNames().toSet()
        if (parentProperties.map { it.toSafeFieldName() }.distinct().size != parentProperties.size) {
            return false
        }
        val elements = oneOf.toList()
        return isValidationOnlyOneOf(elements, allowFalse = true) && elements.all { validationPropertiesAreModeled(it, parentProperties) }
    }

    private fun validationPropertiesAreModeled(
        element: JsonNode,
        parentProperties: Set<String>,
    ): Boolean {
        if (isNullOnlySchema(element)) return true
        val propertiesAreModeled = element["properties"]?.propertyNames()?.all { it in parentProperties } != false
        val requiredPropertiesAreModeled = element["required"]?.toList()?.all { it.asString() in parentProperties } != false
        val nestedPropertiesAreModeled = element["anyOf"]?.toList()?.all { validationPropertiesAreModeled(it, parentProperties) } != false
        val negatedPropertiesAreModeled = element["not"]?.let { validationPropertiesAreModeled(it, parentProperties) } != false
        return propertiesAreModeled && requiredPropertiesAreModeled && nestedPropertiesAreModeled && negatedPropertiesAreModeled
    }

    /**
     * True when every oneOf/anyOf branch is a validation constraint rather than a distinct type shape.
     *
     * SchemaStore often encodes mutually-exclusive required fields as oneOf of:
     * - `{ "required": ["uses"] }`
     * - `{ "type": "object", "properties": { "uses": true }, "required": ["uses"] }`
     * - `{ "not": { "properties": { "uses": true }, "required": ["uses"] } }`
     * - `{ "anyOf": [ <validation-only>, ... ] }`
     *
     * Those must not become Java union variants; the parent object's `properties` are the real type.
     */
    private fun isValidationOnlyOneOf(
        elements: List<JsonNode>,
        allowFalse: Boolean = false,
    ): Boolean {
        val constraints = if (allowFalse) elements.filterNot { isNullOnlySchema(it) } else elements
        return constraints.isNotEmpty() && constraints.all { isValidationOnlySchemaElement(it, allowFalse) }
    }

    private fun isNullOnlySchema(element: JsonNode): Boolean {
        val type = element["type"] ?: return false
        return (type.isString && type.asString() == "null") ||
            (type.isArray && !type.isEmpty && type.toList().all { it.isString && it.asString() == "null" })
    }

    private fun isValidationOnlySchemaElement(
        element: JsonNode,
        allowFalse: Boolean,
    ): Boolean {
        if (element !is ObjectNode) {
            return false
        }
        val meaningfulKeys = meaningfulSchemaKeys(element)
        if (meaningfulKeys.isEmpty()) {
            return false
        }

        // Classic: { "required": ["field"] }
        if (meaningfulKeys == setOf("required") && element["required"].isArray) {
            return true
        }

        // Presence marker: { "type": "object", "properties": { "field": true }, "required": ["field"] }
        if (isPresenceMarkerObject(element, meaningfulKeys, allowFalse)) {
            return true
        }

        // Negated presence / required constraint
        if (meaningfulKeys == setOf("not")) {
            val negated = element["not"]
            if (negated !is ObjectNode) {
                return false
            }
            val negatedKeys = meaningfulSchemaKeys(negated)
            return (negatedKeys == setOf("required") && negated["required"].isArray) ||
                isPresenceMarkerObject(negated, negatedKeys, allowFalse)
        }

        // Nested anyOf of validation-only constraints (composite action steps)
        if (meaningfulKeys == setOf("anyOf") && element["anyOf"].isArray) {
            return isValidationOnlyOneOf(element["anyOf"].toList(), allowFalse)
        }

        return false
    }

    /**
     * SchemaStore marks property presence with boolean `true` schemas rather than real type schemas.
     * Those objects are still validation constraints when paired with matching `required`.
     */
    private fun isPresenceMarkerObject(
        obj: ObjectNode,
        meaningfulKeys: Set<String>,
        allowFalse: Boolean,
    ): Boolean {
        val allowedKeys = setOf("type", "properties", "required")
        if (!meaningfulKeys.all { it in allowedKeys }) {
            return false
        }
        if ("properties" !in meaningfulKeys || "required" !in meaningfulKeys) {
            return false
        }
        if ("type" in meaningfulKeys && !(obj["type"].isString && obj["type"].asString() == "object")) {
            return false
        }

        val properties = obj["properties"]
        val required = obj["required"]
        if (!properties.isObject || !required.isArray || required.isEmpty) {
            return false
        }

        val propertyNames = properties.propertyNames().toSet()
        if (propertyNames.isEmpty()) {
            return false
        }
        val allPresenceMarkers =
            properties.properties().all { (_, value) ->
                value.isBoolean && (allowFalse || value.booleanValue())
            }
        return allPresenceMarkers &&
            required.all { entry ->
                entry.isString && entry.asString() in propertyNames
            }
    }

    private val schemaMetadataKeys =
        setOf(
            $$"$comment",
            "description",
            "title",
            "default",
            "examples",
            "example",
            "deprecated",
            "readOnly",
            "writeOnly",
        )

    private fun meaningfulSchemaKeys(obj: ObjectNode): Set<String> = obj.propertyNames().filterNot { it in schemaMetadataKeys }.toSet()

    private fun isMetadataOnlySchemaElement(element: JsonNode): Boolean {
        if (!element.isObject) {
            return false
        }
        val informativeKeys =
            setOf(
                $$"$ref",
                "type",
                "properties",
                "patternProperties",
                "items",
                "additionalItems",
                "additionalProperties",
                "oneOf",
                "anyOf",
                "allOf",
                "enum",
                "const",
                "required",
                "not",
                "if",
                "then",
                "else",
                "dependencies",
                "minItems",
                "maxItems",
                "minLength",
                "maxLength",
                "pattern",
                "minimum",
                "maximum",
                "exclusiveMinimum",
                "exclusiveMaximum",
                "format",
            )
        return element.properties().none { (key, _) -> key in informativeKeys }
    }

    private fun isScalarOnlyOneOf(oneOf: ArrayNode): Boolean =
        isScalarOnlyOneOf(
            oneOf.toList().filter {
                !(it.has("type") && it["type"].asString() == "null")
            },
        )

    private fun isScalarOnlyOneOf(elements: List<JsonNode>): Boolean = elements.isNotEmpty() && elements.all(::isScalarTypeOneOfElement)

    private fun isScalarTypeOneOfElement(element: JsonNode): Boolean {
        if (!element.isObject) {
            return false
        }
        val typeNode = element["type"]
        return !(typeNode == null || !typeNode.isString) &&
            when (typeNode.asString()) {
                "string", "boolean", "number", "integer" -> true
                else -> false
            }
    }

    private fun resolveAnyOf(
        ctx: JsonSchemaContext,
        name: String,
        anyOf: ArrayNode,
        parentPackage: String,
        parentNode: ObjectNode,
    ): ResolvedType {
        val indexedElements =
            anyOf
                .toList()
                .withIndex()
                .filterNot { isMetadataOnlySchemaElement(it.value) }
                .filter {
                    !(it.value.has("type") && it.value["type"].asString() == "null")
                }
        if (indexedElements.isEmpty()) {
            return ResolvedType(Types.OBJECT)
        }

        if (indexedElements.size == 1) {
            val (originalIndex, element) = indexedElements.first()
            return resolveType(ctx.withSchemaStack("anyOf", originalIndex.toString()), name, element, parentPackage)
        }

        val resolvedElements =
            indexedElements.mapIndexed { filteredIndex, indexedElement ->
                val element = indexedElement.value
                val elementCtx = ctx.withSchemaStack("anyOf", indexedElement.index.toString())
                val resolved = resolveVariantType(elementCtx, name, element, parentPackage, filteredIndex)
                element to resolved.typeName
            }
        val resolvedTypes = resolvedElements.map { it.second }.distinct()
        if (resolvedTypes.size == 1) {
            return ResolvedType(resolvedTypes.first())
        }

        // Keep typing for validation-style anyOf (e.g., string + enum-of-string), but
        // preserve polymorphism for mixed-shape anyOf (e.g., runs-on string|array|object).
        if (resolvedElements.all { (element, type) -> isStringLikeAnyOfElement(ctx, element, type) }) {
            return ResolvedType(Types.STRING)
        }

        val variants =
            buildUnionVariants(
                resolvedElements.mapIndexed { filteredIndex, (_, typeName) ->
                    val originalIndex = indexedElements[filteredIndex].index
                    val elementCtx = ctx.withSchemaStack("anyOf", originalIndex.toString())
                    typeName to generatedSchemaRef(elementCtx)
                },
            )

        if (variants.size == 1) {
            return ResolvedType(variants[0].typeName)
        }

        // A single JSON value can only match one scalar shape; SchemaStore often writes
        // boolean|string as anyOf, but ANY_OF + Jackson coercion would set both fields.
        val mode = if (variants.all { isSimpleTypeName(it.typeName) }) "ONE_OF" else "ANY_OF"

        val description = parentNode["description"]?.asString()
        val unionSpec =
            UnionGenerator.generate(
                name,
                variants,
                description,
                mode = mode,
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        val className = ClassName.get(parentPackage, name)
        ctx.generatedTypes[className.toString()] = unionSpec
        return ResolvedType(className, unionSpec)
    }

    private fun resolveAllOf(
        ctx: JsonSchemaContext,
        name: String,
        allOf: ArrayNode,
        parentPackage: String,
        parentNode: ObjectNode,
    ): ResolvedType {
        val mergedProps = mutableListOf<ObjectGenerator.PropertySpec>()
        collectAndMergeObjectProperties(ctx, name, parentNode, parentPackage, mergedProps)
        val singleRef = collectAllOfElementProperties(ctx, name, allOf, parentPackage, mergedProps)
        if (singleRef != null) return singleRef
        if (mergedProps.isEmpty()) return ResolvedType(Types.OBJECT)
        return generateMergedObjectType(ctx, name, parentNode, parentPackage, mergedProps)
    }

    /**
     * Collects properties from an object schema (including if/then/else branches)
     * and merges them into [mergedProps], resolving duplicate names via [mergeProperty].
     */
    private fun collectAndMergeObjectProperties(
        ctx: JsonSchemaContext,
        name: String,
        node: ObjectNode,
        parentPackage: String,
        mergedProps: MutableList<ObjectGenerator.PropertySpec>,
    ) {
        val properties = node["properties"]
        if (properties != null && properties.isObject) {
            (properties as ObjectNode).properties().forEach { (propName, propSchema) ->
                mergeProperty(ctx, name, parentPackage, mergedProps, propName, propSchema, ctx.withSchemaStack("properties", propName))
            }
        }
        val conditionalProps = mutableListOf<Pair<ObjectNode, List<String>>>()
        gatherConditionalProperties(node, conditionalProps)
        conditionalProps.forEach { (propsNode, pathPrefix) ->
            propsNode.properties().forEach { (propName, propSchema) ->
                mergeProperty(ctx, name, parentPackage, mergedProps, propName, propSchema, ctx.withSchemaStack(*pathPrefix.toTypedArray(), propName))
            }
        }
    }

    /** Returns a [ResolvedType] only when allOf contains exactly one bare `$ref` and no merged properties yet. */
    private fun collectAllOfElementProperties(
        ctx: JsonSchemaContext,
        name: String,
        allOf: ArrayNode,
        parentPackage: String,
        mergedProps: MutableList<ObjectGenerator.PropertySpec>,
    ): ResolvedType? {
        allOf.forEachIndexed { index, element ->
            if (element is ObjectNode) {
                val props = element["properties"]
                if (props != null && props.isObject) {
                    (props as ObjectNode).properties().forEach { (propName, propSchema) ->
                        mergeProperty(
                            ctx,
                            name,
                            parentPackage,
                            mergedProps,
                            propName,
                            propSchema,
                            ctx.withSchemaStack("allOf", index.toString(), "properties", propName),
                        )
                    }
                }
                collectAllOfBranchProperties(ctx, name, element, index, parentPackage, mergedProps)
            }
            if (element.has($$"$ref")) {
                val resolved = resolveType(ctx.withSchemaStack("allOf", index.toString()), name, element, parentPackage)
                if (mergedProps.isEmpty() && allOf.size() == 1) return resolved
            }
        }
        return null
    }

    private fun collectAllOfBranchProperties(
        ctx: JsonSchemaContext,
        name: String,
        element: ObjectNode,
        allOfIndex: Int,
        parentPackage: String,
        mergedProps: MutableList<ObjectGenerator.PropertySpec>,
    ) {
        listOf("then", "else").forEach { branch ->
            val branchNode = element[branch]
            if (branchNode != null && branchNode.isObject) {
                val branchProps = branchNode["properties"]
                if (branchProps != null && branchProps.isObject) {
                    (branchProps as ObjectNode).properties().forEach { (propName, propSchema) ->
                        mergeProperty(
                            ctx,
                            name,
                            parentPackage,
                            mergedProps,
                            propName,
                            propSchema,
                            ctx.withSchemaStack("allOf", allOfIndex.toString(), branch, "properties", propName),
                        )
                    }
                }
            }
        }
    }

    private fun mergeProperty(
        ctx: JsonSchemaContext,
        name: String,
        parentPackage: String,
        mergedProps: MutableList<ObjectGenerator.PropertySpec>,
        propName: String,
        propSchema: JsonNode,
        propCtx: JsonSchemaContext,
    ) {
        val propResolved = resolveType(propCtx, "${name}${propName.pascalCase()}", propSchema, parentPackage)
        val propDescription = propSchema["description"]?.asString()
        val existingIndex = mergedProps.indexOfFirst { it.jsonName == propName }
        if (existingIndex < 0) {
            mergedProps.add(
                ObjectGenerator.PropertySpec(
                    propName,
                    propResolved.typeName,
                    propDescription,
                    generatedSchemaRef(propCtx),
                ),
            )
        } else {
            val existing = mergedProps[existingIndex]
            val mergedType =
                mergeDuplicatePropertyType(
                    ctx,
                    name,
                    propName,
                    existing.typeName,
                    propResolved.typeName,
                    parentPackage,
                    existing.description ?: propDescription,
                )
            mergedProps[existingIndex] =
                ObjectGenerator.PropertySpec(
                    propName,
                    mergedType,
                    existing.description ?: propDescription,
                    existing.schemaRef,
                )
        }
    }

    private fun generateMergedObjectType(
        ctx: JsonSchemaContext,
        name: String,
        parentNode: ObjectNode,
        parentPackage: String,
        mergedProps: List<ObjectGenerator.PropertySpec>,
    ): ResolvedType {
        val description = parentNode["description"]?.asString()
        val spec =
            ObjectGenerator.generate(
                name,
                mergedProps,
                description,
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        val className = ClassName.get(parentPackage, name)
        ctx.generatedTypes[className.toString()] = spec
        return ResolvedType(className, spec)
    }

    private fun resolveEnum(
        ctx: JsonSchemaContext,
        name: String,
        enumNode: ArrayNode,
        parentNode: ObjectNode,
        parentPackage: String,
    ): ResolvedType {
        val values = enumNode.toList().map { it.asString() }
        val description = parentNode["description"]?.asString()
        val spec =
            EnumGenerator.generate(
                name,
                values,
                description,
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        val className = ClassName.get(parentPackage, name)
        ctx.generatedTypes[className.toString()] = spec
        return ResolvedType(className, spec)
    }

    private fun resolveTypeArrayUnion(
        ctx: JsonSchemaContext,
        name: String,
        typeArray: ArrayNode,
        node: ObjectNode,
        parentPackage: String,
    ): ResolvedType {
        val schemaTypes =
            typeArray
                .mapNotNull { typeNode -> if (typeNode.isString) typeNode.asString() else null }
                .filter { schemaType -> schemaType != "null" }
                .distinct()

        if (schemaTypes.isEmpty()) {
            return ResolvedType(Types.OBJECT)
        }

        if (schemaTypes.size == 1) {
            return resolveByType(ctx, name, schemaTypes.first(), node, parentPackage)
        }

        val variantCandidates =
            schemaTypes.mapIndexed { index, schemaType ->
                val variantCtx = ctx.withSchemaStack("type", index.toString())
                val variantName =
                    when (schemaType) {
                        "array", "object" -> "${name}Variant$index"
                        else -> name
                    }
                val resolved = resolveByType(variantCtx, variantName, schemaType, node, parentPackage)
                resolved.typeName to generatedSchemaRef(variantCtx)
            }
        val variants = buildUnionVariants(variantCandidates)

        if (variants.size == 1) {
            return ResolvedType(variants.first().typeName)
        }

        val description = node["description"]?.asString()
        val unionSpec =
            UnionGenerator.generate(
                name,
                variants,
                description,
                mode = "ONE_OF",
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        val className = ClassName.get(parentPackage, name)
        ctx.generatedTypes[className.toString()] = unionSpec
        return ResolvedType(className, unionSpec)
    }

    private fun resolveVariantType(
        ctx: JsonSchemaContext,
        name: String,
        element: JsonNode,
        parentPackage: String,
        variantIndex: Int,
    ): ResolvedType {
        fun shouldReturnName(): Boolean =
            element.has($$"$ref") || (element.has("type") && (!(element["type"].asString() == "object" && element.has("properties"))))

        val variantName = if (shouldReturnName()) name else "${name}Variant$variantIndex"
        return resolveType(ctx, variantName, element, parentPackage)
    }

    private fun resolveByType(
        ctx: JsonSchemaContext,
        name: String,
        type: String,
        node: ObjectNode,
        parentPackage: String,
    ): ResolvedType =
        when (type) {
            "string" if node["format"]?.asString() == "date-time" -> ResolvedType(ClassName.get(OffsetDateTime::class.java))
            "string" -> ResolvedType(Types.STRING)
            "integer" if node["format"]?.asString() == "int32" -> ResolvedType(Types.INTEGER)
            "integer" -> ResolvedType(Types.LONG)
            "number" -> ResolvedType(Types.BIG_DECIMAL)
            "boolean" -> ResolvedType(Types.BOOLEAN)
            "array" -> resolveArray(ctx, name, node, parentPackage)
            "object" -> resolveObject(ctx, name, node, parentPackage)
            else -> ResolvedType(Types.OBJECT)
        }

    private fun resolveArray(
        ctx: JsonSchemaContext,
        name: String,
        node: ObjectNode,
        parentPackage: String,
    ): ResolvedType {
        val itemSchema = extractArrayItemSchema(node)
        if (itemSchema != null) {
            val itemName = name.removeSuffix("s").removeSuffix("S").ifEmpty { "${name}Item" }
            val itemResolved =
                if (itemSchema is ObjectNode) {
                    val itemOneOf = itemSchema["oneOf"]
                    if (itemOneOf != null && itemOneOf.isArray && isScalarOnlyOneOf(itemOneOf as ArrayNode)) {
                        resolveOneOf(
                            ctx.withSchemaStack("items"),
                            itemName,
                            itemOneOf,
                            parentPackage,
                            itemSchema,
                            preserveScalarUnions = true,
                        )
                    } else {
                        resolveType(ctx.withSchemaStack("items"), itemName, itemSchema, parentPackage)
                    }
                } else {
                    resolveType(ctx.withSchemaStack("items"), itemName, itemSchema, parentPackage)
                }
            val listType = ParameterizedTypeName.get(Types.LIST, itemResolved.typeName)
            return ResolvedType(listType, itemResolved.typeSpec)
        }
        return ResolvedType(ParameterizedTypeName.get(Types.LIST, Types.OBJECT))
    }

    private fun extractArrayItemSchema(node: ObjectNode): JsonNode? {
        val directItems = node["items"]
        if (directItems != null) {
            return normalizeItemsNode(directItems, node["additionalItems"])
        }

        val anyOf = node["anyOf"]
        if (anyOf != null && anyOf.isArray) {
            anyOf.forEach { element ->
                if (element is ObjectNode) {
                    val normalized = normalizeItemsNode(element["items"], element["additionalItems"])
                    if (normalized != null) {
                        return normalized
                    }
                }
            }
        }

        return null
    }

    private fun normalizeItemsNode(
        itemsNode: JsonNode?,
        additionalItemsNode: JsonNode?,
    ): JsonNode? {
        if (itemsNode == null) {
            return if (additionalItemsNode != null && additionalItemsNode.isObject) additionalItemsNode else null
        }
        if (itemsNode.isArray) {
            val tupleItems = itemsNode as ArrayNode
            if (tupleItems.size() > 0) {
                return tupleItems[0]
            }
            return if (additionalItemsNode != null && additionalItemsNode.isObject) additionalItemsNode else null
        }
        return itemsNode
    }

    private fun resolveObject(
        ctx: JsonSchemaContext,
        name: String,
        node: ObjectNode,
        parentPackage: String,
    ): ResolvedType {
        val properties = node["properties"]

        // Object with additionalProperties and no fixed properties → Map<String, T>
        if ((properties == null || !properties.isObject || properties.isEmpty) && node.has("additionalProperties")) {
            val additionalProps = node["additionalProperties"]
            if (additionalProps.isObject) {
                val valueType = resolveType(ctx.withSchemaStack("additionalProperties"), "${name}Value", additionalProps, parentPackage)
                return ResolvedType(
                    ParameterizedTypeName.get(Types.MAP, Types.STRING, valueType.typeName),
                    valueType.typeSpec,
                )
            }
            if (additionalProps.isBoolean && additionalProps.asBoolean()) {
                return ResolvedType(ParameterizedTypeName.get(Types.MAP, Types.STRING, Types.OBJECT))
            }
        }

        // Object with patternProperties → Map
        val patternProps = node["patternProperties"]
        if (patternProps != null && patternProps.isObject) {
            return resolvePatternProperties(ctx, name, patternProps as ObjectNode, parentPackage)
        }

        if (properties == null || !properties.isObject) {
            // Empty object → Map<String, Object>
            return ResolvedType(ParameterizedTypeName.get(Types.MAP, Types.STRING, Types.OBJECT))
        }

        val propSpecs = mutableListOf<ObjectGenerator.PropertySpec>()
        collectAndMergeObjectProperties(ctx, name, node, parentPackage, propSpecs)
        return generateMergedObjectType(ctx, name, node, parentPackage, propSpecs)
    }

    /**
     * Gathers properties from if/then/else branches and adds their property nodes to the list.
     */
    private fun gatherConditionalProperties(
        node: ObjectNode,
        propertyNodes: MutableList<Pair<ObjectNode, List<String>>>,
    ) {
        listOf("then", "else").forEach { branch ->
            val branchNode = node[branch]
            if (branchNode != null && branchNode.isObject) {
                val branchProps = branchNode["properties"]
                if (branchProps != null && branchProps.isObject) {
                    val branchPropsObj = branchProps as ObjectNode
                    // For each property in the branch, check if it has actual schema content
                    propertyNodes.add(branchPropsObj to listOf(branch, "properties"))
                }
            }
        }
    }

    private fun mergeDuplicatePropertyType(
        ctx: JsonSchemaContext,
        ownerTypeName: String,
        propertyName: String,
        existingType: TypeName,
        newType: TypeName,
        parentPackage: String,
        description: String?,
    ): TypeName {
        if (existingType.toString() == newType.toString()) {
            return existingType
        }
        if (existingType == Types.OBJECT) {
            return newType
        }
        if (newType == Types.OBJECT) {
            return existingType
        }
        if (
            existingType is ParameterizedTypeName &&
            newType is ParameterizedTypeName &&
            existingType.rawType() == newType.rawType()
        ) {
            return choosePreferredParameterizedType(ctx, existingType, newType)
        }

        val unionSimpleName = "${ownerTypeName}${propertyName.pascalCase()}"
        val unionClass = ClassName.get(parentPackage, unionSimpleName)
        val existingUnionSpec = ctx.generatedTypes[unionClass.toString()]

        val candidateTypes = mutableListOf<TypeName>()
        if (existingType == unionClass && existingUnionSpec != null) {
            existingUnionSpec.fieldSpecs().forEach { fieldSpec -> candidateTypes.add(fieldSpec.type()) }
        } else {
            candidateTypes.add(existingType)
        }
        candidateTypes.add(newType)

        val variants = buildUnionVariants(candidateTypes, generatedSchemaRef(ctx))
        if (variants.size == 1) {
            return variants.first().typeName
        }

        val unionSpec =
            UnionGenerator.generate(
                unionSimpleName,
                variants,
                description,
                mode = "ONE_OF",
                schemaRef = generatedSchemaRef(ctx),
                sourceFile = generatedSourceFile(ctx),
            )
        ctx.generatedTypes[unionClass.toString()] = unionSpec
        return unionClass
    }

    /**
     * When every oneOf variant is `Map<String, SomeObject>`, collapse to a single Map using the
     * richer value type. Fancy deserializers only see raw `Map.class`, so a Map|Map union would
     * lose value typing and always pick the first variant.
     */
    private fun collapseMapOnlyUnion(
        ctx: JsonSchemaContext,
        variants: List<UnionGenerator.VariantSpec>,
    ): TypeName? {
        if (variants.size < 2) {
            return null
        }
        val mapTypes =
            variants.map { it.typeName }.filterIsInstance<ParameterizedTypeName>().takeIf { filtered ->
                filtered.size == variants.size &&
                    filtered.all {
                        it.rawType() == Types.MAP && it.typeArguments().size >= 2
                    }
            } ?: return null

        var preferred = mapTypes.first()
        for (candidate in mapTypes.drop(1)) {
            val chosen = choosePreferredParameterizedType(ctx, preferred, candidate)
            preferred = chosen as? ParameterizedTypeName ?: return null
        }
        return preferred
    }

    private fun choosePreferredParameterizedType(
        ctx: JsonSchemaContext,
        existingType: ParameterizedTypeName,
        newType: ParameterizedTypeName,
    ): TypeName {
        if (existingType.rawType() != Types.MAP || newType.rawType() != Types.MAP) {
            return existingType
        }
        if (existingType.typeArguments().size < 2 || newType.typeArguments().size < 2) {
            return existingType
        }

        val existingValueType = existingType.typeArguments()[1]
        val newValueType = newType.typeArguments()[1]
        if (existingValueType !is ClassName || newValueType !is ClassName) {
            return existingType
        }

        val existingSpec = ctx.generatedTypes[existingValueType.toString()]
        val newSpec = ctx.generatedTypes[newValueType.toString()]
        if (existingSpec == null || newSpec == null) {
            return existingType
        }

        return if (newSpec.fieldSpecs().size > existingSpec.fieldSpecs().size) newType else existingType
    }

    private fun buildUnionVariants(
        typeNames: List<TypeName>,
        schemaRef: String,
    ): List<UnionGenerator.VariantSpec> = buildUnionVariants(typeNames.map { it to schemaRef })

    private fun buildUnionVariants(candidates: List<Pair<TypeName, String>>): List<UnionGenerator.VariantSpec> {
        val variants = mutableListOf<UnionGenerator.VariantSpec>()
        val seenTypeNames = mutableSetOf<String>()
        val usedFieldNameCounts = mutableMapOf<String, Int>()

        candidates.forEach { (typeName, schemaRef) ->
            val typeKey = typeName.toString()
            if (!seenTypeNames.add(typeKey)) {
                return@forEach
            }

            val baseFieldName = typeNameToFieldName(typeName)
            val nextCount = usedFieldNameCounts.getOrDefault(baseFieldName, 0) + 1
            usedFieldNameCounts[baseFieldName] = nextCount
            val fieldName =
                if (nextCount == 1) {
                    baseFieldName
                } else {
                    "${baseFieldName}Variant$nextCount"
                }
            variants.add(UnionGenerator.VariantSpec(fieldName, typeName, schemaRef))
        }

        return variants
    }

    private fun generatedSchemaRef(ctx: JsonSchemaContext): String = ctx.getSchemaStackRef()

    private fun generatedSourceFile(ctx: JsonSchemaContext): String = ctx.sourceFile

    private fun typeNameToFieldName(typeName: TypeName): String {
        val rawName =
            when (typeName) {
                is ClassName -> typeName.simpleName()
                is ParameterizedTypeName -> typeName.rawType().simpleName()
                else -> typeName.toString().substringAfterLast(".")
            }
        return rawName.toSafeFieldName()
    }

    private fun isSimpleTypeName(typeName: TypeName): Boolean =
        typeName == Types.STRING ||
            typeName == Types.BOOLEAN ||
            typeName == Types.INTEGER ||
            typeName == Types.LONG ||
            typeName == Types.BIG_DECIMAL ||
            typeName == Types.OBJECT

    private fun isStringLikeAnyOfElement(
        ctx: JsonSchemaContext,
        element: JsonNode,
        typeName: TypeName,
    ): Boolean {
        if (typeName == Types.STRING) {
            return true
        }

        if (!element.isObject) {
            return false
        }

        val obj = element as ObjectNode
        val typeNode = obj["type"]
        if (typeNode != null && typeNode.isString && typeNode.asString() == "string") {
            return true
        }
        if (obj.has("enum")) {
            return typeNode == null || (typeNode.isString && typeNode.asString() == "string")
        }

        val ref = obj[$$"$ref"]
        if (ref != null) {
            val defName = ref.asString().substringAfterLast("/")
            val definitions = ctx.rootSchema["definitions"]
            if (definitions != null && definitions.isObject) {
                val refNode = definitions[defName]
                if (refNode != null) {
                    return isStringLikeAnyOfElement(ctx, refNode, typeName)
                }
            }
        }

        return false
    }

    data class ResolvedType(
        val typeName: TypeName,
        val typeSpec: TypeSpec? = null,
    )
}