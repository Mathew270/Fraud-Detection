// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ClusterControls } from "./ClusterControls";

const api = vi.hoisted(() => ({
  fetchHealth: vi.fn(), scaleService: vi.fn(), updateConfig: vi.fn(), error: null,
}));
vi.mock("../hooks/useClusterApi", () => ({ useClusterApi: () => api }));

beforeEach(() => {
  vi.useFakeTimers();
  api.scaleService.mockResolvedValue(true);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe("cluster controls", () => {
  it("disables scaling when the backend reports an unknown replica count", async () => {
    api.fetchHealth.mockImplementation(async (serviceName: string) => ({
      serviceName, activeReplicas: -1, status: "UNKNOWN",
    }));
    render(<ClusterControls />);
    await act(async () => { await vi.advanceTimersByTimeAsync(0); });
    for (const button of [...screen.getAllByTitle("Scale Up"), ...screen.getAllByTitle("Scale Down")]) {
      expect((button as HTMLButtonElement).disabled).toBe(true);
      fireEvent.click(button);
    }
    expect(api.scaleService).not.toHaveBeenCalled();
  });

  it("allows a stopped worker to scale up from zero", async () => {
    api.fetchHealth.mockImplementation(async (serviceName: string) => ({
      serviceName, activeReplicas: 0, status: "STOPPED",
    }));
    render(<ClusterControls />);
    await act(async () => { await vi.advanceTimersByTimeAsync(0); });
    const up = screen.getAllByTitle("Scale Up")[0] as HTMLButtonElement;
    expect(up.disabled).toBe(false);
    expect((screen.getAllByTitle("Scale Down")[0] as HTMLButtonElement).disabled).toBe(true);
    await act(async () => { fireEvent.click(up); });
    expect(api.scaleService).toHaveBeenCalledWith("producer", 1);
  });

  it("cancels initial and periodic polling on unmount", async () => {
    const { unmount } = render(<ClusterControls />);
    unmount();
    await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
    expect(api.fetchHealth).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });
});
