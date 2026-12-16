package com.miac.tcl.core;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TclCloudClientTest {
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-02T03:04:05Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
    static final class FakeCloud implements JsonTransport {
        final MutableClock clock = new MutableClock();
        int logins, refreshes, credentials, catalogs, writes;
        boolean online = true, rejectLogin, rejectWrites, applyWrites = true;
        int getAuthenticationFailures;
        final Map<String, JsonObject> reports = new HashMap<>();
        String lastTopic, loginDigest;
        JsonObject lastDesired;
        FakeCloud() {
            reports.put("test-alpha", JsonParser.parseString("{\"powerSwitch\":1,\"targetTemperature\":25,\"currentTemperature\":28,\"temperatureType\":0}").getAsJsonObject());
            reports.put("test-bravo", reports.get("test-alpha").deepCopy());
        }
        String jwt(String claim, Object value) {
            return "header." + Base64.getUrlEncoder().withoutPadding().encodeToString(new Gson().toJson(Map.of(claim, value)).getBytes(StandardCharsets.UTF_8)) + ".signature";
        }
        Response ok(Object object) { return new Response(200, new Gson().toJson(object)); }
        Response data(Object object) { return ok(Map.of("code", 0, "data", object)); }
        public Response exchange(String method, URI uri, Map<String,String> headers, byte[] body) {
            String path = uri.getPath();
            if (uri.equals(TclCloudClient.LOGIN)) {
                logins++;
                loginDigest = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject().get("password").getAsString();
                return rejectLogin ? ok(Map.of("status",0,"message","sensitive value must not appear"))
                        : ok(Map.of("status",1,"token",jwt("exp", clock.instant().plusSeconds(3600).getEpochSecond()),"user",Map.of("username","test-user")));
            }
            if (uri.equals(TclCloudClient.CLOUD)) return data(Map.of("cloud_url","https://cloud.tcljd.com","device_url","https://device.tcljd.com","cloud_region","ap-southeast-1"));
            if (path.endsWith("refresh_tokens")) {
                refreshes++;
                return data(Map.of("saasToken", jwt("expiredDate",clock.instant().plusSeconds(3600).getEpochSecond()),
                        "cognitoToken",jwt("sub","ap-southeast-1:identity"),"mqttEndpoint","sample-ats.iot.ap-southeast-1.amazonaws.com"));
            }
            if (uri.getHost().startsWith("cognito-identity")) {
                credentials++;
                return ok(Map.of("Credentials",Map.of("AccessKeyId","test-access","SecretKey","test-secret","SessionToken","test-token",
                        "Expiration",clock.instant().plusSeconds(120).getEpochSecond())));
            }
            if (path.endsWith("get_things")) {
                catalogs++;
                return data(List.of(Map.of("deviceId","test-alpha","nickName","Test A","deviceName","Split AC","isOnline",online ? 1 : 0),
                        Map.of("deviceId","test-bravo","nickName","Test B","deviceName","Split AC","isOnline",1)));
            }
            if (method.equals("GET") && path.endsWith("/shadow")) {
                if (getAuthenticationFailures-- > 0) return new Response(403,"{}");
                String id = path.split("/")[2];
                return ok(Map.of("state",Map.of("reported",reports.get(id)),"metadata",Map.of("reported",Map.of("currentTemperature",Map.of("timestamp",100)))));
            }
            if (method.equals("POST") && path.startsWith("/topics/")) {
                writes++; lastTopic = path.substring(8);
                if (rejectWrites) return new Response(403,"{}");
                lastDesired = JsonParser.parseString(new String(body,StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("state").getAsJsonObject("desired");
                if (applyWrites) lastDesired.entrySet().forEach(entry -> reports.get("test-alpha").add(entry.getKey(),entry.getValue()));
                return ok(Map.of());
            }
            throw new AssertionError("Unexpected fake request: " + method + " " + uri.getHost() + path);
        }
        TclCloudClient client() { return new TclCloudClient("user@example.invalid", () -> "example-password".toCharArray(), this, clock); }
    }
    @Test void loginReadAndMetadataUseTheCorrectDevice() {
        var cloud = new FakeCloud();
        var client = cloud.client();
        var snapshot = client.read("test-alpha");
        assertEquals("Test A",snapshot.name()); assertTrue(snapshot.online()); assertTrue(snapshot.power());
        assertEquals(25, snapshot.celsius("targetTemperature"));
        assertEquals(Instant.ofEpochSecond(100), snapshot.changedAt("currentTemperature"));
        assertEquals(AwsV4.digest("MD5", "example-password".getBytes(StandardCharsets.UTF_8)),cloud.loginDigest);
        client.read("test-bravo");
        assertEquals(1,cloud.logins); assertEquals(1,cloud.catalogs);
    }
    @Test void credentialsRefreshBeforeExpiryWithoutRepeatingAccountLogin() {
        var cloud = new FakeCloud(); var client = cloud.client(); client.read("test-alpha");
        cloud.clock.now = cloud.clock.now.plusSeconds(70); client.read("test-alpha");
        assertEquals(1,cloud.logins); assertEquals(2,cloud.refreshes); assertEquals(2,cloud.credentials);
    }
    @Test void rejectedLoginBacksOffAndDoesNotExposeResponseText() {
        var cloud = new FakeCloud(); cloud.rejectLogin = true; var client = cloud.client();
        var error = assertThrows(TclException.class, () -> client.read("test-alpha"));
        assertFalse(error.getMessage().contains("sensitive"));
        assertThrows(TclException.class, () -> client.read("test-alpha"));
        assertTrue(cloud.logins <= 2); // One read may refresh once on an authentication rejection.
    }
    @Test void commandsPublishOnlyTheRequestedPropertyAndTarget() {
        var cloud = new FakeCloud(); var client = cloud.client();
        client.requestSetpoint("test-alpha",26);
        assertEquals("$aws/things/test-alpha/shadow/update",cloud.lastTopic);
        assertEquals(Set.of("targetTemperature"),cloud.lastDesired.keySet());
        assertEquals(26,client.read("test-alpha").celsius("targetTemperature"));
        client.requestPower("test-alpha",false);
        assertEquals(Set.of("powerSwitch"),cloud.lastDesired.keySet());
        assertFalse(client.read("test-alpha").power());
        assertEquals(25,client.read("test-bravo").celsius("targetTemperature"));
    }
    @Test void invalidOfflineAndMissingDeviceCommandsDoNotPublish() {
        var cloud = new FakeCloud(); var client = cloud.client();
        for (double value : new double[]{15,32,25.5,Double.NaN,Double.POSITIVE_INFINITY})
            assertThrows(TclException.class, () -> client.requestSetpoint("test-alpha",value));
        assertThrows(TclException.class, () -> client.requestPower("not-in-account",false));
        cloud.online = false; cloud.clock.now = cloud.clock.now.plusSeconds(11);
        assertThrows(TclException.class, () -> client.requestPower("test-alpha",false));
        assertEquals(0,cloud.writes);
    }
    @Test void writeFailureIsNotAutomaticallyResent() {
        var cloud = new FakeCloud(); cloud.rejectWrites = true;
        assertThrows(TclException.class, () -> cloud.client().requestPower("test-alpha",false));
        assertEquals(1,cloud.writes);
    }
    @Test void writeAcknowledgementDoesNotReplaceReportedValues() {
        var cloud = new FakeCloud(); cloud.applyWrites = false; var client = cloud.client();
        client.requestSetpoint("test-alpha",26);
        assertEquals(25,client.read("test-alpha").celsius("targetTemperature"));
    }
    @Test void unexpectedHostsAreRejected() {
        assertThrows(TclException.class, () -> TclCloudClient.serviceUri("https://tcljd.com.attacker.invalid"));
        assertThrows(TclException.class, () -> TclCloudClient.serviceUri("http://cloud.tcljd.com"));
        assertThrows(TclException.class, () -> TclCloudClient.iotUri("https://evil.invalid","ap-southeast-1"));
    }
    @Test void identicalAccountsShareAndReleaseOneSession() {
        AtomicInteger count = new AtomicInteger();
        var pool = new SharedAccounts((email,password) -> { count.incrementAndGet(); return new FakeCloud().client(); });
        var a = pool.acquire("user@example.invalid", () -> "sample".toCharArray());
        var b = pool.acquire("USER@example.invalid", () -> "sample".toCharArray());
        assertSame(a.client(),b.client()); assertEquals(1,count.get());
        a.close(); assertNotNull(b.client().read("test-alpha")); b.close();
        assertThrows(TclException.class, () -> b.client().read("test-alpha"));
        pool.close();
    }
}
