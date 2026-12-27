export function analyze(z, w, h, dx, dy, r, threshold) {
  const layer = () => new Float32Array(w * h).fill(NaN),
    rel = layer(),
    sky = layer(),
    open = layer(),
    neg = layer(),
    peaks = [];
  const at = (x, y) =>
    x >= 0 && x < w && y >= 0 && y < h ? z[y * w + x] : NaN;
  for (let y = 0; y < h; y++)
    for (let x = 0; x < w; x++) {
      const k = y * w + x,
        c = z[k];
      if (!Number.isFinite(c)) continue;
      let s = 0,
        a = 0,
        b = 0,
        l = 0,
        valid = true;
      for (let j = -1; j <= 1; j++)
        for (let i = -1; i <= 1; i++) {
          if (!i && !j) continue;
          let hi = -Infinity,
            lo = Infinity,
            t;
          const d = Math.hypot(dx * i, dy * j);
          for (let n = 1; n <= r; n++) {
            t = at(x + i * n, y + j * n) - c;
            if (!Number.isFinite(t)) {
              valid = false;
              break;
            }
            hi = Math.max(hi, t / (n * d));
            lo = Math.min(lo, t / (n * d));
          }
          if (!valid) break;
          s += 1 / (1 + Math.max(0, hi) ** 2);
          a += Math.PI / 2 - Math.atan(hi);
          b += Math.PI / 2 + Math.atan(lo);
          l -= t;
        }
      if (valid) {
        rel[k] = l / 8;
        sky[k] = s / 8;
        open[k] = a / 8;
        neg[k] = b / 8;
        if (Math.abs(l / 8) >= threshold) peaks.push(k);
      }
    }
  peaks.sort((a, b) => Math.abs(rel[b]) - Math.abs(rel[a]));
  const hits = [];
  for (const k of peaks) {
    if (
      hits.every(
        (q) =>
          Math.hypot((k % w) - (q % w), Math.floor(k / w) - Math.floor(q / w)) >
          r * 1.6,
      )
    )
      hits.push(k);
    if (hits.length === 24) break;
  }
  return { rel, sky, open, neg, hits };
}
export function survey(w, h, width, front, side, sec, cross) {
  if (
    ![width, sec, w, h].every((n) => n > 0 && Number.isFinite(n)) ||
    ![side, front].every((n) => n >= 0 && n <= 95)
  )
    return null;
  const across = width * (1 - side / 100),
    along = width * 0.75 * (1 - front / 100),
    shots = [];
  for (let pass = 0; pass <= Number(cross); pass++) {
    const m = Math.max(1, Math.ceil((pass ? h : w) / across)),
      n = Math.max(1, Math.ceil((pass ? w : h) / along));
    if (!Number.isFinite(m * n) || m * n + shots.length > 50000) return null;
    for (let i = 0; i < m; i++)
      for (let j = 0; j < n; j++) {
        const a = (i + 0.5) / m,
          b = (i % 2 ? n - j - 0.5 : j + 0.5) / n;
        shots.push(pass ? [b, a] : [a, b]);
      }
  }
  return { shots, across, along, speed: along / sec };
}
