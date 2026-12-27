package io.github.pulpogato.common.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.pulpogato.common.cache.conformance.RedirectTraceState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.reactive.ClientHttpRequest;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class RedirectTraceConformanceTest {
    private static final URI ORIGINAL = URI.create("https://api.github.com/repos/old");
    private static final List<String> BODY_HEADERS = List.of(
            HttpHeaders.CONTENT_LENGTH,
            HttpHeaders.CONTENT_TYPE,
            HttpHeaders.TRANSFER_ENCODING,
            HttpHeaders.CONTENT_ENCODING,
            HttpHeaders.CONTENT_LANGUAGE,
            HttpHeaders.CONTENT_LOCATION,
            HttpHeaders.CONTENT_RANGE,
            "Content-MD5",
            "Digest",
            "Content-Digest",
            "Repr-Digest",
            "Trailer",
            HttpHeaders.EXPECT);

    @Test
    void bothAdaptersReplayEveryTerminalModelTrace() throws Exception {
        List<RedirectTraceState> cases;
        try (var states = RedirectTraceState.stream()) {
            cases = states.filter(state -> state.phase().equals("Done")).toList();
        }
        assertThat(cases).hasSize(36);
        assertThat(cases)
                .extracting(RedirectTraceState::scenario)
                .contains(
                        "FiveHops",
                        "CrossOrigin",
                        "Rewrite301",
                        "Rewrite302",
                        "Rewrite303",
                        "Preserve307",
                        "Preserve308",
                        "RelativeQuery",
                        "EffectivePort");
        assertThat(cases.stream()
                        .filter(state -> state.scenario().equals("FiveHops"))
                        .findFirst()
                        .orElseThrow()
                        .responseStatuses())
                .hasSize(6)
                .containsOnly("302");

        for (var state : cases) {
            for (var reactive : List.of(false, true)) {
                replay(state, reactive);
            }
        }
    }

    private static void replay(RedirectTraceState state, boolean reactive) throws Exception {
        var expectedMethods = state.requestMethods();
        var expectedUris = state.requestUris().stream().map(URI::create).toList();
        var expectedBodies =
                state.requestBodies().stream().map(Boolean::parseBoolean).toList();
        var expectedBodyHeaders =
                state.requestBodyHeaders().stream().map(Boolean::parseBoolean).toList();
        var expectedStatuses =
                state.responseStatuses().stream().map(Integer::parseInt).toList();
        var expectedLocations = state.responseLocations();
        var expectedTargets = state.responseTargets().stream().map(URI::create).toList();
        var description =
                "scenario=" + state.scenario() + ", method=" + state.initialMethod() + ", reactive=" + reactive;
        var observedMethods = new ArrayList<String>();
        var observedUris = new ArrayList<URI>();
        var observedBodyHeaders = new ArrayList<Boolean>();
        var closed = new ArrayList<AtomicBoolean>();

        if (reactive) {
            var request = ClientRequest.create(HttpMethod.valueOf(state.initialMethod()), ORIGINAL)
                    .headers(headers -> {
                        BODY_HEADERS.forEach(name -> headers.set(name, "body-metadata"));
                        headers.set(HttpHeaders.CONTENT_TYPE, "text/plain");
                        headers.setContentLength(4);
                    })
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .body(BodyInserters.fromValue("body"))
                    .build();
            var result = new RedirectExchangeFunction()
                    .filter(request, next -> {
                        var index = observedMethods.size();
                        if (index > 0) {
                            assertThat(closed.get(index - 1).get())
                                    .as(description)
                                    .isTrue();
                        }
                        observedMethods.add(next.method().name());
                        observedUris.add(next.url());
                        var actualBodyHeaders = next.headers().headerNames().stream()
                                .filter(BODY_HEADERS::contains)
                                .toList();
                        if (expectedBodyHeaders.get(index)) {
                            assertThat(actualBodyHeaders)
                                    .as(description)
                                    .containsExactlyInAnyOrderElementsOf(BODY_HEADERS);
                        } else {
                            assertThat(actualBodyHeaders).as(description).isEmpty();
                        }
                        observedBodyHeaders.add(actualBodyHeaders.containsAll(BODY_HEADERS));
                        assertThat(writeBody(next))
                                .as(description)
                                .containsExactly(
                                        expectedBodies.get(index)
                                                ? "body".getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                                : new byte[0]);
                        if (!expectedBodies.get(index)) {
                            assertThat(next.body()).as(description).isNotSameAs(request.body());
                        }
                        assertThat(next.headers().getFirst(HttpHeaders.AUTHORIZATION))
                                .as(description)
                                .isEqualTo("Bearer token");
                        var responseClosed = new AtomicBoolean();
                        closed.add(responseClosed);
                        return Mono.just(ClientResponse.create(HttpStatusCode.valueOf(expectedStatuses.get(index)))
                                .header(HttpHeaders.LOCATION, expectedLocations.get(index))
                                .body(Flux.defer(() -> {
                                    responseClosed.set(true);
                                    return Flux.empty();
                                }))
                                .build());
                    })
                    .block();
            assertThat(result.statusCode().value()).as(description).isEqualTo(expectedStatuses.getLast());
        } else {
            var request = mock(HttpRequest.class);
            when(request.getURI()).thenReturn(ORIGINAL);
            when(request.getMethod()).thenReturn(HttpMethod.valueOf(state.initialMethod()));
            var headers = new HttpHeaders();
            BODY_HEADERS.forEach(name -> headers.set(name, "body-metadata"));
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer token");
            when(request.getHeaders()).thenReturn(headers);
            var responses = new ArrayList<ClientHttpResponse>();
            var result = new RedirectClientHttpRequestInterceptor().intercept(request, new byte[] {1}, (next, body) -> {
                var index = observedMethods.size();
                if (index > 0) {
                    verify(responses.get(index - 1)).close();
                }
                observedMethods.add(next.getMethod().name());
                observedUris.add(next.getURI());
                var actualBodyHeaders = next.getHeaders().headerNames().stream()
                        .filter(BODY_HEADERS::contains)
                        .toList();
                if (expectedBodyHeaders.get(index)) {
                    assertThat(actualBodyHeaders).as(description).containsExactlyInAnyOrderElementsOf(BODY_HEADERS);
                } else {
                    assertThat(actualBodyHeaders).as(description).isEmpty();
                }
                observedBodyHeaders.add(actualBodyHeaders.containsAll(BODY_HEADERS));
                assertThat(next.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .as(description)
                        .isEqualTo("Bearer token");
                assertThat(body)
                        .as(description)
                        .containsExactly(expectedBodies.get(index) ? new byte[] {1} : new byte[0]);
                var response = mock(ClientHttpResponse.class);
                when(response.getStatusCode()).thenReturn(HttpStatusCode.valueOf(expectedStatuses.get(index)));
                var responseHeaders = new HttpHeaders();
                responseHeaders.setLocation(URI.create(expectedLocations.get(index)));
                when(response.getHeaders()).thenReturn(responseHeaders);
                when(response.getBody()).thenReturn(new ByteArrayInputStream(new byte[0]));
                responses.add(response);
                return response;
            });
            assertThat(result.getStatusCode().value()).as(description).isEqualTo(expectedStatuses.getLast());
        }

        assertThat(observedMethods).as(description).containsExactlyElementsOf(expectedMethods);
        assertThat(observedUris).as(description).containsExactlyElementsOf(expectedUris);
        assertThat(observedBodyHeaders).as(description).containsExactlyElementsOf(expectedBodyHeaders);
        assertThat(expectedBodies).as(description).hasSize(expectedMethods.size());
        assertThat(expectedTargets.subList(0, expectedMethods.size() - 1))
                .as(description)
                .containsExactlyElementsOf(expectedUris.subList(1, expectedUris.size()));
        assertThat(state.released())
                .as(description)
                .containsExactlyElementsOf(java.util.Collections.nCopies(expectedMethods.size() - 1, "Closed"));
    }

    private static byte[] writeBody(ClientRequest request) {
        var wireRequest = mock(ClientHttpRequest.class);
        var headers = new HttpHeaders();
        var cookies = new LinkedMultiValueMap<String, HttpCookie>();
        var attributes = new HashMap<String, Object>();
        var captured = new ByteArrayOutputStream();
        when(wireRequest.getMethod()).thenReturn(request.method());
        when(wireRequest.getURI()).thenReturn(request.url());
        when(wireRequest.getHeaders()).thenReturn(headers);
        when(wireRequest.getCookies()).thenReturn(cookies);
        when(wireRequest.getAttributes()).thenReturn(attributes);
        when(wireRequest.bufferFactory()).thenReturn(new org.springframework.core.io.buffer.DefaultDataBufferFactory());
        when(wireRequest.writeWith(any())).thenAnswer(invocation -> {
            Publisher<? extends DataBuffer> body = invocation.getArgument(0);
            return Flux.from(body)
                    .doOnNext(buffer -> {
                        var bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        captured.writeBytes(bytes);
                        DataBufferUtils.release(buffer);
                    })
                    .then();
        });
        when(wireRequest.writeAndFlushWith(any())).thenReturn(Mono.empty());
        when(wireRequest.setComplete()).thenReturn(Mono.empty());

        request.writeTo(wireRequest, ExchangeStrategies.withDefaults()).block();
        return captured.toByteArray();
    }
}
