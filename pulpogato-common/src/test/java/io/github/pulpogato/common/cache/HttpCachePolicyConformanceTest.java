package io.github.pulpogato.common.cache;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.pulpogato.common.cache.conformance.HttpCachePolicyState;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class HttpCachePolicyConformanceTest {
    private static final URI URI_VALUE = URI.create("https://api.github.com/resource");
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1000), ZoneOffset.UTC);

    @Test
    void bothAdaptersAgreeWithTwoRequestModelStates() throws Exception {
        List<HttpCachePolicyState> cases;
        try (var states = HttpCachePolicyState.stream()) {
            cases = states.filter(state -> state.stage() == 2).toList();
        }
        assertThat(cases).isNotEmpty();
        assertThat(cases).extracting(HttpCachePolicyState::initial).contains("Missing", "Fresh", "Stale");
        assertThat(cases)
                .extracting(HttpCachePolicyState::second)
                .contains("Full304", "Full206", "Range206", "RangeNoStore", "FullNoCache", "FullNoStore");
        assertThat(cases).extracting(HttpCachePolicyState::force).contains(true, false);
        assertThat(cases).anyMatch(state -> state.second().equals("Full304") && state.network());
        assertThat(cases)
                .anyMatch(state ->
                        state.second().equals("Range206") && !state.body().equals("None"));

        for (var state : cases) {
            for (var reactive : List.of(false, true)) {
                var cache = new ConcurrentMapCache("model");
                if (!state.initial().equals("Missing")) {
                    var control = state.initial().equals("Fresh") ? "max-age=60" : "max-age=0";
                    cache.put(
                            "key",
                            new CachedResponse(
                                    bytes("old!"),
                                    Map.of(
                                            "ETag", List.of("\"old\""),
                                            "Content-Length", List.of("4"),
                                            "Cache-Control", List.of(control)),
                                    "\"old\"",
                                    null,
                                    state.initial().equals("Fresh") ? 60 : 0,
                                    CLOCK.millis()));
                }
                exchange(reactive, cache, state.force(), state.first());
                var result = exchange(reactive, cache, state.force(), state.second());
                var description = "reactive=" + reactive + ", state=" + state;
                assertThat(result.body()).as(description).isEqualTo(body(state.served()));
                assertThat(result.status()).as(description).isEqualTo(state.status());
                assertThat(result.network()).as(description).isEqualTo(state.network());
                assertThat(result.conditional()).as(description).isEqualTo(state.conditional());
                if (state.second().equals("Full304") && state.network()) {
                    assertThat(result.contentLength()).as(description).isEqualTo(state.length());
                    assertThat(result.etag()).as(description).isEqualTo("\"new\"");
                }
                var cached = cache.get("key", CachedResponse.class);
                if (state.body().equals("None")) {
                    assertThat(cached).as(description).isNull();
                } else {
                    assertThat(cached).as(description).isNotNull();
                    assertThat(cached.getBody()).as(description).isEqualTo(bytes(body(state.body())));
                    assertThat(cached.getHeaders().get("Content-Length"))
                            .as(description)
                            .containsExactly(Integer.toString(state.length()));
                    assertThat(cached.getEtag())
                            .as(description)
                            .isEqualTo(state.metadata().equals("Old") ? "\"old\"" : "\"new\"");
                    assertThat(!cached.isExpired(CLOCK.millis()))
                            .as(description)
                            .isEqualTo(state.fresh());
                }
            }
        }
    }

    private static Result exchange(boolean reactive, ConcurrentMapCache cache, boolean force, String event)
            throws Exception {
        var network = new AtomicBoolean();
        var conditional = new AtomicBoolean();
        var range = event.startsWith("Range");
        var status = event.endsWith("304") ? 304 : event.contains("206") || event.equals("RangeNoStore") ? 206 : 200;
        var headers = new HttpHeaders();
        headers.setETag("\"new\"");
        headers.setContentLength(status == 304 ? 0 : status == 206 ? 2 : 3);
        headers.setCacheControl(
                event.contains("NoStore")
                        ? "no-store"
                        : event.equals("FullNoCache") ? "no-cache, max-age=60" : "max-age=60");
        var responseBody = status == 304 ? "" : status == 206 ? "pa" : "new";
        if (reactive) {
            var filter = CachingExchangeFilterFunction.builder()
                    .cache(cache)
                    .cacheKeyMapper(request -> "key")
                    .clock(CLOCK)
                    .alwaysRevalidate(force)
                    .build();
            var request = ClientRequest.create(HttpMethod.GET, URI_VALUE);
            if (range) request.header(HttpHeaders.RANGE, "bytes=0-1");
            var response = filter.filter(request.build(), next -> {
                        network.set(true);
                        conditional.set(next.headers().containsHeader(HttpHeaders.IF_NONE_MATCH));
                        return Mono.just(ClientResponse.create(HttpStatusCode.valueOf(status))
                                .headers(value -> value.addAll(headers))
                                .body(responseBody)
                                .build());
                    })
                    .block();
            return new Result(
                    response.statusCode().value(),
                    response.bodyToMono(String.class).defaultIfEmpty("").block(),
                    network.get(),
                    conditional.get(),
                    response.headers().contentLength().orElse(-1),
                    response.headers().asHttpHeaders().getETag());
        }
        var filter = CachingClientHttpRequestInterceptor.builder()
                .cache(cache)
                .cacheKeyMapper(request -> "key")
                .clock(CLOCK)
                .alwaysRevalidate(force)
                .build();
        var request = new HttpRequest() {
            private final HttpHeaders requestHeaders = new HttpHeaders();

            public HttpMethod getMethod() {
                return HttpMethod.GET;
            }

            public URI getURI() {
                return URI_VALUE;
            }

            public HttpHeaders getHeaders() {
                return requestHeaders;
            }

            public Map<String, Object> getAttributes() {
                return Map.of();
            }
        };
        if (range) request.getHeaders().set(HttpHeaders.RANGE, "bytes=0-1");
        try (var response = filter.intercept(request, new byte[0], (next, ignored) -> {
            network.set(true);
            conditional.set(next.getHeaders().containsHeader(HttpHeaders.IF_NONE_MATCH));
            return new ClientHttpResponse() {
                public HttpStatusCode getStatusCode() {
                    return HttpStatusCode.valueOf(status);
                }

                public String getStatusText() {
                    return "";
                }

                public void close() {}

                public HttpHeaders getHeaders() {
                    return headers;
                }

                public ByteArrayInputStream getBody() {
                    return new ByteArrayInputStream(bytes(responseBody));
                }
            };
        })) {
            return new Result(
                    response.getStatusCode().value(),
                    new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8),
                    network.get(),
                    conditional.get(),
                    response.getHeaders().getContentLength(),
                    response.getHeaders().getETag());
        }
    }

    private static String body(String value) {
        return switch (value) {
            case "Old" -> "old!";
            case "New" -> "new";
            case "Partial" -> "pa";
            default -> throw new IllegalArgumentException("Unexpected body: " + value);
        };
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private record Result(
            int status, String body, boolean network, boolean conditional, long contentLength, String etag) {}
}
