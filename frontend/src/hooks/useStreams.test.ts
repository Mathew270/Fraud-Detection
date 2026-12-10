// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAlertStream } from "./useAlertStream";
import { useTransactionStream } from "./useTransactionStream";

class MockEventSource {
  static instances: MockEventSource[] = [];
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  onmessage: ((event: MessageEvent) => void) | null = null;
  close = vi.fn();
  url: string;
  constructor(url: string) {
    this.url = url;
    MockEventSource.instances.push(this);
  }
}

beforeEach(() => {
  vi.useFakeTimers();
  MockEventSource.instances = [];
  vi.stubGlobal("EventSource", MockEventSource);
  vi.spyOn(console, "log").mockImplementation(() => {});
  vi.spyOn(console, "warn").mockImplementation(() => {});
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function useTransactions(): { events: unknown[]; count: number; status: string } {
  const stream = useTransactionStream();
  return { events: stream.transactions, count: stream.totalCount, status: stream.status };
}

function useAlerts(): { events: unknown[]; count: number; status: string } {
  const stream = useAlertStream();
  return { events: stream.alerts, count: stream.totalAlerts, status: stream.status };
}

describe.each([
  { name: "transactions", hook: useTransactions, limit: 100 },
  { name: "alerts", hook: useAlerts, limit: 50 },
])("$name stream", ({ name, hook, limit }) => {
  it("connects to the expected endpoint and bounds retained events", () => {
    const { result } = renderHook(hook);
    const source = MockEventSource.instances[0];
    expect(source.url).toBe(`/api/sse/${name}`);
    expect(result.current.status).toBe("reconnecting");
    act(() => {
      source.onopen?.();
      for (let id = 0; id <= limit; id++) {
        source.onmessage?.(new MessageEvent("message", { data: JSON.stringify({ id }) }));
      }
    });
    expect(result.current.status).toBe("connected");
    expect(result.current.events).toHaveLength(limit);
    expect(result.current.events[0]).toEqual({ id: limit });
    expect(result.current.count).toBe(limit + 1);
    act(() => source.onmessage?.(new MessageEvent("message", { data: "invalid JSON" })));
    expect(result.current.count).toBe(limit + 1);
  });

  it("backs off retries and resets the delay after reconnecting", () => {
    const { result } = renderHook(hook);
    const first = MockEventSource.instances[0];
    act(() => first.onerror?.());
    expect(first.close).toHaveBeenCalled();
    expect(result.current.status).toBe("disconnected");
    act(() => vi.advanceTimersByTime(999));
    expect(MockEventSource.instances).toHaveLength(1);
    act(() => vi.advanceTimersByTime(1));
    const second = MockEventSource.instances[1];
    act(() => second.onerror?.());
    act(() => vi.advanceTimersByTime(1999));
    expect(MockEventSource.instances).toHaveLength(2);
    act(() => vi.advanceTimersByTime(1));
    const third = MockEventSource.instances[2];
    act(() => { third.onopen?.(); third.onerror?.(); });
    act(() => vi.advanceTimersByTime(1000));
    expect(MockEventSource.instances).toHaveLength(4);
  });

  it("closes the connection and cancels pending retries on unmount", () => {
    const { unmount } = renderHook(hook);
    const source = MockEventSource.instances[0];
    act(() => source.onerror?.());
    unmount();
    act(() => vi.advanceTimersByTime(60000));
    expect(source.close).toHaveBeenCalled();
    expect(MockEventSource.instances).toHaveLength(1);
    expect(vi.getTimerCount()).toBe(0);
  });
});
