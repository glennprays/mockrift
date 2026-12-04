package dev.mockrift.ai;

/** The AI provider failed or returned unusable output; rendered as 502 (ADR-0010). Never carries secrets. */
public class AiProviderException extends RuntimeException {

  private final String code;

  public AiProviderException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
