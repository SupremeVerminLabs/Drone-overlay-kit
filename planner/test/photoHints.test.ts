import { describe, expect, it } from "vitest";
import { addToReport, hintsReport, hintsSection, mergeHits, modelInput, PROMPTS, promptIds, promptMask, readTile, SIDE, tilesFor, type Hit } from "../src/core/models/photoHints";

const logit = (p: number) => Math.log(p / (1 - p));
const at = (kind: string | null) => PROMPTS.findIndex((p) => p.kind === kind);

describe("photo hints", () => {
  it("covers the whole photo with overlapping squares", () => {
    for (const [w, h] of [[4000, 3000], [4000, 2250], [8000, 6000], [3000, 4000], [800, 600]]) {
      const tiles = tilesFor(w, h);
      for (const [len, pos] of [[w, "x"], [h, "y"]] as const) {
        const starts = [...new Set(tiles.map((t) => t[pos]))].sort((a, b) => a - b), side = tiles[0].side;
        expect(starts[0]).toBe(0);
        expect(starts.at(-1)! + side).toBeGreaterThanOrEqual(len);
        for (let i = 1; i < starts.length; i++) expect(starts[i - 1] + side - starts[i]).toBeGreaterThanOrEqual(side * 0.1 - 1);
      }
    }
    expect(tilesFor(4000, 3000)).toHaveLength(6);
  });

  it("feeds the model 16 word numbers per description, padded and masked", () => {
    expect(promptIds()).toHaveLength(PROMPTS.length * 16);
    for (const p of PROMPTS) { expect(p.ids[0]).toBe(49406); expect(p.ids.at(-1)).toBe(49407); expect(p.ids.length).toBeLessThanOrEqual(16); }
    expect(promptMask().reduce((a, b) => a + b, 0n)).toBe(BigInt(PROMPTS.reduce((n, p) => n + p.ids.length, 0)));
  });

  it("scales colours in planes", () => {
    const px = new Uint8Array(SIDE * SIDE * 4);
    px.set([255, 0, 0, 255]);
    const m = modelInput(px);
    expect(m[0]).toBeCloseTo(1.93, 2);
    expect(m[SIDE * SIDE]).toBeCloseTo(-1.752, 2);
  });

  it("puts a box from one square in its place on the photo, and drops ordinary things and weak scores", () => {
    const q = PROMPTS.length, logits = new Float32Array(3 * q).fill(-9);
    logits[at("rust")] = logit(0.6);
    logits[q + at("water")] = logit(0.5); logits[q + at(null)] = logit(0.55); // looks more like an ordinary thing
    logits[2 * q + at("crack")] = logit(0.1);
    const boxes = new Float32Array([0.5, 0.5, 0.25, 0.5, 0.5, 0.5, 0.1, 0.1, 0.5, 0.5, 0.1, 0.1]);
    const hits = readTile(logits, boxes, { x: 2400, y: 1400, side: 1600 }, 4000, 3000);
    expect(hits).toHaveLength(1);
    expect(hits[0].kind).toBe("rust");
    expect(hits[0].score).toBeCloseTo(0.6, 5);
    [0.75, 0.6, 0.85, 0.8667].forEach((v, i) => expect(hits[0].box[i]).toBeCloseTo(v, 3));
  });

  it("keeps the best of repeats of one kind, and both of two kinds", () => {
    const hit = (kind: Hit["kind"], score: number, x: number): Hit => ({ kind, score, box: [x, 0, x + 0.2, 0.2] });
    expect(mergeHits([hit("rust", 0.4, 0), hit("rust", 0.6, 0.02), hit("crack", 0.5, 0), hit("rust", 0.3, 0.5)]).map((x) => x.score)).toEqual([0.6, 0.5, 0.3]);
  });

  it("adds a clearly marked section to the phone's report, before its footer, and nothing to other files", () => {
    const section = hintsSection([{ name: "<DJI>.JPG", takenAt: "2026-12-28T10:00:00", at: { lat: 38.9, lon: -120.8 }, height: "98 ft above take-off", jpeg: "AAAA", hits: [{ kind: "rust", score: 0.62, box: [0.1, 0.2, 0.3, 0.6] }] }]);
    expect(section).toContain("not findings");
    expect(section).toContain("Possible rust, confidence 62%");
    expect(section).toContain("left:10.00%;top:20.00%;width:20.00%;height:40.00%");
    expect(section).toContain("&lt;DJI&gt;.JPG");
    const phone = "<html><body><p>1 problem</p><footer>Made with DroneSurvey 1.0. Places…</footer></body></html>\n";
    const both = addToReport(phone, section)!;
    expect(both.replace(section, "")).toBe(phone);
    expect(both.indexOf("Hints to review")).toBeLessThan(both.indexOf("<footer>"));
    expect(addToReport("<html><body>Something else</body></html>", section)).toBeNull();
    expect(addToReport(hintsReport(section), section)).not.toBeNull();
  });
});
