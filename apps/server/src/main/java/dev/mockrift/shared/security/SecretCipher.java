package dev.mockrift.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM encryption for secrets stored in the database (ADR-0010).
 * Stored form: {@code v1:} + base64(iv12 || ciphertext+tag). Unavailable without MOCKRIFT_SECRET_KEY.
 */
@Component
public class SecretCipher {

  /** Stored value cannot be decrypted (wrong key, corrupt, unknown format). */
  public static class UnreadableSecretException extends RuntimeException {
    public UnreadableSecretException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private static final String PREFIX = "v1:";
  private static final byte[] AAD = "mockrift:ai-provider-key".getBytes(StandardCharsets.UTF_8);
  private static final int IV_BYTES = 12;
  private static final int TAG_BITS = 128;

  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  public SecretCipher(@Value("${mockrift.security.secret-key:}") String base64Key) {
    if (base64Key == null || base64Key.isBlank()) {
      this.key = null;
      return;
    }
    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(base64Key.trim());
    } catch (IllegalArgumentException e) {
      raw = null;
    }
    if (raw == null || raw.length != 32) {
      throw new IllegalStateException(
          "MOCKRIFT_SECRET_KEY must be base64 of exactly 32 bytes (openssl rand -base64 32)");
    }
    this.key = new SecretKeySpec(raw, "AES");
  }

  public boolean available() {
    return key != null;
  }

  public String encrypt(String plaintext) {
    requireAvailable();
    try {
      byte[] iv = new byte[IV_BYTES];
      random.nextBytes(iv);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
      cipher.updateAAD(AAD);
      byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      byte[] out = new byte[iv.length + ct.length];
      System.arraycopy(iv, 0, out, 0, iv.length);
      System.arraycopy(ct, 0, out, iv.length, ct.length);
      return PREFIX + Base64.getEncoder().encodeToString(out);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("encryption failed", e);
    }
  }

  public String decrypt(String stored) {
    requireAvailable();
    if (stored == null || !stored.startsWith(PREFIX)) {
      throw new UnreadableSecretException("unknown secret format", null);
    }
    try {
      byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
      if (in.length <= IV_BYTES) {
        throw new UnreadableSecretException("secret too short", null);
      }
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
      cipher.updateAAD(AAD);
      return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException | AEADBadTagException e) {
      throw new UnreadableSecretException("secret cannot be decrypted", e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("decryption failed", e);
    }
  }

  private void requireAvailable() {
    if (key == null) {
      throw new IllegalStateException("MOCKRIFT_SECRET_KEY is not configured");
    }
  }
}
