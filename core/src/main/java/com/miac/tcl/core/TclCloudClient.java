package com.miac.tcl.core;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** TCL Home account client. No dependency on Ignition and no persistent tokens. */
public final class TclCloudClient implements AutoCloseable {
    static final URI LOGIN = URI.create("https://pa.account.tcl.com/account/login?clientId=54148614");
    static final URI CLOUD = URI.create("https://prod-center.aws.tcljd.com/v3/global/cloud_url_get");
    private static final Gson JSON = new Gson();
    private final String email;
    private final Supplier<char[]> password;
    private final JsonTransport transport;
    private final Clock clock;
    private Auth auth;
    private Session session;
    private Instant nextAuthentication = Instant.EPOCH;
    private Instant catalogUntil = Instant.EPOCH;
    private Map<String, JsonObject> catalog = Map.of();
    private boolean closed;

    private record Auth(String userId, String token, Instant expires) {
        @Override public String toString() { return "TclAuth[redacted]"; }
    }
    private record Session(String region, URI deviceUrl, URI endpoint, String saasToken,
            Instant saasExpires, AwsV4.Credentials credentials) {
        @Override public String toString() { return "TclSession[redacted]"; }
    }

    public TclCloudClient(String email, Supplier<char[]> password) {
        this(email, password, JsonTransport.jdk(), Clock.systemUTC());
    }
    public TclCloudClient(String email, Supplier<char[]> password, JsonTransport transport, Clock clock) {
        if (email == null || email.isBlank()) throw new IllegalArgumentException("Username is required");
        this.email = email.trim(); this.password = password; this.transport = transport; this.clock = clock;
    }
    static JsonObject json(Object object) { return JSON.toJsonTree(object).getAsJsonObject(); }
    static String text(JsonObject object, String... keys) {
        for (String key : keys) {
            JsonElement value = object.get(key);
            if (value != null && value.isJsonPrimitive()) return value.getAsString();
        }
        return null;
    }
    static JsonObject object(JsonObject parent, String key) {
        return parent.has(key) && parent.get(key).isJsonObject() ? parent.getAsJsonObject(key) : new JsonObject();
    }
    static URI serviceUri(String address) {
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !(host.equals("tcl.com") || host.endsWith(".tcl.com") || host.equals("tcljd.com") || host.endsWith(".tcljd.com")))
                throw new IllegalArgumentException();
            return uri;
        } catch (RuntimeException e) { throw new TclException("TCL returned an unexpected service URL"); }
    }
    static URI iotUri(String address, String region) {
        try {
            URI uri = URI.create(address.contains("://") ? address : "https://" + address);
            if (uri.getUserInfo() != null || uri.getHost() == null
                    || !uri.getHost().matches("[A-Za-z0-9-]+\\.iot\\." + java.util.regex.Pattern.quote(region) + "\\.amazonaws\\.com(?:\\.cn)?"))
                throw new IllegalArgumentException();
            return URI.create("https://" + uri.getHost());
        } catch (RuntimeException e) { throw new TclException("TCL returned an unexpected AWS IoT endpoint"); }
    }
    private JsonObject exchange(String method, URI uri, Map<String, String> headers, byte[] body, String stage) {
        var response = transport.exchange(method, uri, headers, body);
        if (response.status() < 200 || response.status() >= 300)
            throw new TclException(stage + ": HTTP " + response.status(), response.status() == 401 || response.status() == 403);
        if (response.body() == null || response.body().isBlank()) return new JsonObject();
        try { return JsonParser.parseString(response.body()).getAsJsonObject(); }
        catch (RuntimeException e) { throw new TclException(stage + ": invalid JSON response"); }
    }
    private JsonObject post(URI uri, Object body, Map<String, String> extra, String stage) {
        var headers = new HashMap<String, String>();
        headers.put("User-Agent", "Android"); headers.put("Content-Type", "application/json; charset=UTF-8");
        headers.putAll(extra);
        return exchange("POST", uri, headers, JSON.toJson(body).getBytes(StandardCharsets.UTF_8), stage);
    }
    private JsonElement data(JsonObject response, String stage) {
        String code = text(response, "code");
        if (code != null && !code.equals("0") && !code.equals("200"))
            throw new TclException(stage + ": TCL request rejected", code.equals("401") || code.equals("403"));
        if (!response.has("data") || response.get("data").isJsonNull()) throw new TclException(stage + ": missing data");
        return response.get("data");
    }
    private Instant jwtExpires(String token, String claim, Instant fallback) {
        try {
            return Instant.ofEpochSecond(JsonParser.parseString(new String(Base64.getUrlDecoder()
                    .decode(token.split("\\.")[1]), StandardCharsets.UTF_8)).getAsJsonObject().get(claim).getAsLong());
        } catch (RuntimeException e) { return fallback; }
    }
    private void ensureSession() {
        if (closed) throw new TclException("Account session is closed");
        Instant now = clock.instant();
        if (session != null && now.plusSeconds(60).isBefore(session.credentials.expires())
                && now.plusSeconds(60).isBefore(session.saasExpires)) return;
        if (now.isBefore(nextAuthentication)) throw new TclException("Account reconnect backoff; retrying on next poll");
        nextAuthentication = now.plusSeconds(30);
        if (auth == null || !now.plusSeconds(60).isBefore(auth.expires)) {
            char[] chars = password.get();
            if (chars == null || chars.length == 0) throw new TclException("TCL password is not configured");
            String digest;
            byte[] bytes = new String(chars).getBytes(StandardCharsets.UTF_8);
            try { digest = AwsV4.digest("MD5", bytes); }
            finally { Arrays.fill(chars, '\0'); Arrays.fill(bytes, (byte) 0); }
            var body = new LinkedHashMap<String, Object>();
            body.put("equipment", 2); body.put("password", digest); body.put("osType", 1); body.put("username", email);
            body.put("clientVersion", "4.8.1"); body.put("osVersion", "6.0");
            body.put("deviceModel", "AndroidAndroid SDK built for x86"); body.put("captchaRule", 2); body.put("channel", "app");
            JsonObject response = post(LOGIN, body, Map.of("th_platform", "android", "th_version", "4.8.1", "th_appbulid", "830"), "Sign-in");
            String token = text(response, "token"), id = text(object(response, "user"), "username");
            if (!"1".equals(text(response, "status")) || token == null || id == null)
                throw new TclException("TCL sign-in rejected; check credentials or account verification", true);
            auth = new Auth(id, token, jwtExpires(token, "exp", now.plusSeconds(900)));
        }
        JsonObject cloud = data(post(CLOUD, Map.of("ssoId", auth.userId, "ssoToken", auth.token), Map.of(), "Cloud region"), "Cloud region").getAsJsonObject();
        String region = text(cloud, "cloud_region", "cloudRegion");
        if (region == null || !region.matches("[a-z]{2}(?:-[a-z]+)+-\\d")) throw new TclException("Invalid cloud region");
        URI cloudUrl = serviceUri(text(cloud, "cloud_url", "cloudUrl"));
        String deviceAddress = text(cloud, "device_url", "deviceUrl");
        URI deviceUrl = deviceAddress == null ? cloudUrl : serviceUri(deviceAddress);
        JsonObject tokens = data(post(append(cloudUrl, "/v3/auth/refresh_tokens"),
                Map.of("userId", auth.userId, "ssoToken", auth.token, "appId", "wx6e1af3fa84fbe523"), Map.of(), "Session refresh"), "Session refresh").getAsJsonObject();
        String saas = text(tokens, "saas_token", "saasToken"), cognito = text(tokens, "cognito_token", "cognitoToken");
        if (saas == null || cognito == null) throw new TclException("TCL did not return session tokens");
        URI endpoint = iotUri(text(tokens, "mqtt_endpoint", "mqttEndpoint"), region);
        String identity;
        try {
            identity = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(cognito.split("\\.")[1]), StandardCharsets.UTF_8))
                    .getAsJsonObject().get("sub").getAsString();
        } catch (RuntimeException e) { throw new TclException("Invalid TCL identity token"); }
        JsonObject credentials = object(post(URI.create("https://cognito-identity." + region + ".amazonaws.com/"),
                Map.of("IdentityId", identity, "Logins", Map.of("cognito-identity.amazonaws.com", cognito)),
                Map.of("X-Amz-Target", "AWSCognitoIdentityService.GetCredentialsForIdentity", "Content-Type", "application/x-amz-json-1.1"), "AWS credentials"), "Credentials");
        try {
            var aws = new AwsV4.Credentials(credentials.get("AccessKeyId").getAsString(), credentials.get("SecretKey").getAsString(),
                    credentials.get("SessionToken").getAsString(), Instant.ofEpochSecond(credentials.get("Expiration").getAsLong()));
            session = new Session(region, deviceUrl, endpoint, saas, jwtExpires(saas, "expiredDate", now.plusSeconds(900)), aws);
        } catch (RuntimeException e) { throw new TclException("Invalid AWS session credentials"); }
        catalogUntil = Instant.EPOCH;
        nextAuthentication = Instant.EPOCH;
    }
    private static URI append(URI base, String path) { return URI.create(base.toString().replaceAll("/+$", "") + path); }
    private Map<String, String> tclHeaders() {
        String timestamp = Long.toString(clock.millis()), nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return Map.of("platform", "android", "appversion", "5.4.1", "thomeversion", "4.8.1", "accept-language", "en",
                "accesstoken", session.saasToken, "timestamp", timestamp, "nonce", nonce,
                "sign", AwsV4.digest("MD5", (timestamp + nonce + session.saasToken).getBytes(StandardCharsets.UTF_8)));
    }
    private JsonObject device(String id) {
        if (!clock.instant().isBefore(catalogUntil)) {
            var entries = data(post(append(session.deviceUrl, "/v3/user/get_things"), Map.of(), tclHeaders(), "Device list"), "Device list");
            var updated = new HashMap<String, JsonObject>();
            if (!entries.isJsonArray()) throw new TclException("Invalid device list");
            for (JsonElement entry : entries.getAsJsonArray()) {
                JsonObject item = entry.getAsJsonObject(); String itemId = text(item, "device_id", "deviceId");
                if (itemId != null) updated.put(itemId, item);
            }
            catalog = Map.copyOf(updated); catalogUntil = clock.instant().plusSeconds(10);
        }
        JsonObject item = catalog.get(id);
        if (item == null) throw new TclException("Device ID was not found in this TCL account");
        String type = text(item, "device_name", "deviceName");
        if (type != null && !type.toLowerCase(java.util.Locale.ROOT).matches("(?:split ac(?: fresh air)?|portable ac|window ac|cylindrical ac|duct(?: ac)?)(?:-\\d+)?"))
            throw new TclException("Configured device is not a supported aircon type");
        return item;
    }
    private JsonObject aws(String method, String path, byte[] body) {
        URI uri = append(session.endpoint, path);
        var headers = AwsV4.sign(method, uri, body, session.credentials, session.region, clock.instant());
        headers.put("Content-Type", "application/json");
        return exchange(method, uri, headers, body, "AWS IoT");
    }
    public synchronized DeviceSnapshot read(String id) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ensureSession();
                JsonObject device = device(id);
                JsonObject shadow = aws("GET", "/things/" + AwsV4.encode(id) + "/shadow", new byte[0]);
                JsonObject state = object(shadow, "state");
                if (!state.has("reported") || !state.get("reported").isJsonObject()) throw new TclException("Device has no reported state");
                String name = text(device, "nick_name", "nickName", "device_name", "deviceName");
                return new DeviceSnapshot(id, name == null ? id : name, "1".equals(text(device, "is_online", "isOnline")),
                        object(state, "reported").deepCopy(), object(object(shadow, "metadata"), "reported").deepCopy(), clock.instant());
            } catch (TclException e) {
                if (!e.authentication() || attempt == 1 || auth == null) throw e;
                session = null; auth = null; nextAuthentication = Instant.EPOCH;
            }
        }
        throw new TclException("Status unavailable");
    }
    public synchronized void requestPower(String id, boolean on) { change(id, "powerSwitch", on ? 1 : 0); }
    public synchronized void requestSetpoint(String id, double celsius) {
        if (!Double.isFinite(celsius) || celsius != Math.rint(celsius) || celsius < 16 || celsius > 31)
            throw new TclException("Setpoint must be a whole number from 16 to 31 degrees Celsius");
        DeviceSnapshot before = read(id);
        int nativeValue = Double.valueOf(1).equals(before.number("temperatureType")) ? (int) Math.round(celsius * 1.8 + 32) : (int) celsius;
        change(id, "targetTemperature", nativeValue);
    }
    private void change(String id, String property, int value) {
        ensureSession();
        JsonObject item = device(id);
        if (!"1".equals(text(item, "is_online", "isOnline"))) throw new TclException("Device is offline; no command sent");
        byte[] body = JSON.toJson(Map.of("state", Map.of("desired", Map.of(property, value)),
                "clientToken", "mobile_" + clock.instant().getEpochSecond())).getBytes(StandardCharsets.UTF_8);
        // Publish is never retried automatically: a network failure can leave its outcome uncertain.
        aws("POST", "/topics/" + AwsV4.encode("$aws/things/" + id + "/shadow/update") + "?qos=1", body);
    }
    @Override public synchronized void close() {
        closed = true; session = null; auth = null; catalog = Map.of();
    }
}
