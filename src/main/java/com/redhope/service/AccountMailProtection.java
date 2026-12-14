package com.redhope.service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** An external 256-bit key protects retryable action links at rest; never persisted alongside ciphertext. */
@Component
public class AccountMailProtection {
    private final String configuredKey;
    private final SecureRandom random = new SecureRandom();
    public AccountMailProtection(@Value("${redhope.notifications.account-key:}") String configuredKey) { this.configuredKey=configuredKey; }
    public void validateKey() { key(); }
    private SecretKeySpec key() {
        try {
            byte[] decoded=Base64.getDecoder().decode(configuredKey);
            if (decoded.length!=32) throw new IllegalArgumentException();
            return new SecretKeySpec(decoded,"AES");
        } catch (RuntimeException ex) { throw new IllegalStateException("Configure the protected account-mail encryption key."); }
    }
    public String seal(String plaintext,String context) {
        try {
            byte[] nonce=new byte[12]; random.nextBytes(nonce);
            return "v1."+Base64.getEncoder().encodeToString(nonce)+"."+
                    Base64.getEncoder().encodeToString(cipher(Cipher.ENCRYPT_MODE,nonce,context).doFinal(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException("Account mail protection failed."); }
    }
    public String open(String sealed,String context) {
        try {
            String[] parts=sealed.split("\\.",-1);
            if (parts.length!=3 || !parts[0].equals("v1")) throw new IllegalArgumentException();
            byte[] nonce=Base64.getDecoder().decode(parts[1]);
            if (nonce.length!=12) throw new IllegalArgumentException();
            return new String(cipher(Cipher.DECRYPT_MODE,nonce,context).doFinal(Base64.getDecoder().decode(parts[2])),StandardCharsets.UTF_8);
        } catch (Exception ex) { throw new IllegalStateException("Account mail cannot be decrypted."); }
    }
    private Cipher cipher(int mode,byte[] nonce,String context) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode,key(),new GCMParameterSpec(128,nonce));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8)); return cipher;
    }
}
