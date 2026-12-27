import { test } from "node:test";
import assert from "node:assert/strict";
import {
  area,
  distance,
  changes,
  describe,
  classify,
  register,
  teamNote,
} from "./field.js";
import { decodeSplats } from "./splats.js";
test("rectangular samples use both cell dimensions", () => {
  assert.equal(area(4, 2, 3, [0, 2, 10, 8]), 24);
  assert.equal(distance(4, 3, 4, 0, 5), 5);
});
test("signed patches exclude gaps, specks and opposite signs", () => {
  assert.deepEqual(
    changes([1, 1, -2, -2, 1, 2, -2, -2, NaN, 0, 0, 1], 4, 3, 2, 3, 0.5).map(
      (p) => p.volume,
    ),
    [-48, 30],
  );
  assert.equal(changes([0, 1, 1, 1, 1, 0], 2, 3, 1, 1, 0.1).length, 1);
  assert.equal(changes([1, 1, 0, 1, 1, 0], 2, 3, 1, 1, 0.1).length, 0);
});
test("linear anomaly and abstention", () => {
  const { kind, feature } = describe([1, 1, 1, 1, 1, 0], 6, 0, 0.2);
  assert.equal(kind, "Linear rise");
  const l = { label: "road", feature };
  assert.equal(classify(feature, [l, l]), null);
  assert.equal(classify(feature, [l, l, l]), "road");
  assert.equal(classify([-1, ...feature.slice(1)], [l, l, l]), null);
});
test("registration recovers quarter turn and scale", () => {
  const r = register([
    [0, 0, 3, 2],
    [1, 0, 3, 4],
    [0, 1, 1, 2],
  ]);
  assert.ok(Math.abs(r.b - 2) < 1e-10 && r.rms < 1e-10);
  assert.throws(() =>
    register([
      [0, 0, 1, 1],
      [0, 0, 2, 2],
    ]),
  );
});
test("radio evidence excludes node identity and retains simulated flag", () => {
  const s = teamNote({
    kind: "observation",
    from: "private",
    measured: false,
    snr: 0,
    rssi: -108,
    rx_ms: 1000,
  });
  assert.match(s, /Simulated.*-108 dBm.*SNR 0 dB.*1970/);
  assert.ok(!s.includes("private"));
  assert.equal(teamNote({ note: "culvert" }), "culvert");
});
test("splat decoder rejects empty data and preserves anisotropy", () => {
  assert.throws(() => decodeSplats(new ArrayBuffer(31)));
  let raw = new ArrayBuffer(32);
  new Float32Array(raw, 0, 6).set([0, 0, 0, 1, 2, 3]);
  new Uint8Array(raw, 24).set([12, 34, 56, 255, 255, 128, 128, 128]);
  assert.equal(decodeSplats(raw)[0].axes[2][2], 3);
});
