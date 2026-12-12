package dev.mockrift.mocks;

import java.util.Map;

/** A call as the evaluator sees it. Header names are lower case; credentials are already removed. */
public record CallRequest(String method, String path, Map<String, String> query, Map<String, String> headers, byte[] body) {

  public String header(String name) {
    return headers.get(name.toLowerCase(java.util.Locale.ROOT));
  }
}
