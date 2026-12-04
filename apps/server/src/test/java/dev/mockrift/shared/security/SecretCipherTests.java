package dev.mockrift.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class SecretCipherTests {

  private static String key(int fill) {
    byte[] b = new byte[32];
    java.util.Arrays.fill(b, (byte) fill);
    return Base64.getEncoder().encodeToString(b);
  }

  @Test
  void roundTripsAndUsesFreshIvs() {
    SecretCipher c = new SecretCipher(key(1));
    String a = c.encrypt("test-key-not-real");
    String b = c.encrypt("test-key-not-real");
    assertThat(a).startsWith("v1:").doesNotContain("test-key-not-real");
    assertThat(a).isNotEqualTo(b);
    assertThat(c.decrypt(a)).isEqualTo("test-key-not-real");
    assertThat(c.decrypt(b)).isEqualTo("test-key-not-real");
  }

  @Test
  void tamperedCiphertextIsUnreadable() {
    SecretCipher c = new SecretCipher(key(1));
    byte[] raw = Base64.getDecoder().decode(c.encrypt("secret").substring(3));
    raw[raw.length - 1] ^= 1;
    String bad = "v1:" + Base64.getEncoder().encodeToString(raw);
    assertThatThrownBy(() -> c.decrypt(bad)).isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  @Test
  void otherMasterKeyAndForeignFormatsAreUnreadable() {
    String stored = new SecretCipher(key(1)).encrypt("secret");
    SecretCipher other = new SecretCipher(key(2));
    assertThatThrownBy(() -> other.decrypt(stored)).isInstanceOf(SecretCipher.UnreadableSecretException.class);
    assertThatThrownBy(() -> other.decrypt("plain")).isInstanceOf(SecretCipher.UnreadableSecretException.class);
    assertThatThrownBy(() -> other.decrypt("v1:!!!")).isInstanceOf(SecretCipher.UnreadableSecretException.class);
  }

  @Test
  void blankKeyMeansUnavailableAndBadKeyFailsStartup() {
    SecretCipher none = new SecretCipher("");
    assertThat(none.available()).isFalse();
    assertThatThrownBy(() -> none.encrypt("x")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new SecretCipher("abc")).isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("MOCKRIFT_SECRET_KEY");
    assertThatThrownBy(() -> new SecretCipher(Base64.getEncoder().encodeToString(new byte[16])))
        .isInstanceOf(IllegalStateException.class);
  }
}
