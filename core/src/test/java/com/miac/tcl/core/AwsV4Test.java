package com.miac.tcl.core;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AwsV4Test {
    // Public AWS documentation example credentials, not usable account keys.
    private final AwsV4.Credentials credentials = new AwsV4.Credentials("AKIDEXAMPLE",
            "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", "TESTTOKEN", Instant.MAX);
    private final Instant now = Instant.parse("2026-01-02T03:04:05Z");
    @Test void statusSignatureMatchesBotocore() {
        var headers = AwsV4.sign("GET", URI.create("https://sample-ats.iot.ap-southeast-1.amazonaws.com/things/test-device/shadow"),
                new byte[0], credentials, "ap-southeast-1", now);
        assertTrue(headers.get("Authorization").endsWith("Signature=6f7f27b569d8a0a683ad52450de259164de534f650ff00904f9e916c3b3db951"));
    }
    @Test void encodedPublishSignatureMatchesBotocore() {
        byte[] body = "{\"state\":{\"desired\":{\"powerSwitch\":0}}}".getBytes(StandardCharsets.UTF_8);
        var headers = AwsV4.sign("POST", URI.create("https://sample-ats.iot.ap-southeast-1.amazonaws.com/topics/%24aws%2Fthings%2Ftest-device%2Fshadow%2Fupdate?qos=1"),
                body, credentials, "ap-southeast-1", now);
        assertTrue(headers.get("Authorization").endsWith("Signature=de731dc29fcc7d46806ec68c654faf9545b3c74d816b13c9e7c15c2a7e9171a4"));
    }
    @Test void credentialsAreNotPrintable() { assertEquals("AwsCredentials[redacted]", credentials.toString()); }
}
