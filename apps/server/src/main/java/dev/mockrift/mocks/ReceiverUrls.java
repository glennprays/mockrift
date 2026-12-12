package dev.mockrift.mocks;

import java.net.URI;

/** Syntax of a webhook receiver URL; whether its host is allowed is the callback policy's decision. */
public final class ReceiverUrls {

  private ReceiverUrls() {}

  /** A plain-words problem, or null when the URL is well formed. */
  public static String problem(String url) {
    if (url == null || url.isBlank()) {
      return "Enter the receiver's URL.";
    }
    if (url.length() > 2048) {
      return "The URL is too long.";
    }
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException e) {
      return "That is not a valid URL.";
    }
    String scheme = uri.getScheme();
    if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) || uri.getHost() == null) {
      return "Use an http or https URL with a host.";
    }
    if (uri.getRawUserInfo() != null) {
      return "Leave credentials out of the URL.";
    }
    return null;
  }
}
