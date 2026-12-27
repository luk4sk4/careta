// node review.mjs <composition> <folder> <beat> <beat>…: small stills of those moments, to look at the video without rendering it all.
import { bundle } from "@remotion/bundler";
import { openBrowser, renderStill, selectComposition } from "@remotion/renderer";
import path from "node:path";

const [id, out, ...beats] = process.argv.slice(2);
const serveUrl = await bundle({ entryPoint: path.resolve("src/index.ts") });
const puppeteerInstance = await openBrowser("chrome"), composition = await selectComposition({ serveUrl, id, puppeteerInstance });
const todo = [...beats];
await Promise.all(Array.from({ length: 5 }, async () => {
  for (let b; (b = todo.shift()); ) await renderStill({ serveUrl, composition, puppeteerInstance, frame: Math.min(Math.round(b * 30), composition.durationInFrames - 1), scale: composition.width > composition.height ? 0.25 : 0.3, imageFormat: "jpeg", output: path.join(out, `${id}-${b}.jpg`) });
}));
await puppeteerInstance.close({ silent: true });
