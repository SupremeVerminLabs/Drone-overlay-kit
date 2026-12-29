import { describe, expect, it } from "vitest";
import { BuildJob, capabilityCheck, checkProcessorUrl, isLocalHost, readInfo, type JobStatus, type ProcessorApi } from "../src/core/models/processor";
import { checkControl, checkpointResiduals, controlFileForProcessor, effectiveScale, parseControlFile, processorOptions, DEFAULT_BUILD } from "../src/core/models/scale";
import { localDataStart, parseCentralDirectory, parseEocd, safeEntryPath } from "../src/core/models/zip";
import JSZip from "jszip";

describe("processor address", () => {
  it("allows only this PC and private network addresses", () => {
    expect(checkProcessorUrl("")).toEqual({ url: "http://localhost:3000" });
    expect(checkProcessorUrl("http://192.168.1.20:3000/")).toEqual({ url: "http://192.168.1.20:3000" });
    expect("error" in checkProcessorUrl("https://example.com")).toBe(true);
    expect("error" in checkProcessorUrl("ftp://localhost")).toBe(true);
    expect("error" in checkProcessorUrl("http://user:pw@localhost:3000")).toBe(true);
    for (const h of ["127.0.0.1", "10.2.3.4", "172.20.1.1", "[::1]", "pc.local"]) expect(isLocalHost(h)).toBe(true);
    for (const h of ["8.8.8.8", "172.32.0.1", "192.169.0.1", "nodeodm.example.org"]) expect(isLocalHost(h)).toBe(false);
  });

  it("reads /info and checks capacity, memory and disk", () => {
    const info = readInfo({ version: "2.2.1", engine: "odm", engineVersion: "3.5.4", maxImages: 100, taskQueueCount: 1, totalMemory: 4 * 2 ** 30 })!;
    expect(info.maxImages).toBe(100);
    const c = capabilityCheck(info, 150, 1 * 2 ** 30, 1.5e9);
    expect(c.blockers.join(" ")).toMatch(/at most 100 photos/);
    expect(c.blockers.join(" ")).toMatch(/GB free/);
    expect(c.notes.join(" ")).toMatch(/4.0 GB of memory/);
    expect(readInfo({ hello: 1 })).toBeNull();
  });
});

/** A fake NodeODM node that walks a job through its states. */
function fakeNode(script: { infoFails?: boolean; codes: number[]; installOk?: boolean; failUpload?: boolean }) {
  const calls: string[] = [];
  let polls = 0;
  const api: ProcessorApi = {
    info: async () => { calls.push("info"); if (script.infoFails) throw new Error("connect ECONNREFUSED 127.0.0.1:3000"); return { version: "2.2.1", engine: "odm", engineVersion: "3.5.4", maxImages: null, taskQueueCount: 0 }; },
    init: async () => { calls.push("init"); return "uuid-1"; },
    upload: async (_u, p) => { calls.push("upload"); if (script.failUpload) throw new Error("upload refused (400)"); p(0.5); p(1); },
    commit: async () => { calls.push("commit"); },
    taskInfo: async () => { calls.push("poll"); const code = script.codes[Math.min(polls++, script.codes.length - 1)]; return { status: { code }, progress: 40, imagesCount: 12 }; },
    cancel: async () => { calls.push("cancel"); },
    download: async (_u, p) => { calls.push("download"); p(1); },
    install: async () => { calls.push("install"); return script.installOk === false ? { ok: false as const, error: "no point cloud in the results" } : { ok: true as const, revision: 3 }; },
    sleep: async () => undefined,
  };
  return { api, calls };
}

describe("build job state machine", () => {
  it("runs a job through queued, running, download and install", async () => {
    const { api, calls } = fakeNode({ codes: [10, 20, 20, 40] });
    const states: JobStatus["state"][] = [];
    const job = new BuildJob(api, (s) => { if (states[states.length - 1] !== s.state) states.push(s.state); }, 0);
    expect(await job.check()).not.toBeNull();
    const end = await job.start("Pine Fork", processorOptions(DEFAULT_BUILD));
    expect(end.state).toBe("done");
    expect(end.revision).toBe(3);
    expect(states).toEqual(["checking", "idle", "uploading", "queued", "running", "downloading", "installing", "done"]);
    expect(calls).toEqual(["info", "init", "upload", "commit", "poll", "poll", "poll", "poll", "download", "install"]);
  });

  it("says plainly when no processor answers", async () => {
    const { api } = fakeNode({ infoFails: true, codes: [] });
    const job = new BuildJob(api, () => undefined, 0);
    expect(await job.check()).toBeNull();
    expect(job.status.state).toBe("no-processor");
    expect(job.status.message).toMatch(/No processor found/);
  });

  it("keeps the last good model when the processor fails or the results don't validate", async () => {
    const failed = await new BuildJob(fakeNode({ codes: [20, 30] }).api, () => undefined, 0).start("x", []);
    expect(failed.state).toBe("failed");
    expect(failed.message).toMatch(/nothing was replaced/);
    const bad = await new BuildJob(fakeNode({ codes: [40], installOk: false }).api, () => undefined, 0).start("x", []);
    expect(bad.state).toBe("failed");
    expect(bad.message).toMatch(/last good model is still the one in use/);
    const up = await new BuildJob(fakeNode({ codes: [40], failUpload: true }).api, () => undefined, 0).start("x", []);
    expect(up.state).toBe("failed");
  });

  it("cancels on the node and stops", async () => {
    const node = fakeNode({ codes: [20, 20, 20, 20, 40] });
    let job: BuildJob;
    let polled = 0;
    const orig = node.api.taskInfo;
    node.api.taskInfo = async (u) => { if (++polled === 2) await job.cancel(); return orig(u); };
    job = new BuildJob(node.api, () => undefined, 0);
    const end = await job.start("x", []);
    expect(end.state).toBe("canceled");
    expect(node.calls).toContain("cancel");
    expect(node.calls).not.toContain("download");
  });

  it("follows a job after a restart", async () => {
    const { api, calls } = fakeNode({ codes: [20, 40] });
    const end = await new BuildJob(api, () => undefined, 0).follow("uuid-1");
    expect(end.state).toBe("done");
    expect(calls[0]).toBe("poll");
  });
});

describe("scale and ground control", () => {
  const gcp = [
    "EPSG:32610",
    "680000.00 4310000.00 800.0 100 200 DJI_0001.JPG gcp1",
    "680000.00 4310000.00 800.0 110 210 DJI_0002.JPG gcp1",
    "680000.00 4310000.00 800.0 120 220 DJI_0003.JPG gcp1",
    "680050.00 4310000.00 801.0 300 200 DJI_0004.JPG gcp2",
    "680050.00 4310050.00 802.0 300 300 DJI_0005.JPG gcp3",
    "680000.00 4310050.00 803.0 100 300 DJI_0006.JPG chk1",
  ].join("\n");
  const center = { lat: 38.92, lon: -120.92 };

  it("reads the reference and keeps checkpoints out of the processor's file", () => {
    const f = parseControlFile(gcp);
    expect(f.crs?.label).toBe("UTM zone 10N (WGS 84)");
    expect(f.names).toEqual(["gcp1", "gcp2", "gcp3", "chk1"]);
    const checks = new Set(["chk1"]);
    const c = checkControl(f, checks, "navd88", null);
    expect(c.problems).toEqual([]);
    expect(c.control).toEqual(["gcp1", "gcp2", "gcp3"]);
    expect(c.warnings.join(" ")).toMatch(/fewer than 3 photos/);
    const out = controlFileForProcessor(f, checks);
    expect(out).not.toMatch(/chk1/);
    expect(out.split("\n")[0]).toBe("EPSG:32610");
  });

  it("asks for the height reference separately and catches swapped axes, feet and far points", () => {
    const f = parseControlFile(gcp);
    expect(checkControl(f, new Set(), "unknown", null).problems.join(" ")).toMatch(/height reference/);
    const swapped = parseControlFile(gcp.replace(/680(\d{3}\.00) 4310(\d{3}\.00)/g, "4310$2 680$1"));
    expect(checkControl(swapped, new Set(), "navd88", null).problems.join(" ")).toMatch(/swapped/);
    const feet = parseControlFile(gcp.replace(/680(\d{3})\.00 4310(\d{3})\.00/g, (_m, a, b) => `${((680000 + Number(a)) / 0.3048).toFixed(2)} ${((4310000 + Number(b)) / 0.3048).toFixed(2)}`));
    const fp = checkControl(feet, new Set(), "navd88", center).problems.join(" ");
    expect(fp).toMatch(/feet|swapped|easting/);
    expect(parseControlFile("EPSG:2227\n1 2 3 4 5 a.jpg").problems[0]).toMatch(/isn't a map reference/);
  });

  it("measures checkpoint height error from the result, and says unknown when it can't", () => {
    const f = parseControlFile(gcp);
    const r = checkpointResiduals(f, new Set(["chk1"]), () => 803.3);
    expect(r.rows[0].dzM).toBeCloseTo(0.3, 6);
    expect(r.text).toMatch(/0.30 m RMS/);
    expect(checkpointResiduals(f, new Set(), () => 1).text).toMatch(/unknown/);
    expect(checkpointResiduals(f, new Set(["chk1"]), () => null).text).toMatch(/unknown/);
  });

  it("maps outputs to processing options and never claims more scale than it has", () => {
    const o = Object.fromEntries(processorOptions({ ...DEFAULT_BUILD, outputs: { mesh: false, orthophoto: true, surface: true, groundEstimate: false }, quality: "high" }).map((x) => [x.name, x.value]));
    expect(o).toMatchObject({ "pc-quality": "high", "skip-3dmodel": true, "skip-orthophoto": false, dsm: true, dtm: false });
    // A quick look asks for the fast overhead picture only, whatever outputs were ticked.
    const quick = Object.fromEntries(processorOptions({ ...DEFAULT_BUILD, quality: "preview" }).map((x) => [x.name, x.value]));
    expect(quick).toMatchObject({ "fast-orthophoto": true, "skip-3dmodel": true, "skip-orthophoto": false, dsm: false, dtm: false });
    expect(quick).not.toHaveProperty("pc-quality");
    expect(effectiveScale({ ...DEFAULT_BUILD, scale: "approximate" }, 0, false)).toBe("local");
    expect(effectiveScale({ ...DEFAULT_BUILD, scale: "surveyed" }, 10, false)).toBe("approximate");
    expect(effectiveScale({ ...DEFAULT_BUILD, scale: "surveyed" }, 10, true)).toBe("surveyed");
  });
});

describe("results zip", () => {
  it("lists entries and finds their data without loading the whole file", async () => {
    const z = new JSZip();
    z.file("odm_georeferencing/odm_georeferenced_model.laz", new Uint8Array([1, 2, 3, 4]));
    z.file("odm_report/report.pdf", "pdf");
    const bytes = await z.generateAsync({ type: "uint8array", compression: "STORE" });
    const tailStart = Math.max(0, bytes.length - 65557);
    const e = parseEocd(bytes.subarray(tailStart), tailStart);
    if (!("cdOffset" in e)) throw new Error(JSON.stringify(e));
    const entries = parseCentralDirectory(bytes.subarray(e.cdOffset, e.cdOffset + e.cdSize)).filter((x) => !x.name.endsWith("/"));
    expect(entries.map((x) => x.name)).toEqual(["odm_georeferencing/odm_georeferenced_model.laz", "odm_report/report.pdf"]);
    const first = entries[0];
    const start = localDataStart(bytes.subarray(first.localOffset, first.localOffset + 30), first.localOffset)!;
    expect([...bytes.subarray(start, start + first.compSize)]).toEqual([1, 2, 3, 4]);
    expect("error" in parseEocd(new Uint8Array(100), 0)).toBe(true);
  });

  it("refuses entry names that would escape the folder", () => {
    expect(safeEntryPath("odm_dem/dsm.tif")).toBe("odm_dem/dsm.tif");
    expect(safeEntryPath("a\\b.txt")).toBe("a/b.txt");
    for (const bad of ["../x", "/etc/passwd", "C:/x", "a/../../b", "folder/", ""]) expect(safeEntryPath(bad)).toBeNull();
  });
});
