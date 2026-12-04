package dev.mockrift.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MasterKeyStoreTests {

  @TempDir
  Path dir;

  @Test
  void firstBootCreatesAnOwnerOnlyKeyAndLaterBootsReuseIt() throws IOException {
    Path file = dir.resolve("data/secret.key");
    MasterKeyStore.Resolved first = MasterKeyStore.resolve("", file, false);
    assertThat(first.created()).isTrue();
    assertThat(first.key()).hasSize(32);
    assertThat(Files.getPosixFilePermissions(file))
        .isEqualTo(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
    try (var tmp = Files.list(file.getParent())) {
      assertThat(tmp.map(p -> p.getFileName().toString())).containsExactly("secret.key");
    }

    MasterKeyStore.Resolved second = MasterKeyStore.resolve("", file, true);
    assertThat(second.created()).isFalse();
    assertThat(second.key()).isEqualTo(first.key());
  }

  @Test
  void environmentKeyWinsAndNeverWritesAFile() {
    byte[] env = new byte[32];
    Arrays.fill(env, (byte) 9);
    Path file = dir.resolve("secret.key");
    MasterKeyStore.Resolved r = MasterKeyStore.resolve(Base64.getEncoder().encodeToString(env), file, true);
    assertThat(r.key()).isEqualTo(env);
    assertThat(file).doesNotExist();
  }

  @Test
  void neverGeneratesANewKeyWhileCiphertextExists() {
    Path file = dir.resolve("secret.key");
    assertThatThrownBy(() -> MasterKeyStore.resolve("", file, true))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("refusing to generate");
    assertThat(file).doesNotExist();
  }

  @Test
  void aCorruptKeyFileFailsAndIsLeftUntouched() throws IOException {
    Path file = dir.resolve("secret.key");
    Files.writeString(file, "not a key");
    assertThatThrownBy(() -> MasterKeyStore.resolve("", file, false)).isInstanceOf(IllegalStateException.class);
    assertThat(Files.readString(file)).isEqualTo("not a key");
  }

  @Test
  void aBadEnvironmentKeyFailsStartup() {
    assertThatThrownBy(() -> MasterKeyStore.resolve("abc", dir.resolve("secret.key"), false))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("MOCKRIFT_SECRET_KEY");
  }
}
