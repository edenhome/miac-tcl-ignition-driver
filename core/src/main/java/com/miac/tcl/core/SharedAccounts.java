package com.miac.tcl.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Reference-counted, credential-specific sessions shared by device connections. */
public final class SharedAccounts implements AutoCloseable {
    private final Map<String, Entry> accounts = new HashMap<>();
    private final BiFunction<String, Supplier<char[]>, TclCloudClient> factory;
    private static final class Entry {
        final TclCloudClient client; int users;
        Entry(TclCloudClient client) { this.client = client; }
    }
    public SharedAccounts() { this(TclCloudClient::new); }
    public SharedAccounts(BiFunction<String, Supplier<char[]>, TclCloudClient> factory) { this.factory = factory; }
    public synchronized Lease acquire(String email, Supplier<char[]> password) {
        char[] chars = password.get();
        if (chars == null || chars.length == 0) throw new TclException("Password is required");
        byte[] bytes = new String(chars).getBytes(StandardCharsets.UTF_8);
        String key;
        try { key = email.trim().toLowerCase(Locale.ROOT) + ":" + AwsV4.sha256(bytes); }
        finally { Arrays.fill(chars, '\0'); Arrays.fill(bytes, (byte) 0); }
        Entry entry = accounts.computeIfAbsent(key, ignored -> new Entry(factory.apply(email.trim(), password)));
        entry.users++;
        return new Lease(key, entry.client);
    }
    public final class Lease implements AutoCloseable {
        private final String key; private final TclCloudClient client; private boolean released;
        private Lease(String key, TclCloudClient client) { this.key = key; this.client = client; }
        public TclCloudClient client() { return client; }
        @Override public void close() {
            synchronized (SharedAccounts.this) {
                if (released) return;
                released = true;
                Entry entry = accounts.get(key);
                if (entry != null && --entry.users == 0) { accounts.remove(key); entry.client.close(); }
            }
        }
    }
    @Override public synchronized void close() { accounts.values().forEach(e -> e.client.close()); accounts.clear(); }
}
