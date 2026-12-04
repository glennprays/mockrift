package dev.mockrift.sandboxes.importing;

/** An import document that cannot be used; rendered as 422 with {@link #code()}. */
public class ImportException extends RuntimeException {

  private final String code;

  public ImportException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
