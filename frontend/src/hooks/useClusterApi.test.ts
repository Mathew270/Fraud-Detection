// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useClusterApi } from "./useClusterApi";

const fetchMock = vi.fn();

beforeEach(() => {
  vi.stubGlobal("fetch", fetchMock);
  vi.spyOn(console, "error").mockImplementation(() => {});
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  fetchMock.mockReset();
});

describe("cluster API", () => {
  it("fetches worker health through the gateway", async () => {
    const health = { serviceName: "producer", activeReplicas: 2, status: "HEALTHY" };
    fetchMock.mockResolvedValue(Response.json(health));
    const { result } = renderHook(useClusterApi);
    await act(async () => {
      expect(await result.current.fetchHealth("producer")).toEqual(health);
    });
    expect(fetchMock).toHaveBeenCalledWith("/api/cluster/health/producer");
    expect(result.current.loading).toBe(false);
  });

  it("posts the requested replica count", async () => {
    fetchMock.mockResolvedValue(Response.json({ success: true }));
    const { result } = renderHook(useClusterApi);
    await act(async () => {
      expect(await result.current.scaleService("producer", 0)).toBe(true);
    });
    expect(fetchMock).toHaveBeenCalledWith("/api/cluster/scale", expect.objectContaining({
      method: "POST", body: JSON.stringify({ service: "producer", replicas: 0 }),
    }));
  });

  it.each(["scale", "config"])("preserves a rejected %s response message", async (operation) => {
    fetchMock.mockResolvedValue(Response.json({ success: false, message: "Kubernetes API request failed: forbidden" }));
    const { result } = renderHook(useClusterApi);
    await act(async () => {
      const succeeded = operation === "scale"
        ? await result.current.scaleService("producer", 2)
        : await result.current.updateConfig({ numUsers: 20 });
      expect(succeeded).toBe(false);
    });
    expect(result.current.error).toBe("Kubernetes API request failed: forbidden");
    expect(result.current.loading).toBe(false);
  });

  it("reports HTTP failures", async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 503, statusText: "Service Unavailable" }));
    const { result } = renderHook(useClusterApi);
    await act(async () => {
      expect(await result.current.scaleService("producer", 2)).toBe(false);
    });
    expect(result.current.error).toContain("Service Unavailable");
  });

  it("handles non-Error rejections without losing loading cleanup", async () => {
    fetchMock.mockRejectedValue("network failed");
    const { result } = renderHook(useClusterApi);
    await act(async () => {
      expect(await result.current.fetchHealth("producer")).toBeNull();
    });
    expect(result.current.error).toBe("An error occurred fetching health");
    expect(result.current.loading).toBe(false);
  });

  it("sends simulation configuration as JSON", async () => {
    fetchMock.mockResolvedValue(Response.json({ success: true }));
    const { result } = renderHook(useClusterApi);
    const config = { numUsers: 30, burstProbability: 0.4, speedMultiplier: 2 };
    await act(async () => {
      expect(await result.current.updateConfig(config)).toBe(true);
    });
    expect(fetchMock).toHaveBeenCalledWith("/api/cluster/config", expect.objectContaining({
      method: "POST", body: JSON.stringify(config),
    }));
  });
});
