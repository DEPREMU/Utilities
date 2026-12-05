export type AdaptivePdfCandidate<T> = {
  payload: T;
  sizeBytes: number;
};

export type AdaptivePdfOptimizationResult<T> = {
  payload: T;
  actualSizeBytes: number;
  targetSizeBytes?: number;
  exceededMaxSize: boolean;
};

const SCALE_STEPS = [1, 0.75, 0.55, 0.4, 0.28, 0.18] as const;
const MIN_QUALITY = 0.15;
const MAX_QUALITY = 0.92;
const QUALITY_ITERATIONS = 4;

/**
 * Optimizes PDF generation across JPEG quality and dimension scaling to stay within a target MB limit.
 *
 * @param maxSizeMb Maximum target size in MB. Values <= 0 disable size constraints.
 * @param buildAttempt Generator invoked with candidate quality (0..1), dimension scale (0..1), and progress reporter.
 * @param onProgress Optional overall progress callback receiving values in [0, 1].
 * @returns The best fitting PDF payload or the smallest achievable payload marked as exceeding the target.
 */
export const optimizePdfForTargetSize = async <T>(
  maxSizeMb: number,
  buildAttempt: (
    quality: number,
    scale: number,
    onAttemptProgress: (fraction: number) => void,
  ) => Promise<AdaptivePdfCandidate<T> | null>,
  onProgress?: (progress: number) => void,
): Promise<AdaptivePdfOptimizationResult<T> | null> => {
  if (!Number.isFinite(maxSizeMb) || maxSizeMb <= 0) {
    const unconstrained = await buildAttempt(MAX_QUALITY, 1, (fraction) =>
      onProgress?.(fraction),
    );
    if (!unconstrained) return null;
    onProgress?.(1);
    return {
      payload: unconstrained.payload,
      actualSizeBytes: unconstrained.sizeBytes,
      exceededMaxSize: false,
    };
  }

  const targetSizeBytes = Math.max(1, Math.round(maxSizeMb * 1024 * 1024));
  let smallestOverall: AdaptivePdfCandidate<T> | null = null;
  let attemptsDone = 0;
  const estimatedAttempts = 7;

  const runAttempt = async (quality: number, scale: number) => {
    const base = Math.min(0.92, attemptsDone / estimatedAttempts);
    const span = Math.max(
      0.05,
      (1 - base) / Math.max(1, estimatedAttempts - attemptsDone),
    );
    const candidate = await buildAttempt(quality, scale, (fraction) => {
      onProgress?.(Math.min(0.99, base + fraction * span));
    });
    attemptsDone += 1;

    if (
      candidate &&
      (!smallestOverall || candidate.sizeBytes < smallestOverall.sizeBytes)
    ) {
      smallestOverall = candidate;
    }

    return candidate;
  };

  const initial = await runAttempt(MAX_QUALITY, 1);
  if (!initial) return null;

  if (initial.sizeBytes <= targetSizeBytes) {
    onProgress?.(1);
    return {
      payload: initial.payload,
      actualSizeBytes: initial.sizeBytes,
      targetSizeBytes,
      exceededMaxSize: false,
    };
  }

  for (const scale of SCALE_STEPS) {
    const minAttempt = await runAttempt(MIN_QUALITY, scale);
    if (!minAttempt) continue;
    if (minAttempt.sizeBytes > targetSizeBytes) continue;

    let bestFitting = minAttempt;
    let low = MIN_QUALITY;
    let high = scale === 1 ? MAX_QUALITY : 0.85;

    for (let iter = 0; iter < QUALITY_ITERATIONS; iter += 1) {
      const mid = Number(((low + high) / 2).toFixed(2));
      if (mid <= low + 0.02 || mid >= high - 0.02) break;

      const attempt = await runAttempt(mid, scale);
      if (attempt && attempt.sizeBytes <= targetSizeBytes) {
        bestFitting = attempt;
        low = mid;
      } else {
        high = mid;
      }
    }

    onProgress?.(1);
    return {
      payload: bestFitting.payload,
      actualSizeBytes: bestFitting.sizeBytes,
      targetSizeBytes,
      exceededMaxSize: false,
    };
  }

  onProgress?.(1);
  const fallback = smallestOverall ?? initial;
  return {
    payload: fallback.payload,
    actualSizeBytes: fallback.sizeBytes,
    targetSizeBytes,
    exceededMaxSize: true,
  };
};
