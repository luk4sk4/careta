import { Composition } from "remotion";
import { Story, BEATS, FPS } from "./Story";
import { FRAMES } from "./kit";

export const Root = () => (
  <>
    <Composition id="es-vertical" component={Story} durationInFrames={BEATS * FRAMES} fps={FPS} width={1080} height={1920} defaultProps={{ lang: "es" as const }} />
    <Composition id="es-wide" component={Story} durationInFrames={BEATS * FRAMES} fps={FPS} width={1920} height={1080} defaultProps={{ lang: "es" as const }} />
    <Composition id="en-vertical" component={Story} durationInFrames={BEATS * FRAMES} fps={FPS} width={1080} height={1920} defaultProps={{ lang: "en" as const }} />
    <Composition id="en-wide" component={Story} durationInFrames={BEATS * FRAMES} fps={FPS} width={1920} height={1080} defaultProps={{ lang: "en" as const }} />
  </>
);
