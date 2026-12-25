// Downloads the FAA Digital Obstacle File and prints its first lines, so CI shows the real column names.
// Informational only (CI runs it with continue-on-error). Usage: node scripts/dof-check.mjs
import JSZip from "jszip";

const URL_DOF = "https://aeronav.faa.gov/Obst_Data/DAILY_DOF_CSV.ZIP";
const t0 = Date.now();
const res = await fetch(URL_DOF, { signal: AbortSignal.timeout(300_000) });
console.log(`GET ${URL_DOF} -> ${res.status} ${res.headers.get("content-type") ?? ""}, last-modified ${res.headers.get("last-modified") ?? "?"}`);
if (!res.ok) process.exit(1);
const buf = new Uint8Array(await res.arrayBuffer());
console.log(`zip ${(buf.byteLength / 1048576).toFixed(1)} MB in ${((Date.now() - t0) / 1000).toFixed(1)} s`);
const zip = await JSZip.loadAsync(buf);
const files = Object.values(zip.files).filter((f) => !f.dir);
for (const f of files) console.log(`  entry: ${f.name}`);
const csv = files.find((f) => /\.csv$/i.test(f.name));
if (!csv) { console.log("no CSV in the zip"); process.exit(1); }
const text = await csv.async("string");
const lines = text.split(/\r?\n/);
console.log(`CSV ${(text.length / 1048576).toFixed(1)} MB, ${lines.length} lines`);
console.log("--- first 5 lines ---");
for (const l of lines.slice(0, 5)) console.log(l);
