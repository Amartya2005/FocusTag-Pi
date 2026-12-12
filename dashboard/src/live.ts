import { useEffect, useState } from "react";
import type { QueryClient } from "@tanstack/react-query";

// The hub pushes {"type":"changed","topics":[...]} over /api/v1/admin/live.
// Each topic invalidates the queries that render it, so a tap shows up on the
// dashboard well inside the 5 s target (PRD 14 NFR). If the socket is down we
// fall back to refetching everything every 5 s.

const TOPIC_KEYS: Record<string, string[]> = {
  presence: ["overview", "zones", "zone", "students", "student", "events"],
  enforcement: ["overview", "students", "student", "zone", "catalog"],
  devices: ["overview", "students", "student", "zone", "catalog"],
  readers: ["readers", "zones", "zone", "overview"],
  zones: ["zones", "zone", "overview", "policies"],
  policies: ["policies", "policy", "zones", "overview", "catalog"],
  events: ["events", "overview"],
  students: ["students", "student", "overview"],
  config: ["config"],
};

export function useLiveUpdates(qc: QueryClient, enabled: boolean): boolean {
  const [connected, setConnected] = useState(false);

  useEffect(() => {
    if (!enabled) return;
    let ws: WebSocket | null = null;
    let stopped = false;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let poll: ReturnType<typeof setInterval> | undefined;
    let attempt = 0;

    const startPolling = () => {
      if (!poll) poll = setInterval(() => qc.invalidateQueries(), 5000);
    };
    const stopPolling = () => {
      if (poll) clearInterval(poll);
      poll = undefined;
    };

    const connect = () => {
      const proto = location.protocol === "https:" ? "wss" : "ws";
      ws = new WebSocket(`${proto}://${location.host}/api/v1/admin/live`);
      ws.onopen = () => {
        attempt = 0;
        setConnected(true);
        stopPolling();
        qc.invalidateQueries(); // catch anything missed while disconnected
      };
      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(ev.data as string);
          if (msg.type !== "changed") return;
          const keys = new Set<string>();
          for (const t of msg.topics as string[]) (TOPIC_KEYS[t] ?? []).forEach((k) => keys.add(k));
          keys.forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
        } catch {
          /* ignore malformed frame */
        }
      };
      ws.onclose = (ev) => {
        setConnected(false);
        if (stopped) return;
        if (ev.code === 4401) {
          window.dispatchEvent(new Event("focustag:unauthorized"));
          return;
        }
        startPolling();
        attempt += 1;
        retry = setTimeout(connect, Math.min(30_000, 1000 * 2 ** Math.min(attempt, 5)));
      };
    };

    connect();
    return () => {
      stopped = true;
      clearTimeout(retry);
      stopPolling();
      ws?.close();
    };
  }, [qc, enabled]);

  return connected;
}
