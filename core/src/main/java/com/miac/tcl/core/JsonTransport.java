package com.miac.tcl.core;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@FunctionalInterface
public interface JsonTransport {
    record Response(int status, String body) {}
    Response exchange(String method, URI uri, Map<String, String> headers, byte[] body);

    static JsonTransport jdk() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return (method, uri, headers, body) -> {
            try {
                var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20));
                headers.forEach((name, value) -> {
                    // HttpClient generates Host from the same URI used by the signer.
                    if (!name.equalsIgnoreCase("host")) builder.header(name, value);
                });
                builder.method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
                var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                return new Response(response.statusCode(), response.body());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TclException("Request interrupted");
            } catch (Exception e) {
                throw new TclException("HTTPS connection failed; check network and Gateway certificate trust");
            }
        };
    }
}
