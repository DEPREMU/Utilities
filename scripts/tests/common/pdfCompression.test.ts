import { describe, expect, it } from "@jest/globals";
import { optimizePdfForTargetSize } from "@common";

const ONE_MB = 1024 * 1024;

describe("optimizePdfForTargetSize", () => {
  it("runs a single high-quality pass when maxSizeMb is disabled", async () => {
    const calls: Array<{ quality: number; scale: number }> = [];
    const progressValues: number[] = [];

    const result = await optimizePdfForTargetSize<string>(
      -1,
      async (quality, scale, onAttemptProgress) => {
        calls.push({ quality, scale });
        onAttemptProgress(1);
        return { payload: `q=${quality},s=${scale}`, sizeBytes: 4 * ONE_MB };
      },
      (progress) => progressValues.push(progress),
    );

    expect(calls).toEqual([{ quality: 0.92, scale: 1 }]);
    expect(result).toEqual({
      payload: "q=0.92,s=1",
      actualSizeBytes: 4 * ONE_MB,
      exceededMaxSize: false,
    });
    expect(progressValues[progressValues.length - 1]).toBe(1);
  });

  it("keeps full quality when initial PDF already fits under target MB", async () => {
    const calls: Array<{ quality: number; scale: number }> = [];

    const result = await optimizePdfForTargetSize<string>(
      2,
      async (quality, scale) => {
        calls.push({ quality, scale });
        return { payload: "full-quality", sizeBytes: Math.round(1.5 * ONE_MB) };
      },
    );

    expect(calls).toHaveLength(1);
    expect(result).toEqual({
      payload: "full-quality",
      actualSizeBytes: Math.round(1.5 * ONE_MB),
      targetSizeBytes: 2 * ONE_MB,
      exceededMaxSize: false,
    });
  });

  it("binary searches highest JPEG quality at full resolution before downscaling", async () => {
    const result = await optimizePdfForTargetSize<string>(
      1,
      async (quality, scale) => {
        const sizeBytes = Math.round(
          ONE_MB * (0.4 + quality * 1.4) * scale * scale,
        );
        return { payload: `q=${quality},s=${scale}`, sizeBytes };
      },
    );

    expect(result).not.toBeNull();
    expect(result?.exceededMaxSize).toBe(false);
    expect(result?.actualSizeBytes).toBeLessThanOrEqual(ONE_MB);
    expect(result?.payload).toContain("s=1");
  });

  it("falls back to progressive resolution downscaling when quality reduction alone is insufficient", async () => {
    const result = await optimizePdfForTargetSize<string>(
      0.5,
      async (quality, scale) => {
        const sizeBytes = Math.round(
          ONE_MB * (1.2 + quality * 2.0) * scale * scale,
        );
        return { payload: `q=${quality},s=${scale}`, sizeBytes };
      },
    );

    expect(result).not.toBeNull();
    expect(result?.exceededMaxSize).toBe(false);
    expect(result?.actualSizeBytes).toBeLessThanOrEqual(
      Math.round(0.5 * ONE_MB),
    );
    expect(result?.payload).not.toContain("s=1");
  });

  it("returns smallest achievable PDF marked exceededMaxSize when target is unreachable", async () => {
    const result = await optimizePdfForTargetSize<string>(
      0.01,
      async (quality, scale) => {
        const sizeBytes = Math.round(ONE_MB * (0.8 + quality) * scale);
        return { payload: `q=${quality},s=${scale}`, sizeBytes };
      },
    );

    expect(result).not.toBeNull();
    expect(result?.exceededMaxSize).toBe(true);
    expect(result?.targetSizeBytes).toBe(Math.round(0.01 * ONE_MB));
    expect(result?.actualSizeBytes).toBeGreaterThan(
      result?.targetSizeBytes ?? 0,
    );
    expect(result?.payload).toBe("q=0.15,s=0.18");
  });
});
