package io.github.pulpogato.rest.schemas;

import static io.github.pulpogato.rest.schemas.CodeScanningAlertDismissedReason.FALSE_POSITIVE;
import static io.github.pulpogato.rest.schemas.CodeScanningAlertDismissedReason.NULL;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class NullableEnumTest {
    @Test
    void serializesNullAndStringEnumValuesWithJackson2() throws Exception {
        var mapper = com.fasterxml.jackson.databind.json.JsonMapper.builder().build();

        assertThat(mapper.writeValueAsString(NULL)).isEqualTo("null");
        assertThat(mapper.readValue("null", CodeScanningAlertDismissedReason.class))
                .isNull();
        assertThat(mapper.readValue("\"null\"", CodeScanningAlertDismissedReason.class))
                .isSameAs(NULL);
        assertThat(mapper.writeValueAsString(FALSE_POSITIVE)).isEqualTo("\"false positive\"");
        assertThat(mapper.readValue("\"false positive\"", CodeScanningAlertDismissedReason.class))
                .isSameAs(FALSE_POSITIVE);
    }

    @Test
    void serializesNullAndStringEnumValuesWithJackson3() {
        var mapper = JsonMapper.builder().build();

        assertThat(mapper.writeValueAsString(NULL)).isEqualTo("null");
        assertThat(mapper.readValue("null", CodeScanningAlertDismissedReason.class))
                .isNull();
        assertThat(mapper.readValue("\"null\"", CodeScanningAlertDismissedReason.class))
                .isSameAs(NULL);
        assertThat(mapper.writeValueAsString(FALSE_POSITIVE)).isEqualTo("\"false positive\"");
        assertThat(mapper.readValue("\"false positive\"", CodeScanningAlertDismissedReason.class))
                .isSameAs(FALSE_POSITIVE);
    }

    @Test
    void retainsTheStringValueForJavaAndSpringConversion() {
        assertThat(NULL.getValue()).isEqualTo("null");
        assertThat(NULL).hasToString("null");
        assertThat(new CodeScanningAlertDismissedReason.CodeScanningAlertDismissedReasonConverter().convert(NULL))
                .isEqualTo("null");
    }
}
