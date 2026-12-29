// Runs the photo hints model in its own process (started by photoHints.ts with the model's path).
import * as ort from "onnxruntime-node";
import { modelInput, PROMPTS, promptIds, promptMask, SIDE } from "../src/core/models/photoHints";

// shortcut: runs on the processor only (20 to 40 s per 12 MP photo), use the graphics card when people look over hundreds at a time
const session = ort.InferenceSession.create(process.argv[2]);
session.catch(() => undefined); // each message reports it

process.parentPort.on("message", (e: { data: Uint8Array }) => {
  void (async () => {
    try {
      const words = [PROMPTS.length, promptIds().length / PROMPTS.length];
      const out = await (await session).run({
        input_ids: new ort.Tensor("int64", promptIds(), words), attention_mask: new ort.Tensor("int64", promptMask(), words),
        pixel_values: new ort.Tensor("float32", modelInput(e.data), [1, 3, SIDE, SIDE]),
      }, ["logits", "pred_boxes"]);
      process.parentPort.postMessage({ logits: out.logits.data, boxes: out.pred_boxes.data });
    } catch (err) {
      process.parentPort.postMessage({ error: `The model couldn't run: ${(err as Error).message}` });
    }
  })();
});
