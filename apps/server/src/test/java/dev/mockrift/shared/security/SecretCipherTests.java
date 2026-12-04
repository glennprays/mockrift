package dev.mockrift.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.mockrift.shared.security.SecretCipher.Purpose;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class SecretCipherTests {

  private static byte[] key(int fill) {
    byte[] b = new byte[32];
    java.util.Arrays.fill(b, (byte) fill);
    return b;
  }

  @Test
  void roundTripsAndUsesFreshIvs() {
    SecretCipher c = new SecretCipher(key(1));
    String a = c.encrypt(Purpose.AI_PROVIDER_KEY, null, "test-key-not-real");
    String b = c.encrypt(Purpose.AI_PROVIDER_KEY, null, "test-key-not-real");
    assertThat(a).startsWith("v2:").doesNotContain("test-key-not-real");
    assertThat(a).isNotEqualTo(b);
    assertThat(c.decrypt(Purpose.AI_PROVIDER_KEY, null, a)).isEqualTo("test-key-not-real");
    assertThat(c.decrypt(Purpose.AI_PROVIDER_KEY, null, b)).isEqualTo("test-key-not-real");
  }

  @Test
  void aValueIsBoundToItsPurposeAndContext() {
    SecretCipher c = new SecretCipher(key(1));
    String stored = c.encrypt(Purpose.SIGNING_SECRET, "mock-a", "s3cret");
    assertThat(c.decrypt(Purpose.SIGNING_SECRET, "mock-a", stored)).isEqualTo("s3cret");
    assertThatThrownBy(() -> c.decrypt(Purpose.SIGNING_SECRET, "mock-b", stored))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
    assertThatThrownBy(() -> c.decrypt(Purpose.AI_PROVIDER_KEY, "mock-a", stored))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  /** Ciphertext written by P3-01: "v1:" with the fixed associated data, no context. */
  @Test
  void legacyV1AiCiphertextStaysReadable() throws GeneralSecurityException {
    byte[] raw = key(7);
    byte[] iv = new byte[12];
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(raw, "AES"), new GCMParameterSpec(128, iv));
    cipher.updateAAD("mockrift:ai-provider-key".getBytes(StandardCharsets.UTF_8));
    byte[] ct = cipher.doFinal("legacy-key".getBytes(StandardCharsets.UTF_8));
    byte[] all = new byte[iv.length + ct.length];
    System.arraycopy(iv, 0, all, 0, iv.length);
    System.arraycopy(ct, 0, all, iv.length, ct.length);
    String stored = "v1:" + Base64.getEncoder().encodeToString(all);

    SecretCipher c = new SecretCipher(raw);
    assertThat(c.decrypt(Purpose.AI_PROVIDER_KEY, null, stored)).isEqualTo("legacy-key");
    assertThatThrownBy(() -> c.decrypt(Purpose.SIGNING_SECRET, "x", stored))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  @Test
  void tamperedCiphertextIsUnreadable() {
    SecretCipher c = new SecretCipher(key(1));
    byte[] raw = Base64.getDecoder().decode(c.encrypt(Purpose.AI_PROVIDER_KEY, null, "secret").substring(3));
    raw[raw.length - 1] ^= 1;
    String bad = "v2:" + Base64.getEncoder().encodeToString(raw);
    assertThatThrownBy(() -> c.decrypt(Purpose.AI_PROVIDER_KEY, null, bad))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  @Test
  void otherMasterKeyAndForeignFormatsAreUnreadable() {
    String stored = new SecretCipher(key(1)).encrypt(Purpose.AI_PROVIDER_KEY, null, "secret");
    SecretCipher other = new SecretCipher(key(2));
    assertThatThrownBy(() -> other.decrypt(Purpose.AI_PROVIDER_KEY, null, stored))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
    assertThatThrownBy(() -> other.decrypt(Purpose.AI_PROVIDER_KEY, null, "plain"))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
    assertThatThrownBy(() -> other.decrypt(Purpose.AI_PROVIDER_KEY, null, "v2:!!!"))
        .isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  @Test
  void badKeyMaterialFailsStartup() {
    assertThatThrownBy(() -> SecretCipher.parseKey("abc", "MOCKRIFT_SECRET_KEY"))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("MOCKRIFT_SECRET_KEY");
    assertThatThrownBy(() -> SecretCipher.parseKey(Base64.getEncoder().encodeToString(new byte[16]), "k"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new SecretCipher(new byte[16])).isInstanceOf(IllegalStateException.class);
  }
}
