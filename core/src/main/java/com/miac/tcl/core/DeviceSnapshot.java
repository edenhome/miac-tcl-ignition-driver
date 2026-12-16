package com.miac.tcl.core;

import com.google.gson.JsonObject;
import java.time.Instant;

public record DeviceSnapshot(String deviceId, String name, boolean online, JsonObject reported,
        JsonObject metadata, Instant fetchedAt) {
    public Object value(String property) {
        var value = reported.get(property);
        if (value == null || value.isJsonNull()) return null;
        return value.isJsonPrimitive() ? value.getAsJsonPrimitive().isNumber() ? value.getAsNumber()
                : value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : value.getAsString() : value.toString();
    }
    public boolean power() { return number("powerSwitch") != null && number("powerSwitch") == 1; }
    public Double number(String property) {
        var value = reported.get(property);
        try { return value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() ? null : value.getAsDouble(); }
        catch (RuntimeException e) { return null; }
    }
    public Double celsius(String property) {
        Double value = number(property);
        if (value == null || !Double.isFinite(value)) return null;
        return Double.valueOf(1).equals(number("temperatureType")) ? (value - 32) / 1.8 : value;
    }
    public Instant changedAt(String property) {
        try { return Instant.ofEpochSecond(metadata.getAsJsonObject(property).get("timestamp").getAsLong()); }
        catch (RuntimeException e) { return null; }
    }
}
