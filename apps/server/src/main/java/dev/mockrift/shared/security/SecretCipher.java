package dev.mockrift.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM encryption for secrets stored in the database (ADR-0010, ADR-0012).
 * Stored form: {@code v2:} + base64(iv12 || ciphertext+tag). The associated data binds a value to its
 * {@link Purpose} and an optional context (for example the mock id), so a ciphertext cannot be moved
 * between uses. {@code v1:} values written by P3-01 (AI provider key, fixed associated data) stay readable.
 * Built by {@link SecurityConfiguration}; the master key is never null.
 */
public class SecretCipher {

  /** What a ciphertext is for; part of the associated data. */
  public enum Purpose {
    AI_PROVIDER_KEY("mockrift:ai-provider-key"),
    SIGNING_SECRET("mockrift:signing-secret");

    private final String label;

    Purpose(String label) {
      this.label = label;
    }
  }

  /** Stored value cannot be decrypted (wrong key, corrupt, unknown format, wrong purpose). */
  public static class UnreadableSecretException extends RuntimeException {
    public UnreadableSecretException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private static final String V1 = "v1:";
  private static final String V2 = "v2:";
  private static final int IV_BYTES = 12;
  private static final int TAG_BITS = 128;

  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  public SecretCipher(byte[] rawKey) {
    if (rawKey == null || rawKey.length != 32) {
      throw new IllegalStateException("the master key must be exactly 32 bytes");
    }
    this.key = new SecretKeySpec(rawKey, "AES");
  }

  /** Parses the base64 form used by MOCKRIFT_SECRET_KEY and the key file. */
  public static byte[] parseKey(String base64, String source) {
    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(base64.trim());
    } catch (IllegalArgumentException e) {
      raw = null;
    }
    if (raw == null || raw.length != 32) {
      throw new IllegalStateException(source + " must be base64 of exactly 32 bytes (openssl rand -base64 32)");
    }
    return raw;
  }

  public String encrypt(Purpose purpose, String context, String plaintext) {
    try {
      byte[] iv = new byte[IV_BYTES];
      random.nextBytes(iv);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
      cipher.updateAAD(aad(purpose, context));
      byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      byte[] out = new byte[iv.length + ct.length];
      System.arraycopy(iv, 0, out, 0, iv.length);
      System.arraycopy(ct, 0, out, iv.length, ct.length);
      return V2 + Base64.getEncoder().encodeToString(out);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("encryption failed", e);
    }
  }

  public String decrypt(Purpose purpose, String context, String stored) {
    if (stored == null) {
      throw new UnreadableSecretException("unknown secret format", null);
    }
    byte[] aad;
    String body;
    if (stored.startsWith(V2)) {
      aad = aad(purpose, context);
      body = stored.substring(V2.length());
    } else if (stored.startsWith(V1) && purpose == Purpose.AI_PROVIDER_KEY) {
      aad = Purpose.AI_PROVIDER_KEY.label.getBytes(StandardCharsets.UTF_8);
      body = stored.substring(V1.length());
    } else {
      throw new UnreadableSecretException("unknown secret format", null);
    }
    try {
      byte[] in = Base64.getDecoder().decode(body);
      if (in.length <= IV_BYTES) {
        throw new UnreadableSecretException("secret too short", null);
      }
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
      cipher.updateAAD(aad);
      return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException | AEADBadTagException e) {
      throw new UnreadableSecretException("secret cannot be decrypted", e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("decryption failed", e);
    }
  }

  private static byte[] aad(Purpose purpose, String context) {
    String text = context == null ? purpose.label : purpose.label + ":" + context;
    return text.getBytes(StandardCharsets.UTF_8);
  }
}
