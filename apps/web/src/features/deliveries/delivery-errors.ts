/** Plain-language reason for a delivery error code; the code itself stays visible next to it. */
export function describeError(code: string | null | undefined): string | null {
  if (!code) return null;
  if (code.startsWith("HTTP_")) return `Receiver answered ${code.slice(5)}`;
  switch (code) {
    case "BLOCKED":
      return "Destination not allowed: add the host to MOCKRIFT_CALLBACKS_ALLOWED_HOSTS (link-local and metadata addresses are always refused)";
    case "SIGNING_SECRET_MISSING":
      return "Not sent: set a signing secret above";
    case "TIMEOUT":
      return "Receiver did not answer in time";
    case "CONNECT_FAILED":
      return "Could not connect to the receiver";
    case "REDIRECT_NOT_FOLLOWED":
      return "Receiver redirected; redirects are not followed";
    case "RESPONSE_TOO_LARGE":
      return "Receiver response exceeded 64 KB";
    case "LEASE_EXPIRED":
      return "Worker stopped mid-delivery and no attempts were left";
    default:
      return code;
  }
}
