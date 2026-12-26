// Send to phone, Windows side (docs/MISSION_TRANSFER.md). A tiny HTTP server on the PC's private IPv4 addresses only,
// on a random free port, that serves one mission file at one unguessable path for 10 minutes. Everything else is 404.
// It stops when the send window closes, after 10 minutes, on a new send, when the planner window closes and on quit.
import http from "node:http";
import os from "node:os";
import { createHash, randomBytes } from "node:crypto";
import type { AddressInfo } from "node:net";
import type { SendStartResult } from "./bridge";
import { privateIPv4s, toHex, transferFileName, transferPath, transferUrl, TRANSFER_MAX_BYTES, TRANSFER_MS } from "../src/core/transfer";

interface Active {
  servers: http.Server[];
  timer: ReturnType<typeof setTimeout>;
}

let active: Active | null = null;
/** Bumped by every start and stop, so a send that is still opening its servers knows it was replaced or stopped. */
let generation = 0;

/** Stops the current send, if any. Safe to call any time. */
export function stopSend(): void {
  generation++;
  const a = active;
  active = null;
  if (!a) return;
  clearTimeout(a.timer);
  for (const s of a.servers) {
    s.close();
    s.closeAllConnections?.();
  }
}

function listen(server: http.Server, host: string): Promise<number> {
  return new Promise((resolve, reject) => {
    const onError = (e: Error) => reject(e);
    server.once("error", onError);
    server.listen({ host, port: 0, exclusive: true }, () => {
      server.off("error", onError);
      resolve((server.address() as AddressInfo).port);
    });
  });
}

/** Starts sharing one mission (its exact .dsmission bytes). Replaces any send already running. Never rejects. */
export async function startSend(name: unknown, data: unknown): Promise<SendStartResult> {
  stopSend();
  const mine = generation;
  if (!(data instanceof Uint8Array) || data.length === 0) return { urls: [], sha256: "", size: 0, expiresAt: 0, error: "Nothing to send." };
  if (data.length > TRANSFER_MAX_BYTES) {
    return { urls: [], sha256: "", size: data.length, expiresAt: 0, error: "This mission is too big to send by QR code (the phone takes up to 5 MB). Save it and copy the file to the phone instead." };
  }
  const body = Buffer.from(data);
  const fileName = transferFileName(typeof name === "string" ? name : "mission");
  const token = toHex(randomBytes(16));
  const path = transferPath(token, fileName);
  const sha256 = createHash("sha256").update(body).digest("hex");
  const size = body.length;
  const expiresAt = Date.now() + TRANSFER_MS;

  const handler: http.RequestListener = (req, res) => {
    if (req.method === "GET" && req.url === path) {
      res.writeHead(200, {
        "Content-Type": "application/octet-stream",
        "Content-Length": String(size),
        "Content-Disposition": `attachment; filename="${fileName}.dsmission"`,
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff",
      });
      res.end(body);
      return;
    }
    res.writeHead(404, { "Content-Type": "text/plain", "Content-Length": "9", "Cache-Control": "no-store" });
    res.end("Not found");
  };

  const servers: http.Server[] = [];
  const urls: string[] = [];
  for (const host of privateIPv4s(os.networkInterfaces())) {
    const server = http.createServer(handler);
    server.requestTimeout = 30_000;
    server.headersTimeout = 10_000;
    server.keepAliveTimeout = 2_000;
    server.maxConnections = 32;
    try {
      const port = await listen(server, host);
      servers.push(server);
      urls.push(transferUrl({ host, port, token, fileName, sha256, size }));
    } catch {
      server.close(); // that address couldn't be used (adapter going down...); try the others
    }
  }
  if (mine !== generation) {
    for (const s of servers) s.close(); // stopped or replaced while the servers were opening
    return { urls: [], sha256, size, expiresAt: 0, error: "Sharing was stopped." };
  }
  if (servers.length === 0) {
    return { urls: [], sha256, size, expiresAt: 0, error: "This PC isn't on a private network (home or office Wi-Fi, or a hotspot), so the phone can't reach it. Join the same Wi-Fi as the phone, or turn on the PC's mobile hotspot, then try again. Or save the mission and copy the file." };
  }
  active = { servers, timer: setTimeout(stopSend, TRANSFER_MS) };
  return { urls, sha256, size, expiresAt };
}
