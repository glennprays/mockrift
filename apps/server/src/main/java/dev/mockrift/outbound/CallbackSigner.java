package dev.mockrift.outbound;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies: Mockrift-Signature is v1=hex(HMAC-SHA256(secret, timestamp + "." + body)) with the mock's
 * signing secret (ADR-0008). Receivers verify the signature and reject timestamps outside their tolerance.
 */
public final class CallbackSigner {

  private CallbackSigner() {}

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
