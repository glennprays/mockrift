/** Destination host shown next to every control that sends data to the AI provider. */
export function hostOf(baseUrl: string): string {
  try {
    return new URL(baseUrl).host;
  } catch {
    return "the AI provider";
  }
}
