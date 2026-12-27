import { test } from "node:test";
import assert from "node:assert/strict";
import { analyze, survey } from "./math.js";
const grid = Float32Array.from(
  { length: 441 },
  (_, i) => 100 + (i % 21) * 2 + Math.floor(i / 21),
);
const run = () => analyze(grid, 21, 21, 1, 1, 3, 1);
test("plane cancels", () => {
  assert.equal(run().rel[220], 0);
  assert.equal(run().hits.length, 0);
});
test("sink and missing samples", () => {
  grid[220] -= 4;
  assert.equal(run().hits[0], 220);
  assert.equal(run().rel[220], -4);
  grid[221] = NaN;
  assert.ok(Number.isNaN(run().rel[220]));
});
test("flat sky and openness", () => {
  grid.fill(1);
  let a = run();
  assert.equal(a.sky[220], 1);
  assert.ok(Math.abs(a.open[220] - Math.PI / 2) < 1e-6);
  assert.equal(a.open[220], a.neg[220]);
});
test("grid overlap, bounds and input guards", () => {
  const a = survey(100, 100, 40, 80, 75, 2, true);
  assert.equal(a.shots.length, 340);
  assert.ok(a.shots.every((p) => p.every((v) => v > 0 && v < 1)));
  assert.equal(survey(100, 100, 40, 100, 80, 0, true), null);
});
