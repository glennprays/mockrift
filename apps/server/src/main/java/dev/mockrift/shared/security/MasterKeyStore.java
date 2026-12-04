package dev.mockrift.shared.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

/**
 * Resolves the server master key (ADR-0012): MOCKRIFT_SECRET_KEY wins; otherwise the key file in the data
 * volume; otherwise a new key is generated into that file with an atomic no-overwrite create and owner-only
 * permissions. An existing key is never overwritten or regenerated.
 */
public final class MasterKeyStore {

  private MasterKeyStore() {}

  public record Resolved(byte[] key, String source, boolean created) {}

  /**
   * @param envKey            value of MOCKRIFT_SECRET_KEY, blank when unset
   * @param keyFile           the key file in the data volume
   * @param ciphertextExists  whether the database already holds encrypted values; a new key must not be
   *                          generated then, because nothing could be decrypted with it
   */
  public static Resolved resolve(String envKey, Path keyFile, boolean ciphertextExists) {
    if (envKey != null && !envKey.isBlank()) {
      return new Resolved(SecretCipher.parseKey(envKey, "MOCKRIFT_SECRET_KEY"), "MOCKRIFT_SECRET_KEY", false);
    }
    try {
      if (Files.exists(keyFile)) {
        return new Resolved(read(keyFile), keyFile.toString(), false);
      }
      if (ciphertextExists) {
        throw new IllegalStateException("encrypted secrets exist in the database but no master key was found ("
            + keyFile + " is missing and MOCKRIFT_SECRET_KEY is unset); refusing to generate a new key");
      }
      byte[] fresh = new byte[32];
      new SecureRandom().nextBytes(fresh);
      if (create(keyFile, fresh)) {
        return new Resolved(fresh, keyFile.toString(), true);
      }
      // another process created it first: use theirs
      return new Resolved(read(keyFile), keyFile.toString(), false);
    } catch (IOException e) {
      throw new IllegalStateException("cannot access the master key file " + keyFile + ": " + e.getMessage(), e);
    }
  }

  private static byte[] read(Path file) throws IOException {
    return SecretCipher.parseKey(Files.readString(file, StandardCharsets.US_ASCII), file.toString());
  }

  /** Returns false when the file already exists. */
  private static boolean create(Path target, byte[] key) throws IOException {
    Path dir = target.toAbsolutePath().getParent();
    if (!Files.isDirectory(dir)) {
      Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(
          Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)));
    }
    Path tmp = Files.createTempFile(dir, ".secret-key-", ".tmp", PosixFilePermissions.asFileAttribute(
        Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)));
    try {
      Files.writeString(tmp, Base64.getEncoder().encodeToString(key) + "\n", StandardCharsets.US_ASCII);
      try {
        Files.createLink(target, tmp); // atomic and never overwrites
        return true;
      } catch (FileAlreadyExistsException e) {
        return false;
      }
    } finally {
      Files.deleteIfExists(tmp);
    }
  }
}
