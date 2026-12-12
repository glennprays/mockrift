import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";

/**
 * Subscribes to the server's event stream and refetches what changed. Events carry only ids, so a missed event
 * costs nothing: on every (re)connect everything under ["v2"] is refetched. The browser reconnects by itself after
 * the server's timeout; a failed connection is retried with a growing delay.
 */
export function useLiveEvents() {
  const queryClient = useQueryClient();
  React.useEffect(() => {
    if (typeof EventSource === "undefined") return;
    let source: EventSource | null = null;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let delay = 1000;
    let closed = false;
    function connect() {
      source = new EventSource("/api/v1/events", { withCredentials: true });
      source.addEventListener("hello", () => {
        delay = 1000;
        void queryClient.invalidateQueries({ queryKey: ["v2"] });
      });
      source.addEventListener("mock_changed", () => void queryClient.invalidateQueries({ queryKey: ["v2"] }));
      source.addEventListener("scenario_changed", () => void queryClient.invalidateQueries({ queryKey: ["v2", "status"] }));
      source.onerror = () => {
        source?.close();
        if (closed) return;
        timer = setTimeout(connect, delay);
        delay = Math.min(delay * 2, 30000);
      };
    }
    connect();
    return () => {
      closed = true;
      source?.close();
      if (timer) clearTimeout(timer);
    };
  }, [queryClient]);
}
