import static org.assertj.core.api.Assertions.assertThat;

import com.example.rest.api.ThingsApi.UpdateRequestBody;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import tools.jackson.databind.json.JsonMapper;

class PatchFieldPresenceTest {
    @ParameterizedTest
    @CsvFileSource(resources = "/patch-field-presence.csv")
    void jackson2PreservesOwner(String input, boolean archived, String output, boolean editedArchived) throws Exception {
        var mapper = new ObjectMapper();
        var request = mapper.readValue(json(input, archived), UpdateRequestBody.class);
        var updated = request.toBuilder().archived(!request.getArchived()).build();

        assertThat(mapper.readTree(mapper.writeValueAsString(updated)))
                .isEqualTo(mapper.readTree(json(output, editedArchived)));
    }

    @ParameterizedTest
    @CsvFileSource(resources = "/patch-field-presence.csv")
    void jackson3PreservesOwner(String input, boolean archived, String output, boolean editedArchived) {
        var mapper = new JsonMapper();
        var request = mapper.readValue(json(input, archived), UpdateRequestBody.class);
        var updated = request.toBuilder().archived(!request.getArchived()).build();

        assertThat(mapper.readTree(mapper.writeValueAsString(updated)))
                .isEqualTo(mapper.readTree(json(output, editedArchived)));
    }

    private static String json(String owner, boolean archived) {
        var ownerProperty = switch (owner) {
            case "Missing" -> "";
            case "JsonNull" -> ",\"owner\":null";
            case "Object" -> ",\"owner\":{\"login\":\"octocat\"}";
            default -> throw new IllegalArgumentException("Unexpected owner state " + owner);
        };
        return "{\"archived\":" + archived + ownerProperty + "}";
    }
}
