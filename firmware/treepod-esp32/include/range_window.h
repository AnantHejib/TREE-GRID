#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

// Five NEW samples, no reuse of a stale median. Deliberately no long moving
// average: moving the instrument must invalidate readiness immediately.
class RangeWindow {
  float values[5] = {};
  unsigned count = 0, next = 0;
  uint32_t lastMs = 0;
public:
  void reset() { count = next = 0; }
  bool push(float range, float quality, uint32_t sampleMs, uint32_t nowMs,
            float &median, float &spread) {
    if (!std::isfinite(range) || range < 0.5f || range > 30.f ||
        !std::isfinite(quality) || quality < 0.8f || quality > 1.f || nowMs - sampleMs > 250) {
      reset(); return false;
    }
    if (count && sampleMs == lastMs) return false;
    if (count && sampleMs - lastMs > 250) reset();
    lastMs = sampleMs;
    values[next] = range; next = (next + 1) % 5; if (count < 5) ++count;
    if (count < 5) return false;
    float sorted[5]; std::copy(values, values + 5, sorted); std::sort(sorted, sorted + 5);
    median = sorted[2]; spread = sorted[4] - sorted[0];
    return spread <= std::max(0.02f, median * 0.01f);
  }
};
