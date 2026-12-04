package dev.mockrift.simulation.delivery;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Signs callback bodies: Mockrift-Signature is v1=hex(HMAC-SHA256(secret,
 * timestamp + "." + body)) with the per-sandbox secret (ADR-0008). Receivers
 * verify the signature and reject timestamps outside their tolerance.
 */
@Component
public class CallbackSigner {

  private final SandboxSecretRepository secrets;

  public CallbackSigner(SandboxSecretRepository secrets) {
    this.secrets = secrets;
  }

  public java.util.Optional<String> sign(UUID sandboxId, String timestamp, String body) {
    return secrets.find(sandboxId).map(secret -> compute(secret, timestamp, body));
  }

  /** The signature for a known secret; also what a receiver computes to verify. */
  public static String compute(String secret, String timestamp, String body) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
      return "v1=" + HexFormat.of().formatHex(digest);
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
    }
  }
}
