import { afterEach, describe, expect, it, vi } from "vitest";
import { Api, ApiError, isApiError, query, toApiError } from "./client";

describe("toApiError", () => {
  it("uses the problem detail the service sent", async () => {
    const response = new Response(JSON.stringify({ title: "Conflict", detail: "work order wo-1 is IN_PROGRESS, not SCHEDULED" }), { status: 409 });
    const error = await toApiError(response);
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(409);
    expect(error.message).toBe("work order wo-1 is IN_PROGRESS, not SCHEDULED");
  });

  it("explains the status in plain words when there is no detail", async () => {
    expect((await toApiError(new Response("<html>bad gateway</html>", { status: 502 }))).message).toMatch(/not reachable/);
    expect((await toApiError(new Response(null, { status: 403 }))).message).toMatch(/role/);
    expect((await toApiError(new Response(null, { status: 418 }))).message).toBe("Request failed (HTTP 418).");
  });

  it("can be recognised by status", () => {
    const error = new ApiError(404, "Not found.");
    expect(isApiError(error)).toBe(true);
    expect(isApiError(error, 404)).toBe(true);
    expect(isApiError(error, 409)).toBe(false);
    expect(isApiError(new Error("x"))).toBe(false);
  });
});

describe("query", () => {
  it("leaves out empty values and sends lists comma-separated", () => {
    expect(query({ status: ["OPEN", "SCHEDULED"], machine_id: "press 7", limit: 50, empty: "", none: undefined, nothing: null, list: [] })).toBe(
      "?status=OPEN%2CSCHEDULED&machine_id=press+7&limit=50",
    );
    expect(query({})).toBe("");
  });
});

describe("Api", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("sends the bearer token and the filters, and turns refusals into ApiErrors", async () => {
    const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValueOnce(new Response("[]", { status: 200 })).mockResolvedValueOnce(new Response(null, { status: 401 }));
    vi.stubGlobal("fetch", fetch);
    const api = new Api(() => "token-1");

    await expect(api.workOrders({ status: ["OPEN"], machineId: "press-07", sort: "RECENT", limit: 10 })).resolves.toEqual([]);
    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe("/api/v1/work-orders?status=OPEN&machine_id=press-07&sort=RECENT&limit=10");
    expect((init?.headers as Record<string, string>).authorization).toBe("Bearer token-1");

    await expect(api.workOrderHistory("wo-1")).rejects.toMatchObject({ status: 401 });
  });

  it("sends decisions with a trimmed note, and an empty note as null", async () => {
    const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValue(new Response("{}", { status: 200 }));
    vi.stubGlobal("fetch", fetch);
    await new Api(() => undefined).decide("rec-1", "approve", "   ");
    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe("/api/v1/recommendations/rec-1/approve");
    expect(init?.method).toBe("POST");
    expect(JSON.parse(String(init?.body))).toEqual({ note: null });
    expect((init?.headers as Record<string, string>).authorization).toBeUndefined();
  });
});
