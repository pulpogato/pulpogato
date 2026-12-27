package io.github.pulpogato.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.pulpogato.common.cache.conformance.CacheBodyLifecycleState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class CacheBodyLifecycleConformanceTest {
    private static final URI URI_VALUE = URI.create("https://api.github.com/resource");
    private static final int LIMIT = 4;
    private static final byte[] SHORT_BODY = {0, 1};
    private static final byte[] EXACT_BODY = {0, 1, 2, 3};
    private static final byte[] OVERFLOW_BODY = {0, 1, 2, 3, 4};

    @Test
    void bothAdaptersAgreeWithExportedLifecycleStates() throws Exception {
        List<CacheBodyLifecycleState> states;
        try (var exported = CacheBodyLifecycleState.stream()) {
            states = exported.filter(state -> state.stage() == 2).toList();
        }
        assertThat(states).isNotEmpty();
        assertThat(states)
                .extracting(CacheBodyLifecycleState::scenario)
                .contains("Short", "ExactLimit", "Overflow", "ReadError", "ErrorDuringCleanup", "CancelDuringCleanup");

        for (var state : states) {
            var outcome = state.adapter().equals("Reactive")
                    ? replayReactive(state.scenario())
                    : replayBlocking(state.scenario());
            var description = state.adapter() + "/" + state.scenario();
            assertThat(outcome.bodyComplete()).as(description).isEqualTo(state.bodyComplete());
            assertThat(outcome.cancelled()).as(description).isEqualTo(state.cancelled());
            assertThat(outcome.subscriptions()).as(description).isEqualTo(state.subscriptions());
            assertThat(outcome.cacheCommitted()).as(description).isEqualTo(state.committed());
            assertThat(outcome.returnedBody()).as(description).isEqualTo(state.returnedBody());
        }
    }

    private static Outcome replayReactive(String scenario) {
        var cache = new ConcurrentMapCache("reactive-lifecycle");
        var subscriptions = new AtomicInteger();
        var delivered = new ByteArrayOutputStream();
        var failure = new IOException("scripted read failure");
        var response = CachingExchangeFilterFunction.builder()
                .cache(cache)
                .cacheKeyMapper(request -> "key")
                .maxCacheableSize(LIMIT)
                .build()
                .filter(
                        ClientRequest.create(HttpMethod.GET, URI_VALUE).build(),
                        next -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.ETAG, "\"v1\"")
                                .body(reactiveBody(scenario, subscriptions, failure))
                                .build()))
                .block();

        boolean complete = true;
        var cancelled = false;
        if (scenario.equals("CancelDuringCleanup")) {
            cancelled = true;
            response.body(BodyExtractors.toDataBuffers())
                    .take(1)
                    .doOnNext(buffer -> {
                        delivered.write(buffer.read());
                        DataBufferUtils.release(buffer);
                    })
                    .blockLast();
            response.releaseBody().block();
        } else if (scenario.equals("ReadError") || scenario.equals("ErrorDuringCleanup")) {
            complete = false;
            assertThatThrownBy(() -> response.body(BodyExtractors.toDataBuffers())
                            .doOnNext(buffer -> {
                                var bytes = new byte[buffer.readableByteCount()];
                                buffer.read(bytes);
                                delivered.writeBytes(bytes);
                                DataBufferUtils.release(buffer);
                            })
                            .then()
                            .block())
                    .hasRootCause(failure);
            if (scenario.equals("ErrorDuringCleanup")) {
                response.releaseBody().block();
                complete = true;
            }
        } else {
            var bytes = response.bodyToMono(byte[].class).block();
            assertThat(bytes).isEqualTo(expectedBody(scenario));
            delivered.writeBytes(bytes);
        }

        var cached = cache.get("key", CachedResponse.class);
        if (scenario.equals("Short") || scenario.equals("ExactLimit")) {
            assertThat(cached).as(scenario).isNotNull();
            assertThat(cached.getBody()).as(scenario).isEqualTo(expectedBody(scenario));
        } else {
            assertThat(cached).isNull();
        }
        return new Outcome(
                complete || cancelled,
                cancelled,
                subscriptions.get(),
                cached != null,
                encodeBody(delivered.toByteArray()));
    }

    private static Flux<DataBuffer> reactiveBody(String scenario, AtomicInteger subscriptions, IOException failure) {
        var buffers = new DefaultDataBufferFactory();
        return Flux.defer(() -> {
            var subscription = subscriptions.getAndIncrement();
            if (scenario.equals("CancelDuringCleanup") || scenario.equals("ErrorDuringCleanup")) {
                return subscription == 0
                        ? scenario.equals("CancelDuringCleanup")
                                ? Flux.concat(Mono.just(buffers.wrap(new byte[] {0})), Mono.never())
                                : Flux.concat(Mono.just(buffers.wrap(new byte[] {0, 1})), Mono.error(failure))
                        : Flux.just(buffers.wrap(new byte[] {0, 1, 2}));
            }
            if (scenario.equals("ReadError")) {
                return Flux.concat(Mono.just(buffers.wrap(new byte[] {0, 1})), Mono.error(failure));
            }
            return Flux.just(buffers.wrap(expectedBody(scenario)));
        });
    }

    private static Outcome replayBlocking(String scenario) throws Exception {
        var cache = new ConcurrentMapCache("blocking-lifecycle");
        var input = blockingBody(scenario);
        var response = new ScriptedResponse(input);
        var returned = new ByteArrayOutputStream();
        try (var result = CachingClientHttpRequestInterceptor.builder()
                .cache(cache)
                .cacheKeyMapper(request -> "key")
                .maxCacheableSize(LIMIT)
                .build()
                .intercept(new ScriptedRequest(), new byte[0], (request, body) -> response)) {
            returned.writeBytes(result.getBody().readAllBytes());
        } catch (IOException failure) {
            if (!scenario.equals("ReadError")) {
                throw failure;
            }
            assertThat(failure).hasMessage("scripted read failure");
        }

        var cached = cache.get("key", CachedResponse.class);
        if (scenario.equals("ReadError") || scenario.equals("ErrorDuringCleanup") || scenario.equals("Overflow")) {
            assertThat(cached).isNull();
        } else {
            assertThat(cached).isNotNull();
            assertThat(cached.getBody()).isEqualTo(expectedBody(scenario));
        }
        var returnedBody = returned.toByteArray();
        if (scenario.equals("Overflow")) {
            assertThat(returnedBody).isEqualTo(OVERFLOW_BODY);
        }
        return new Outcome(!scenario.equals("ReadError"), false, 1, cached != null, encodeBody(returnedBody));
    }

    private static InputStream blockingBody(String scenario) {
        if (!scenario.equals("ReadError")) {
            return new ByteArrayInputStream(expectedBody(scenario));
        }
        return new InputStream() {
            private int position;

            @Override
            public int read() throws IOException {
                if (position == 2) {
                    throw new IOException("scripted read failure");
                }
                return position++;
            }
        };
    }

    private static byte[] expectedBody(String scenario) {
        return switch (scenario) {
            case "Short" -> SHORT_BODY;
            case "ExactLimit" -> EXACT_BODY;
            case "Overflow" -> OVERFLOW_BODY;
            default -> throw new IllegalArgumentException("No complete body for " + scenario);
        };
    }

    private static String encodeBody(byte[] bytes) {
        var result = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            result.append((char) ('0' + value));
        }
        return result.toString();
    }

    private record Outcome(
            boolean bodyComplete, boolean cancelled, int subscriptions, boolean cacheCommitted, String returnedBody) {}

    private static final class ScriptedRequest implements HttpRequest {
        private final HttpHeaders headers = new HttpHeaders();

        @Override
        public HttpMethod getMethod() {
            return HttpMethod.GET;
        }

        @Override
        public URI getURI() {
            return URI_VALUE;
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

    private static final class ScriptedResponse implements ClientHttpResponse {
        private final InputStream body;
        private final HttpHeaders headers = new HttpHeaders();

        ScriptedResponse(InputStream body) {
            this.body = body;
            headers.setETag("\"v1\"");
        }

        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatus.OK;
        }

        @Override
        public String getStatusText() {
            return "OK";
        }

        @Override
        public void close() {}

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public InputStream getBody() {
            return body;
        }
    }
}
