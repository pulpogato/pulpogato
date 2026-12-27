package io.github.pulpogato.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import io.github.pulpogato.common.client.JwtClientHttpRequestInterceptor;
import io.github.pulpogato.common.client.JwtFactory;
import io.github.pulpogato.common.client.JwtFilter;
import io.github.rahulsom.formal.support.StateTable;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class CacheKeyConformanceTest {
    private static final byte[] FINGERPRINT_KEY = new byte[32];
    private static final URI BASE_URI = URI.create("https://api.github.com/resource");
    private static final String EFFECTIVE_JWT = "effective-app-jwt";

    @Test
    void bothMappersAgreeWithEveryAlloyRequestPair() {
        var reactiveMapper = new DefaultCacheKeyMapper(FINGERPRINT_KEY);
        var blockingMapper = new DefaultHttpRequestCacheKeyMapper(FINGERPRINT_KEY);
        var rows = StateTable.read(
                Path.of(System.getProperty("formal.alloy.exportDirectory"), "CacheKeyIdentity.states.tsv"),
                List.of("left", "right", "sameKey", "allowedShare"));

        assertThat(rows).hasSize(196);
        assertThat(rows.stream()
                        .map(row -> row.get("left") + "/" + row.get("right"))
                        .collect(java.util.stream.Collectors.toSet()))
                .hasSize(196);

        for (var row : rows) {
            var left = fixture(row.get("left"));
            var right = fixture(row.get("right"));
            var reactiveLeft = reactiveMapper.apply(reactiveRequest(left));
            var reactiveRight = reactiveMapper.apply(reactiveRequest(right));
            var blockingLeft = blockingMapper.apply(blockingRequest(left));
            var blockingRight = blockingMapper.apply(blockingRequest(right));
            var actualSameKey = reactiveLeft.equals(reactiveRight);
            var description = row.get("left") + " / " + row.get("right");

            assertThat(blockingLeft).as(description).isEqualTo(reactiveLeft);
            assertThat(blockingRight).as(description).isEqualTo(reactiveRight);
            assertThat(actualSameKey)
                    .as(description)
                    .isEqualTo(row.get("sameKey").equals("TRUE"));
            assertThat(actualSameKey)
                    .as(description)
                    .isEqualTo(row.get("allowedShare").equals("TRUE"));
        }
    }

    @Test
    void reactiveJwtClientKeyingSeesOnlyTheEffectiveAuthorization() {
        var jwtFactory = mock(JwtFactory.class);
        when(jwtFactory.create(any(), any())).thenReturn(EFFECTIVE_JWT);
        var filter = JwtFilter.builder().jwtFactory(jwtFactory).build();
        var mapper = new DefaultCacheKeyMapper(FINGERPRINT_KEY);
        var observedKey = new AtomicReference<String>();
        var observedAuthorization = new AtomicReference<List<String>>();
        var request = ClientRequest.create(HttpMethod.GET, BASE_URI)
                .header(HttpHeaders.AUTHORIZATION, "token preexisting")
                .build();

        filter.filter(request, authorized -> {
                    observedAuthorization.set(authorized.headers().get(HttpHeaders.AUTHORIZATION));
                    observedKey.set(mapper.apply(authorized));
                    return Mono.just(mock(ClientResponse.class));
                })
                .block();

        var expected = ClientRequest.create(HttpMethod.GET, BASE_URI)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + EFFECTIVE_JWT)
                .build();
        assertThat(observedAuthorization.get()).containsExactly("Bearer " + EFFECTIVE_JWT);
        assertThat(observedKey.get()).isEqualTo(mapper.apply(expected));
    }

    @Test
    void blockingJwtClientKeyingSeesOnlyTheEffectiveAuthorization() throws Exception {
        var jwtFactory = mock(JwtFactory.class);
        when(jwtFactory.create(any(), any())).thenReturn(EFFECTIVE_JWT);
        var interceptor =
                JwtClientHttpRequestInterceptor.builder().jwtFactory(jwtFactory).build();
        var mapper = new DefaultHttpRequestCacheKeyMapper(FINGERPRINT_KEY);
        var observedKey = new AtomicReference<String>();
        var observedAuthorization = new AtomicReference<List<String>>();
        var request = new FixtureRequest(BASE_URI, HttpMethod.GET, Map.of());
        request.getHeaders().set(HttpHeaders.AUTHORIZATION, "token preexisting");

        interceptor.intercept(request, new byte[0], (authorized, body) -> {
            observedAuthorization.set(authorized.getHeaders().get(HttpHeaders.AUTHORIZATION));
            observedKey.set(mapper.apply(authorized));
            return mock(ClientHttpResponse.class);
        });

        var expected = new FixtureRequest(
                BASE_URI, HttpMethod.GET, Map.of(HttpHeaders.AUTHORIZATION, List.of("Bearer " + EFFECTIVE_JWT)));
        assertThat(observedAuthorization.get()).containsExactly("Bearer " + EFFECTIVE_JWT);
        assertThat(observedKey.get()).isEqualTo(mapper.apply(expected));
    }

    private static Fixture fixture(String name) {
        return switch (name) {
            case "Baseline" -> new Fixture(HttpMethod.GET, BASE_URI, Map.of());
            case "DifferentMethod" -> new Fixture(HttpMethod.POST, BASE_URI, Map.of());
            case "DifferentHost" ->
                new Fixture(HttpMethod.GET, URI.create("https://other.github.com/resource"), Map.of());
            case "DifferentPort" ->
                new Fixture(HttpMethod.GET, URI.create("https://api.github.com:8443/resource"), Map.of());
            case "DifferentPath" -> new Fixture(HttpMethod.GET, URI.create("https://api.github.com/other"), Map.of());
            case "DifferentQuery" ->
                new Fixture(HttpMethod.GET, URI.create("https://api.github.com/resource?page=2"), Map.of());
            case "DifferentAccept" ->
                new Fixture(HttpMethod.GET, BASE_URI, Map.of(HttpHeaders.ACCEPT, List.of("application/xml")));
            case "DifferentContentType" ->
                new Fixture(HttpMethod.GET, BASE_URI, Map.of(HttpHeaders.CONTENT_TYPE, List.of("application/json")));
            case "DifferentScheme" ->
                new Fixture(HttpMethod.GET, URI.create("http://api.github.com/resource"), Map.of());
            case "AuthenticatedA" -> authorized("user-a", 1, List.of());
            case "SameSubjectDifferentCredential" -> authorized("user-a", 2, List.of());
            case "DifferentSubject" -> authorized("user-b", 3, List.of());
            case "MultipleAuthorizationAB" -> multipleAuthorization(1, 2);
            case "MultipleAuthorizationBA" -> multipleAuthorization(2, 1);
            default -> throw new IllegalArgumentException("Unexpected Alloy request case: " + name);
        };
    }

    private static Fixture authorized(String subject, long issuedAt, List<String> additionalHeaders) {
        var values = new ArrayList<String>();
        values.add(bearerToken(subject, issuedAt));
        values.addAll(additionalHeaders);
        return new Fixture(HttpMethod.GET, BASE_URI, Map.of(HttpHeaders.AUTHORIZATION, List.copyOf(values)));
    }

    private static Fixture multipleAuthorization(long firstIssuedAt, long secondIssuedAt) {
        return new Fixture(
                HttpMethod.GET,
                BASE_URI,
                Map.of(
                        HttpHeaders.AUTHORIZATION,
                        List.of(bearerToken("user-a", firstIssuedAt), bearerToken("user-a", secondIssuedAt))));
    }

    private static String bearerToken(String subject, long issuedAt) {
        return "Bearer "
                + JWT.create()
                        .withSubject(subject)
                        .withIssuedAt(Instant.ofEpochSecond(issuedAt))
                        .sign(Algorithm.HMAC256("test-secret"));
    }

    private static ClientRequest reactiveRequest(Fixture fixture) {
        return ClientRequest.create(fixture.method(), fixture.uri())
                .headers(headers -> fixture.headers().forEach(headers::put))
                .build();
    }

    private static FixtureRequest blockingRequest(Fixture fixture) {
        return new FixtureRequest(fixture.uri(), fixture.method(), fixture.headers());
    }

    private record Fixture(HttpMethod method, URI uri, Map<String, List<String>> headers) {}

    private static final class FixtureRequest implements HttpRequest {
        private final URI uri;
        private final HttpMethod method;
        private final HttpHeaders headers = new HttpHeaders();

        FixtureRequest(URI uri, HttpMethod method, Map<String, List<String>> headers) {
            this.uri = uri;
            this.method = method;
            headers.forEach(this.headers::put);
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public Map<String, Object> getAttributes() {
            return Map.of();
        }
    }
}
