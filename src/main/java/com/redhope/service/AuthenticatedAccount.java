package com.redhope.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import org.springframework.security.core.GrantedAuthority;

/** Captures the credential version used during authentication, even after credentials are erased. */
public final class AuthenticatedAccount extends org.springframework.security.core.userdetails.User {
    private final String credentialVersion;

    public AuthenticatedAccount(String email, String password, boolean enabled, Collection<? extends GrantedAuthority> authorities) {
        super(email, password, enabled, true, true, true, authorities);
        credentialVersion = fingerprint(password);
    }

    public String credentialVersion() { return credentialVersion; }

    public static String fingerprint(String hash) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(hash.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
