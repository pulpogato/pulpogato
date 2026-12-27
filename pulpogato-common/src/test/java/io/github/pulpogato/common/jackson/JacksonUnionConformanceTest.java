package io.github.pulpogato.common.jackson;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.pulpogato.common.Mode;
import io.github.pulpogato.common.jackson.FancyDeserializerSupport.SettableField;
import io.github.rahulsom.formal.support.StateTable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JacksonUnionConformanceTest {
    static class Union {
        Object value;
    }

    static class Alpha {
        public String alpha;
        public String common;
    }

    static class Beta {
        public String beta;
        public String common;
    }

    static class Jackson2Strict extends Jackson2FancyDeserializer<Union> {
        Jackson2Strict(boolean wildcard) {
            super(Union.class, Union::new, Mode.ONE_OF, wildcard ? wildcardFields() : twoBranchFields());
        }
    }

    static class Jackson3Strict extends Jackson3FancyDeserializer<Union> {
        Jackson3Strict(boolean wildcard) {
            super(Union.class, Union::new, Mode.ONE_OF, wildcard ? wildcardFields() : twoBranchFields());
        }
    }

    static class Jackson2Lenient extends Jackson2LenientFancyDeserializer<Union> {
        Jackson2Lenient(boolean wildcard) {
            super(Union.class, Union::new, Mode.ONE_OF, lenientFields(wildcard));
        }
    }

    static class Jackson3Lenient extends Jackson3LenientFancyDeserializer<Union> {
        Jackson3Lenient(boolean wildcard) {
            super(Union.class, Union::new, Mode.ONE_OF, lenientFields(wildcard));
        }
    }

    @Test
    void bothJacksonVersionsFollowTheAlloyDecisionTable() throws Exception {
        var rows = StateTable.read(
                Path.of(System.getProperty("formal.alloy.exportDirectory"), "JacksonUnion.states.tsv"),
                List.of("scenario", "strictChoice", "lenientChoice"));
        assertThat(rows).hasSize(9);

        for (var row : rows) {
            var scenario = scenario(row.get("scenario"));
            var json = json(scenario);
            var wildcard = wildcardAvailable(scenario);
            var expectedStrict = expectedType(row.get("strictChoice"));
            var jackson2Strict = readJackson2(json, new Jackson2Strict(wildcard));
            var jackson3Strict = readJackson3(json, new Jackson3Strict(wildcard));
            assertSelected(jackson2Strict, expectedStrict, scenario + "/Jackson2/strict");
            assertSelected(jackson3Strict, expectedStrict, scenario + "/Jackson3/strict");

            if (scenario.startsWith("Lenient")) {
                var expectedLenient = expectedType(row.get("lenientChoice"));
                assertSelected(
                        readJackson2(json, new Jackson2Lenient(wildcard)),
                        expectedLenient,
                        scenario + "/Jackson2/lenient");
                assertSelected(
                        readJackson3(json, new Jackson3Lenient(wildcard)),
                        expectedLenient,
                        scenario + "/Jackson3/lenient");
            }
        }
    }

    private static String scenario(String atom) {
        return List.of(
                        "StrictBothSuccess",
                        "StrictSecondOnly",
                        "StrictWildcardOnly",
                        "StrictNoMatch",
                        "LenientHigherScore",
                        "LenientTieBreak",
                        "LenientUnknownKeyFallback",
                        "LenientFallbackIneligible",
                        "LenientSpecificBeforeWildcard")
                .stream()
                .filter(atom::endsWith)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unexpected Alloy case: " + atom));
    }

    private static String json(String scenario) {
        return switch (scenario) {
            case "StrictBothSuccess", "LenientSpecificBeforeWildcard" -> "{}";
            case "StrictSecondOnly" -> "{\"beta\":\"B\"}";
            case "StrictWildcardOnly", "StrictNoMatch", "LenientFallbackIneligible" -> "{\"unknown\":true}";
            case "LenientHigherScore" -> "{\"beta\":\"B\",\"common\":\"C\",\"unknown\":true}";
            case "LenientTieBreak" -> "{\"common\":\"C\",\"unknown\":true}";
            case "LenientUnknownKeyFallback" -> "{\"alpha\":\"A\",\"unknown\":true}";
            default -> throw new IllegalArgumentException("Unexpected Jackson fixture: " + scenario);
        };
    }

    private static boolean wildcardAvailable(String scenario) {
        return scenario.equals("StrictBothSuccess")
                || scenario.equals("StrictSecondOnly")
                || scenario.equals("StrictWildcardOnly")
                || scenario.equals("LenientUnknownKeyFallback")
                || scenario.equals("LenientFallbackIneligible")
                || scenario.equals("LenientSpecificBeforeWildcard");
    }

    private static Class<?> expectedType(String choice) {
        return switch (choice) {
            case "FirstChoice" -> Alpha.class;
            case "SecondChoice" -> Beta.class;
            case "WildcardChoice" -> java.util.Map.class;
            case "NoChoice" -> null;
            default -> throw new IllegalArgumentException("Unexpected Alloy choice: " + choice);
        };
    }

    private static void assertSelected(Union result, Class<?> expected, String description) {
        if (expected == null) {
            assertThat(result.value).as(description).isNull();
        } else {
            assertThat(result.value).as(description).isInstanceOf(expected);
        }
    }

    private static Union readJackson2(String json, com.fasterxml.jackson.databind.JsonDeserializer<Union> deserializer)
            throws Exception {
        var module = new com.fasterxml.jackson.databind.module.SimpleModule();
        module.addDeserializer(Union.class, deserializer);
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(module)
                .readValue(json, Union.class);
    }

    private static Union readJackson3(String json, tools.jackson.databind.ValueDeserializer<Union> deserializer) {
        var module = new tools.jackson.databind.module.SimpleModule();
        module.addDeserializer(Union.class, deserializer);
        return tools.jackson.databind.json.JsonMapper.builder()
                .addModule(module)
                .build()
                .readValue(json, Union.class);
    }

    private static List<SettableField<Union, ?>> twoBranchFields() {
        return List.of(
                new SettableField<Union, Alpha>(Alpha.class, (target, value) -> target.value = value),
                new SettableField<Union, Beta>(Beta.class, (target, value) -> target.value = value));
    }

    private static List<SettableField<Union, ?>> wildcardFields() {
        var fields = new ArrayList<>(twoBranchFields());
        fields.add(new SettableField<Union, Object>(Object.class, (target, value) -> target.value = value));
        return fields;
    }

    private static List<SettableField<Union, ?>> lenientFields(boolean wildcard) {
        var fields = new ArrayList<SettableField<Union, ?>>();
        if (wildcard) {
            fields.add(new SettableField<Union, Object>(Object.class, (target, value) -> target.value = value));
        }
        fields.addAll(twoBranchFields());
        return fields;
    }
}
