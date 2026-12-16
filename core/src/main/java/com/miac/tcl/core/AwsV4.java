package com.miac.tcl.core;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** AWS Signature V4 for the two IoT Data Plane operations used by this driver. */
public final class AwsV4 {
    public record Credentials(String accessKey, String secretKey, String token, Instant expires) {
        @Override public String toString() { return "AwsCredentials[redacted]"; }
    }
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private AwsV4() {}

    public static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20")
                .replace("*", "%2A").replace("%7E", "~");
    }
    public static String sha256(byte[] bytes) { return digest("SHA-256", bytes); }
    public static String digest(String algorithm, byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException("Required digest unavailable"); }
    }
    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new IllegalStateException("Required HMAC unavailable"); }
    }
    public static Map<String, String> sign(String method, URI uri, byte[] body,
            Credentials credentials, String region, Instant now) {
        return sign(method, uri, body, credentials, region, "iotdata", now);
    }
    static Map<String, String> sign(String method, URI uri, byte[] body,
            Credentials credentials, String region, String service, Instant now) {
        String day = DATE.format(now), timestamp = TIME.format(now);
        var headers = new TreeMap<String, String>();
        headers.put("host", uri.getHost() + (uri.getPort() < 0 || uri.getPort() == 443 ? "" : ":" + uri.getPort()));
        headers.put("x-amz-date", timestamp);
        headers.put("x-amz-security-token", credentials.token());
        headers.put("x-amz-content-sha256", sha256(body));
        String names = String.join(";", headers.keySet());
        String canonicalHeaders = headers.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue().trim() + "\n")
                .collect(Collectors.joining());
        String query = uri.getRawQuery() == null ? "" : Arrays.stream(uri.getRawQuery().split("&"))
                .sorted().collect(Collectors.joining("&"));
        // IoT Data Plane uses standard SigV4 path normalization: percent signs
        // in the encoded HTTP path are encoded again in the canonical request.
        String path = uri.getRawPath().isEmpty() ? "/" : Arrays.stream(uri.getRawPath().split("/", -1))
                .map(AwsV4::encode).collect(Collectors.joining("/"));
        String canonical = method + "\n" + path + "\n" + query + "\n" + canonicalHeaders + "\n" + names + "\n" + sha256(body);
        String scope = day + "/" + region + "/" + service + "/aws4_request";
        String toSign = "AWS4-HMAC-SHA256\n" + timestamp + "\n" + scope + "\n" + sha256(canonical.getBytes(StandardCharsets.UTF_8));
        byte[] key = hmac(("AWS4" + credentials.secretKey()).getBytes(StandardCharsets.UTF_8), day);
        byte[] regionKey = hmac(key, region), serviceKey = hmac(regionKey, service), signingKey = hmac(serviceKey, "aws4_request");
        String signature = HexFormat.of().formatHex(hmac(signingKey, toSign));
        Arrays.fill(key, (byte) 0); Arrays.fill(regionKey, (byte) 0);
        Arrays.fill(serviceKey, (byte) 0); Arrays.fill(signingKey, (byte) 0);
        headers.put("Authorization", "AWS4-HMAC-SHA256 Credential=" + credentials.accessKey() + "/" + scope
                + ", SignedHeaders=" + names + ", Signature=" + signature);
        return headers;
    }
}
