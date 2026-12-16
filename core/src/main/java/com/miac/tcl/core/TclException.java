package com.miac.tcl.core;

/** Safe, stage-only errors: never include response bodies, credentials or tokens. */
public final class TclException extends RuntimeException {
    private final boolean authentication;
    public TclException(String message) { this(message, false); }
    public TclException(String message, boolean authentication) {
        super(message);
        this.authentication = authentication;
    }
    public boolean authentication() { return authentication; }
}
