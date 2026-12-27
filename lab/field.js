// Pure survey review functions. Pixel coordinates refer to sample centres.
export function area(w, dx, dy, poly) {
  let s = 0;
  for (let i = 0; i < poly.length; i++) {
    const a = poly[i],
      b = poly[(i + 1) % poly.length];
    s += (a % w) * Math.floor(b / w) - (b % w) * Math.floor(a / w);
  }
  return (Math.abs(s) * dx * dy) / 2;
}
export function distance(w, dx, dy, a, b) {
  return Math.hypot(
    ((a % w) - (b % w)) * dx,
    (Math.floor(a / w) - Math.floor(b / w)) * dy,
  );
}
export function changes(grid, w, h, dx, dy, min) {
  const seen = new Uint8Array(w * h),
    groups = [];
  for (let k = 0; k < grid.length; k++) {
    const sign = Math.sign(grid[k]);
    if (seen[k] || !Number.isFinite(grid[k]) || Math.abs(grid[k]) < min)
      continue;
    const queue = [k];
    seen[k] = 1;
    let sum = 0,
      peak = k;
    for (let j = 0; j < queue.length; j++) {
      const i = queue[j];
      sum += grid[i];
      if (Math.abs(grid[i]) > Math.abs(grid[peak])) peak = i;
      for (const q of [
        i - w,
        i + w,
        i % w ? i - 1 : -1,
        i % w < w - 1 ? i + 1 : -1,
      ]) {
        if (
          q < 0 ||
          q >= grid.length ||
          seen[q] ||
          Math.abs((q % w) - (i % w)) > 1 ||
          !Number.isFinite(grid[q]) ||
          grid[q] * sign < min
        )
          continue;
        seen[q] = 1;
        queue.push(q);
      }
    }
    if (queue.length >= 4)
      groups.push({
        k: peak,
        mean: sum / queue.length,
        area: queue.length * dx * dy,
        volume: sum * dx * dy,
      });
  }
  return groups.sort((a, b) => Math.abs(b.volume) - Math.abs(a.volume));
}
// Eigenvalue ratio of connected, same-sign anomalies and occupancy of bounding box.
export function describe(rel, w, k, threshold) {
  const sign = Math.sign(rel[k]),
    queue = [k],
    seen = new Set(queue);
  let x = 0,
    y = 0,
    xx = 0,
    yy = 0,
    xy = 0,
    x0 = w,
    x1 = 0,
    y0 = Infinity,
    y1 = 0;
  if (!Number.isFinite(rel[k]) || Math.abs(rel[k]) < threshold) return null;
  for (let i = 0; i < queue.length; i++) {
    const j = queue[i],
      u = j % w,
      v = Math.floor(j / w);
    x += u;
    y += v;
    xx += u * u;
    xy += u * v;
    yy += v * v;
    x0 = Math.min(x0, u);
    x1 = Math.max(x1, u);
    y0 = Math.min(y0, v);
    y1 = Math.max(y1, v);
    for (let a = -1; a <= 1; a++)
      for (let b = -1; b <= 1; b++) {
        const q = j + a + b * w;
        if (
          u + a < 0 ||
          u + a >= w ||
          seen.has(q) ||
          !(sign * rel[q] >= threshold)
        )
          continue;
        seen.add(q);
        queue.push(q);
      }
  }
  const n = queue.length,
    A = xx / n - (x / n) ** 2,
    B = yy / n - (y / n) ** 2,
    C = xy / n - (x * y) / n ** 2;
  const ratio = Math.hypot(A - B, 2 * C) / (A + B + 0.001),
    fill = n / ((x1 - x0 + 1) * (y1 - y0 + 1));
  const kind =
    n < 5
      ? "Isolated"
      : ratio > 0.75
        ? "Linear"
        : fill < 0.32
          ? "Sparse edge"
          : fill > 0.68
            ? "Compact"
            : "Irregular";
  return {
    kind: kind + (sign > 0 ? " rise" : " cut"),
    n,
    feature: [sign, ratio, fill, Math.log(n) / 4, Math.log1p(Math.abs(rel[k]))],
  };
}
export function classify(feature, labels) {
  if (!feature || labels.length < 3) return null;
  const sorted = labels
    .map((l) => ({
      ...l,
      d: Math.hypot(...feature.map((v, i) => v - l.feature[i])),
    }))
    .sort((a, b) => a.d - b.d)
    .slice(0, 3);
  const winner = sorted.find(
    (a) => sorted.filter((b) => b.label === a.label && b.d < 1).length >= 2,
  );
  return winner?.label || null;
}
// Least squares similarity transform in screen-normalized coordinates.
export function register(pairs) {
  if (pairs.length < 2) throw Error("Choose at least two landmark pairs.");
  let a = 0,
    b = 0,
    n = 0;
  const avg = [0, 1, 2, 3].map(
    (i) => pairs.reduce((s, p) => s + p[i], 0) / pairs.length,
  );
  for (const p of pairs) {
    const [x, y, u, v] = p.map((v, i) => v - avg[i]);
    a += x * u + y * v;
    b += x * v - y * u;
    n += x * x + y * y;
  }
  if (n < 0.0001 || Math.hypot(a, b) < 0.0001)
    throw Error("Use separated landmarks.");
  a /= n;
  b /= n;
  const [x, y, u, v] = avg,
    e = u - a * x + b * y,
    f = v - b * x - a * y;
  const rms = Math.sqrt(
    pairs.reduce(
      (s, [x, y, u, v]) =>
        s + (a * x - b * y + e - u) ** 2 + (b * x + a * y + f - v) ** 2,
      0,
    ) / pairs.length,
  );
  return { a, b, e, f, rms };
}

export function teamNote(p = {}) {
  const note = String(p?.note ?? p?.name ?? "Imported lead");
  if (!["observation", "test_tx", "probe"].includes(p?.kind))
    return note.slice(0, 500);
  const fields = ["MeshSurvey", p.kind];
  if (p.measured === false || p.source === "SIMULATED")
    fields.unshift("Simulated");
  if (Number.isFinite(p.rssi)) fields.push(p.rssi + " dBm");
  const snr = p.snr ?? p.best_snr;
  if (Number.isFinite(snr)) fields.push("SNR " + snr + " dB");
  const stamp = p.rx_ms ?? p.sent_ms;
  if (Number.isSafeInteger(stamp) && stamp > 0 && stamp < 8640000000000000)
    fields.push(new Date(stamp).toISOString());
  if (typeof (p.status ?? p.outcome) === "string")
    fields.push(p.status ?? p.outcome);
  return fields.join(" · ").slice(0, 500);
}
