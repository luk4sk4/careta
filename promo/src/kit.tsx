import { loadFont } from "@remotion/fonts";
import type { CSSProperties, ReactNode } from "react";
import { Easing, Img, interpolate, staticFile, useCurrentFrame, useVideoConfig } from "remotion";

// The app's own colours, letters and masks (ui/Kit.kt).
export const INK = "#14213A", GROUND = "#EDF1F5", MUTED = "#4C5A72", YELLOW = "#F7C02D", BLUE = "#2B5BD7", CORAL = "#F2654A", GREEN = "#1A7A4F", PINK = "#F5A3BE", SKY = "#A9D3F2", WHITE = "#FFFFFF";

loadFont({ family: "Gabarito", url: staticFile("gabarito_800.ttf"), weight: "800" });
loadFont({ family: "Instrument", url: staticFile("instrument_600.ttf"), weight: "600" });
loadFont({ family: "Instrument", url: staticFile("instrument_700.ttf"), weight: "700" });

/** Everything is timed in beats of the music: 120 a minute, so half a second each. */
export const FRAMES = 30;
export const useBeat = () => useCurrentFrame() / FRAMES;

export const OUT = Easing.bezier(0.16, 1, 0.3, 1), IN = Easing.bezier(0.7, 0, 0.84, 0), INOUT = Easing.bezier(0.7, 0, 0.2, 1), OVER = Easing.bezier(0.34, 1.5, 0.64, 1), LINEAR = Easing.linear;

/** The value at beat [b], from [values] at [beats]. */
export const at = (b: number, beats: number[], values: number[], easing: (n: number) => number = OUT) =>
  interpolate(b, beats, values, { easing, extrapolateLeft: "clamp", extrapolateRight: "clamp" });

export const useTall = () => {
  const { width, height } = useVideoConfig();
  return height > width;
};

type Look = { back: string; face: number; eyes: number; mouth: number; detail: number; main: string; half: string; accent: string };
const look = (back: string, face: number, eyes: number, mouth: number, detail: number, main: string, half: string, accent: string): Look => ({ back, face, eyes, mouth, detail, main, half, accent });
/** January first, as in the app. */
export const looks = [
  look(SKY, 1, 2, 2, 1, CORAL, WHITE, YELLOW), look(PINK, 2, 3, 1, 2, GREEN, YELLOW, WHITE), look(GREEN, 1, 0, 2, 0, YELLOW, WHITE, CORAL),
  look(CORAL, 0, 1, 1, 3, SKY, WHITE, YELLOW), look(BLUE, 2, 2, 0, 1, PINK, WHITE, YELLOW), look(WHITE, 0, 3, 2, 2, CORAL, PINK, YELLOW),
  look(YELLOW, 1, 1, 0, 2, GREEN, SKY, WHITE), look(SKY, 2, 0, 1, 0, WHITE, CORAL, BLUE), look(PINK, 0, 2, 0, 1, BLUE, WHITE, YELLOW),
  look(GREEN, 2, 1, 2, 3, PINK, WHITE, CORAL), look(CORAL, 1, 3, 1, 0, YELLOW, WHITE, BLUE), look(YELLOW, 0, 0, 0, 0, WHITE, BLUE, CORAL),
];
const faces = [
  "M14 22 Q60 4 106 22 Q112 84 60 134 Q8 84 14 22Z", "M20 40 Q20 8 60 8 Q100 8 100 40 L100 84 Q100 132 60 132 Q20 132 20 84Z",
  "M12 10 L40 26 Q60 20 80 26 L108 10 Q116 90 60 132 Q4 90 12 10Z",
];
const halves = [
  "M60 13 Q86 13 106 22 Q112 84 60 134Z", "M60 8 Q100 8 100 40 L100 84 Q100 132 60 132Z", "M60 23 Q70 23 80 26 L108 10 Q116 90 60 132Z",
];
const eyes = [
  "M26 56 Q40 42 54 58 Q40 68 26 56Z M94 56 Q80 42 66 58 Q80 68 94 56Z",
  "M31 58 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0Z M69 58 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0Z",
  "M27 62 A13 13 0 0 1 53 62Z M67 62 A13 13 0 0 1 93 62Z", "M40 45 L52 58 L40 71 L28 58Z M80 45 L92 58 L80 71 L68 58Z",
];
const mouths = ["M40 100 Q60 120 80 100 Q60 107 40 100Z", "M52 106 a8 8 0 1 0 16 0 a8 8 0 1 0 -16 0Z", "M43 104 L60 97 L77 104 L60 112Z"];

export const Mask = ({ slot, width, style }: { slot: number; width: number; style?: CSSProperties }) => {
  const l = looks[slot];
  return (
    <svg viewBox="0 0 120 140" width={width} height={(width * 140) / 120} style={{ display: "block", overflow: "visible", ...style }}>
      <path d={faces[l.face]} fill={l.main} />
      {l.detail % 2 === 0 && <path d={halves[l.face]} fill={l.half} />}
      {(l.detail === 1 || l.detail === 2) && <path d="M26 84 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0Z M80 84 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0Z" fill={l.accent} />}
      {(l.detail === 0 || l.detail === 3) && <path d="M60 22 L68 33 L60 44 L52 33Z" fill={l.accent} />}
      <path d={eyes[l.eyes]} fill={INK} />
      <path d="M60 58 L68 86 L52 86Z" fill={l.accent} />
      <path d={mouths[l.mouth]} fill={INK} />
    </svg>
  );
};

/** A headline whose words rise from behind their own line, hold still and leave upwards. */
export const Say = ({ text, from, to, size, color = INK, style, step = 0.14 }: { text: string; from: number; to: number; size: number; color?: string; style?: CSSProperties; step?: number }) => {
  const b = useBeat();
  if (b < from - 0.1 || b > to + 0.7) return null;
  let n = 0;
  return (
    <div style={{ position: "absolute", fontFamily: "Gabarito", fontWeight: 800, fontSize: size, lineHeight: 1.02, letterSpacing: "-0.02em", color, ...style }}>
      {text.split("\n").map((line, i) => (
        <div key={i}>
          {line.split(" ").map((word, j, all) => {
            const t = from + n++ * step;
            return (
              <span key={j} style={{ display: "inline-block", overflow: "hidden", padding: "0.08em 0.03em 0.2em", margin: `-0.08em ${j === all.length - 1 ? -0.03 : 0.21}em -0.2em -0.03em`, verticalAlign: "top" }}>
                <span style={{ display: "inline-block", translate: `0 ${at(b, [t, t + 1.1], [125, 0]) + at(b, [to, to + 0.55], [0, -125], IN)}%` }}>{word}</span>
              </span>
            );
          })}
        </div>
      ))}
    </div>
  );
};

export const SCREEN = { w: 1080, h: 2400 };

/** A phone showing real screens. Children are placed in the screen's own pixels. */
export const Phone = ({ width, children, style }: { width: number; children: ReactNode; style?: CSSProperties }) => {
  const edge = width * 0.026, k = width / SCREEN.w;
  return (
    <div style={{ position: "absolute", width: width + edge * 2, height: SCREEN.h * k + edge * 2, borderRadius: width * 0.125, backgroundColor: INK, ...style }}>
      <div style={{ position: "absolute", left: edge, top: edge, width, height: SCREEN.h * k, borderRadius: width * 0.1, overflow: "hidden", backgroundColor: GROUND }}>
        <div style={{ position: "absolute", width: SCREEN.w, height: SCREEN.h, transformOrigin: "0 0", scale: String(k) }}>{children}</div>
      </div>
    </div>
  );
};

/** One captured screen. It covers what was there from beat [from], sliding in when [slide]. */
export const Shot = ({ src, from = -1, to = 999, slide = false, y = 0 }: { src: string; from?: number; to?: number; slide?: boolean; y?: number }) => {
  const b = useBeat();
  if (b < from || b > to) return null;
  return <Img src={staticFile(src)} style={{ position: "absolute", left: 0, top: y, width: SCREEN.w, translate: slide ? `${at(b, [from, from + 0.8], [100, 0])}% 0` : undefined, boxShadow: slide ? "0 0 60px rgba(20,33,58,.25)" : undefined }} />;
};

/** A finger on the glass at beat [when], in screen pixels. */
export const Tap = ({ x, y, when, from }: { x: number; y: number; when: number; from?: [number, number] }) => {
  const b = useBeat();
  if (b < when - 0.9 || b > when + 0.9) return null;
  const go = at(b, [when - 0.9, when - 0.1], [0, 1], INOUT);
  const [fx, fy] = from ?? [x + 170, y + 260];
  return (
    <>
      <div style={{ position: "absolute", left: x - 150, top: y - 150, width: 300, height: 300, borderRadius: 150, border: `10px solid ${INK}`, opacity: at(b, [when, when + 0.05, when + 0.8], [0, 0.55, 0], LINEAR), scale: String(at(b, [when, when + 0.8], [0.35, 1])) }} />
      <div style={{ position: "absolute", left: fx + (x - fx) * go - 55, top: fy + (y - fy) * go - 55, width: 110, height: 110, borderRadius: 55, backgroundColor: INK, border: "6px solid white", opacity: at(b, [when - 0.9, when - 0.6, when + 0.35, when + 0.7], [0, 0.72, 0.72, 0], LINEAR), scale: String(at(b, [when - 0.12, when, when + 0.35], [1, 0.72, 1])) }} />
    </>
  );
};
