import { Audio } from "@remotion/media";
import type { CSSProperties, ReactNode } from "react";
import { AbsoluteFill, Img, staticFile, useVideoConfig } from "remotion";
import { at, BLUE, CORAL, GREEN, GROUND, IN, INK, INOUT, LINEAR, looks, Mask, MUTED, OUT, OVER, Phone, PINK, Say, SCREEN, Shot, SKY, Tap, useBeat, useTall, WHITE, YELLOW } from "./kit";
import screens from "./screens.json";
import { WORDS, type Lang } from "./words";

export const FPS = 60;
export const BEATS = 80;

/** When each part starts, in beats. make_music.py has the same moments. */
const LISTEN = 6, SLAM = 17, HOME = 22, COMPARE = 28, MONTHS = 34, GRID = 40, COVER = 44, DOC = 56, OFFLINE = 66, END = 72;

/** A colour that grows from a point until it fills the frame. */
const Wipe = ({ from, color, x, y, fast = false }: { from: number; color: string; x: number; y: number; fast?: boolean }) => {
  const b = useBeat(), { width, height } = useVideoConfig();
  if (b < from) return null;
  const r = Math.hypot(Math.max(x, width - x), Math.max(y, height - y));
  return <div style={{ position: "absolute", left: x - r, top: y - r, width: r * 2, height: r * 2, borderRadius: r, backgroundColor: color, scale: String(at(b, [from, from + (fast ? 0.8 : 1.1)], [0, 1.02], fast ? OUT : INOUT)) }} />;
};

const Between = ({ from, to, children }: { from: number; to: number; children: ReactNode }) => {
  const b = useBeat();
  return b < from || b >= to ? null : <AbsoluteFill style={{ isolation: "isolate" }}>{children}</AbsoluteFill>;
};

// ---- 1 to 3: the photo talks, and gets its mask ----

type Spot = { x: number; y: number; tail: "left" | "right" };
/** Where each bubble goes. [x] is its left edge, or its right edge when the tail is on the right. */
const SPOTS: Record<"tall" | "wide", Spot[]> = {
  tall: [{ x: 60, y: 590, tail: "right" }, { x: 1020, y: 775, tail: "left" }, { x: 60, y: 1010, tail: "right" }, { x: 1020, y: 1210, tail: "left" }, { x: 60, y: 1420, tail: "right" }],
  wide: [{ x: 800, y: 130, tail: "right" }, { x: 1850, y: 285, tail: "left" }, { x: 800, y: 470, tail: "right" }, { x: 1850, y: 640, tail: "left" }, { x: 800, y: 830, tail: "right" }],
};
const TINTS = [CORAL, SKY, PINK, GREEN, BLUE], ON = [INK, INK, INK, WHITE, WHITE];
const SPOKEN = [7.5, 8.75, 10, 11.25, 12.5];

const Bubble = ({ i, real, fake, spot, size }: { i: number; real: string; fake: string | null; spot: Spot; size: number }) => {
  const b = useBeat(), start = SPOKEN[i], turn = SLAM + 0.6 + i * 0.25;
  if (b < start || b > HOME + 0.8) return null;
  const right = spot.tail === "left";
  const flipped = b >= turn && fake !== null;
  const gone = fake === null ? at(b, [turn, turn + 0.35], [1, 0], IN) : at(b, [HOME - 0.35 + i * 0.05, HOME + 0.1 + i * 0.05], [1, 0], IN);
  if (gone === 0) return null;
  const fold = fake === null ? 1 : at(b, [turn - 0.18, turn], [1, 0], IN) + at(b, [turn, turn + 0.55], [0, 1], OVER);
  const back = flipped ? YELLOW : TINTS[i], ink = flipped ? INK : ON[i];
  return (
    <div style={{ position: "absolute", top: spot.y, ...(right ? { right: `calc(100% - ${spot.x}px)` } : { left: spot.x }), transformOrigin: right ? "12% 115%" : "88% 115%", scale: `${at(b, [start, start + 0.6], [0.3, 1], OVER) * gone} ${at(b, [start, start + 0.6], [0.3, 1], OVER) * gone * Math.max(0.02, fold)}`, opacity: at(b, [start, start + 0.12], [0, 1], LINEAR) }}>
      <div style={{ position: "relative", padding: `${size * 0.42}px ${size * 0.62}px`, borderRadius: size * 0.9, backgroundColor: flipped ? WHITE : back, color: ink, fontFamily: "Instrument", fontWeight: 700, fontSize: size, lineHeight: 1.2, whiteSpace: "nowrap" }}>
        {flipped ? fake : real}
        <svg width={size} height={size * 0.8} viewBox="0 0 50 40" style={{ position: "absolute", bottom: -size * 0.56, ...(right ? { left: size * 0.75 } : { right: size * 0.75, scale: "-1 1" }) }}>
          <path d="M6 0 H46 Q26 10 4 38 Q12 18 6 0Z" fill={flipped ? WHITE : back} />
        </svg>
      </div>
    </div>
  );
};

/** The photo itself: it fills the frame, steps back to talk, takes the hit, and ends up in the phone. */
const Photo = ({ home, part }: { home: { x: number; y: number; w: number }; part: "photo" | "mask" }) => {
  const b = useBeat(), tall = useTall(), { width, height } = useVideoConfig();
  if (b > HOME + 3.6) return null;
  const card = tall ? { x: 540, y: 1040, w: 600 } : { x: 1325, y: 540, w: 600 };
  const full = Math.max(width, (height * 3) / 4) * 1.02;
  const go = at(b, [LISTEN - 0.3, LISTEN + 1.1], [0, 1], INOUT), land = at(b, [HOME + 1.7, HOME + 3], [0, 1], INOUT);
  const w0 = full + (card.w - full) * go, w = w0 + (home.w - w0) * land;
  const x = (width / 2 + (card.x - width / 2) * go) * (1 - land) + home.x * land;
  const y = (height / 2 + (card.y - height / 2) * go) * (1 - land) + home.y * land - Math.sin(land * Math.PI) * 90;
  const ratio = 4 / 3 + (1 - 4 / 3) * land; // the row on the home screen shows squares
  const hit = at(b, [SLAM, SLAM + 0.12, SLAM + 0.75], [0, 1, 0], OUT);
  const slot = 11, drop = at(b, [SLAM - 0.55, SLAM], [0, 1], IN);
  const settle = at(b, [SLAM + 1.6, SLAM + 2.5], [0, 1], INOUT);
  const mw = (w * 0.72) * (1 - settle) + w * 0.27 * settle, r = w * 0.2 * settle;
  return (
    <div style={{ position: "absolute", left: x - w / 2, top: y - (w * ratio) / 2, width: w, height: w * ratio, rotate: `${at(b, [LISTEN - 0.3, LISTEN + 1.1], [0, -3], INOUT) * (1 - land) + hit * 2.5}deg`, scale: `${at(b, [0, LISTEN], [1, 1.06], LINEAR) - 0.06 * go + hit * 0.05} ${at(b, [0, LISTEN], [1, 1.06], LINEAR) - 0.06 * go - hit * 0.05}` }}>
      {part === "photo" && <div style={{ position: "absolute", inset: 0, overflow: "hidden", borderRadius: 34 * go * (1 - land) + home.w * 0.2 * land }}>
        <Img src={staticFile("vespa.jpg")} style={{ position: "absolute", width: "100%", height: "100%", objectFit: "cover" }} />
        <div style={{ position: "absolute", inset: 0, backgroundColor: INK, opacity: 0.42 * (1 - go) }} />
      </div>}
      {part === "mask" && b >= SLAM - 0.55 && (
        <div style={{ position: "absolute", left: "50%", top: "50%", translate: `${w * 0.4 * settle}px ${w * 0.56 * settle * (1 - land * 0.35)}px`, opacity: at(b, [HOME + 2.3, HOME + 2.8], [1, 0], LINEAR) }}>
          <div style={{ position: "absolute", left: -r, top: -r, width: r * 2, height: r * 2, borderRadius: r, backgroundColor: YELLOW, border: settle > 0 ? `${w * 0.013}px solid ${WHITE}` : undefined, boxSizing: "border-box" }} />
          <Mask slot={slot} width={mw} style={{ position: "absolute", left: -mw / 2, top: (-mw * 70) / 120, transformOrigin: "50% 50%", scale: `${3.4 - 2.4 * drop + hit * 0.12} ${3.4 - 2.4 * drop - hit * 0.14}`, rotate: `${-26 * (1 - drop) - 4 * (1 - settle) * drop}deg`, translate: `0 ${(1 - drop) * -height * 0.7}px` }} />
        </div>
      )}
    </div>
  );
};

/** Short strokes around the mask when it lands. */
const Burst = ({ x, y, r }: { x: number; y: number; r: number }) => {
  const b = useBeat();
  if (b < SLAM || b > SLAM + 1) return null;
  const k = at(b, [SLAM, SLAM + 0.9], [0, 1]), size = r * 3.2;
  return (
    <svg width={size} height={size} viewBox="-160 -160 320 320" style={{ position: "absolute", left: x - size / 2, top: y - size / 2 }}>
      {Array.from({ length: 14 }, (_, i) => {
        const a = (i / 14) * Math.PI * 2 + 0.2, from = 92 + 52 * k, to = from + 24 * (1 - k) + 1;
        return <line key={i} x1={Math.cos(a) * from} y1={Math.sin(a) * from} x2={Math.cos(a) * to} y2={Math.sin(a) * to} stroke={i % 2 ? WHITE : INK} strokeWidth={9 * (1 - k * 0.6)} strokeLinecap="round" />;
      })}
    </svg>
  );
};

// ---- 5: twelve identities ----

const MONTH = 0.5;
const Months = ({ cities, title }: { cities: string[]; title: string }) => {
  const b = useBeat(), tall = useTall(), { width, height } = useVideoConfig();
  const n = Math.min(11, Math.floor((b - MONTHS) / MONTH)), t = MONTHS + n * MONTH, look = looks[n];
  const big = tall ? 620 : 470, back = at(b, [GRID, GRID + 1], [0, 1], INOUT);
  // The grid they all end up in.
  const cols = tall ? 3 : 4, cell = tall ? 288 : 232, high = tall ? 330 : 262, gap = 22;
  const x0 = tall ? (width - cols * cell - (cols - 1) * gap) / 2 : width - 110 - cols * cell - (cols - 1) * gap;
  const y0 = tall ? 455 : (height - 3 * high - 2 * gap) / 2;
  const light = look.back === GREEN || look.back === BLUE;
  if (b < GRID) return (
    <AbsoluteFill style={{ backgroundColor: look.back }}>
      <Mask slot={n} width={big} style={{ position: "absolute", left: width / 2 - big / 2, top: tall ? 480 : 130, scale: `${at(b, [t, t + 0.35], [0.86, 1], OVER)} ${at(b, [t, t + 0.35], [1.1, 1], OVER)}`, rotate: `${at(b, [t, t + 0.4], [n % 2 ? 7 : -7, 0])}deg` }} />
      <div style={{ position: "absolute", top: tall ? 1330 : 745, width, textAlign: "center", fontFamily: "Gabarito", fontWeight: 800, fontSize: tall ? 170 : 190, letterSpacing: "-0.02em", color: light ? WHITE : INK, translate: `0 ${at(b, [t, t + 0.3], [40, 0])}px` }}>{cities[n]}</div>
    </AbsoluteFill>
  );
  return (
    <AbsoluteFill style={{ backgroundColor: GROUND }}>
      <div style={{ position: "absolute", inset: 0, backgroundColor: looks[11].back, opacity: 1 - back }} />
      {looks.map((l, i) => {
        const d = GRID + 0.1 + i * 0.05, k = at(b, [d, d + 1], [0, 1], INOUT);
        const tx = x0 + (i % cols) * (cell + gap), ty = y0 + Math.floor(i / cols) * (high + gap);
        const w = i === 11 ? cell + (width - cell) * (1 - back) : cell, h = i === 11 ? high + (height - high) * (1 - back) : high;
        const left = i === 11 ? tx * back : width / 2 - cell / 2 + (tx - width / 2 + cell / 2) * k, top = i === 11 ? ty * back : height / 2 - high / 2 + (ty - height / 2 + high / 2) * k;
        const mw = i === 11 ? big + (cell * 0.5 - big) * back : cell * 0.5;
        return (
          <div key={i} style={{ position: "absolute", left, top, width: w, height: h, borderRadius: 44 * (i === 11 ? back : 1), backgroundColor: l.back, zIndex: i === 11 ? 1 : 0, opacity: i === 11 ? 1 : at(b, [GRID + 0.3, GRID + 0.5], [0, 1], LINEAR) }}>
            <Mask slot={i} width={mw} style={{ position: "absolute", left: (w - mw) / 2, top: i === 11 ? (tall ? 480 : 130) * (1 - back) + high * 0.12 * back : high * 0.12 }} />
            <div style={{ position: "absolute", bottom: high * 0.08, width: "100%", textAlign: "center", fontFamily: "Gabarito", fontWeight: 800, fontSize: cell * 0.135, color: l.back === GREEN || l.back === BLUE ? WHITE : INK, opacity: i === 11 ? at(b, [GRID + 0.7, GRID + 1], [0, 1], LINEAR) : 1 }}>{cities[i]}</div>
          </div>
        );
      })}
      <Say text={title} from={GRID + 0.6} to={COVER - 0.5} size={tall ? 124 : 98} style={{ left: tall ? 80 : 110, top: tall ? 130 : 420 }} />
    </AbsoluteFill>
  );
};

// ---- 7: a document ----

const Paper = ({ pdf, w, style }: { pdf: (typeof WORDS)["es"]["pdf"]; w: number; style?: CSSProperties }) => {
  const b = useBeat(), k = w / 700, lift = at(b, [DOC + 3, DOC + 3.9], [0, 1], INOUT);
  return (
    <div style={{ position: "absolute", width: w, backgroundColor: WHITE, borderRadius: 14 * k, padding: `${62 * k}px ${56 * k}px`, boxSizing: "border-box", color: INK, ...style }}>
      <div style={{ fontFamily: "Gabarito", fontWeight: 800, fontSize: 58 * k, letterSpacing: "-0.02em", marginBottom: 34 * k }}>{pdf.title}</div>
      {pdf.rows.map(([a, v], i) => (
        <div key={i} style={{ display: "flex", alignItems: "center", height: 92 * k, borderBottom: `${2 * k}px solid #CBD4DF`, fontFamily: "Instrument", fontSize: 33 * k }}>
          <div style={{ width: 176 * k, fontWeight: 600, color: MUTED }}>{a}</div>
          <div style={{ position: "relative", fontWeight: 700, padding: `${8 * k}px ${10 * k}px`, margin: `0 ${-10 * k}px`, whiteSpace: "nowrap" }}>
            {i === 3 && <div style={{ position: "absolute", inset: 0, backgroundColor: YELLOW, transformOrigin: "0 50%", scale: `${at(b, [DOC + 3.5, DOC + 4.2], [0, 1])} 1`, borderRadius: 6 * k }} />}
            <span style={{ position: "relative" }}>{v}</span>
            {i === 3 && <div style={{ position: "absolute", inset: 0, backgroundColor: INK, translate: `${lift * 190 * k}px ${lift * -330 * k}px`, rotate: `${lift * 24}deg`, opacity: at(b, [DOC + 3.7, DOC + 4], [1, 0], LINEAR) }} />}
          </div>
        </div>
      ))}
      <div style={{ fontFamily: "Instrument", fontWeight: 600, fontSize: 27 * k, marginTop: 32 * k }}>{pdf.end}</div>
    </div>
  );
};

// ---- all of it ----

/** On a tall frame the enlarged phone is seen through a window, so it never reaches the headline. */
const Window = ({ open, children }: { open: number; children: ReactNode }) => {
  const tall = useTall();
  return <AbsoluteFill style={tall && open > 0 ? { clipPath: `inset(445px ${36 * open}px 0px ${36 * open}px round ${70 * open}px ${70 * open}px 0px 0px)` } : undefined}>{children}</AbsoluteFill>;
};

export const Story = ({ lang }: { lang: Lang }) => {
  const b = useBeat(), tall = useTall(), { width, height } = useVideoConfig();
  const t = WORDS[lang], s = screens[lang], src = (n: string) => `${lang}/${n}.jpg`;
  const left = tall ? 80 : 110, head = tall ? 132 : 128;
  const title: CSSProperties = { left, top: tall ? 130 : 330 };
  const phone = tall ? { w: 660, x: 193, y: 470 } : { w: 452, x: 1290, y: 28 };
  const edge = phone.w * 0.026, k = phone.w / SCREEN.w;
  /** From a point on the screen to one in the frame. */
  const on = (p: number[]) => ({ x: phone.x + edge + p[0] * k, y: phone.y + edge + p[1] * k });
  /** Moves the camera so that [p] of the phone is seen [z] times bigger, in the middle of the space for the phone. */
  const zoom = (p: number[], z: number, amount: number): CSSProperties => {
    const c = on(p), to = tall ? { x: 540, y: 1180 } : { x: 1390, y: 540 }, q = 1 + (z - 1) * amount;
    return { transformOrigin: "0 0", translate: `${(to.x - c.x * z) * amount}px ${(to.y - c.y * z) * amount}px`, scale: String(q) };
  };
  const voices = t.voices.map(([a, v]) => [a, v === "TIME" ? s.time : v] as const);
  const spots = SPOTS[tall ? "tall" : "wide"];
  const middle = tall ? { x: 540, y: 1040 } : { x: 1325, y: 540 };
  const place: CSSProperties = { left: phone.x, top: phone.y };
  const rise = (from: number, to: number) => `0 ${at(b, [from, from + 1.2], [height * 1.05, 0]) + at(b, [to - 0.45, to + 0.1], [0, height * 1.05], IN)}px`;
  const [f1, f2] = s.faces, home = { ...on(s.firstTile), w: s.tileWidth * k };

  const table = at(b, [COMPARE + 2.2, COMPARE + 3.4], [0, 1], INOUT), close = at(b, [COVER + 2.4, COVER + 3.6, COVER + 6.4, COVER + 7.4], [0, 1, 1, 0], INOUT);

  return (
    <AbsoluteFill style={{ backgroundColor: INK, overflow: "hidden" }}>
      <Audio src={staticFile("music.wav")} />

      {/* 1 to 4: the photo, its voice, its mask, and the app that does it */}
      <Between from={0} to={MONTHS}>
        <Wipe from={SLAM} color={YELLOW} {...middle} fast />
        <Wipe from={HOME - 0.2} color={SKY} x={width / 2} y={height} />
        <Window open={table}><div style={{ position: "absolute", inset: 0, ...zoom(s.table, tall ? 1.45 : 1.75, table) }}>
          <Phone width={phone.w} style={{ ...place, translate: rise(HOME + 0.3, 99) }}>
            <Shot src={src("home3")} />
            <Shot src={src("home4")} from={HOME + 3} />
            <Shot src={src("photos")} from={COMPARE - 0.6} />
            <Shot src={src("compare")} from={COMPARE + 0.6} slide />
            <Tap x={s.photosTab[0]} y={s.photosTab[1]} when={COMPARE - 0.6} />
            <Tap x={s.firstPhoto[0]} y={s.firstPhoto[1]} when={COMPARE + 0.6} from={[s.photosTab[0], s.photosTab[1]]} />
          </Phone>
        </div></Window>
        <Photo part="photo" home={home} />
        <Burst {...middle} r={tall ? 330 : 320} />
        {voices.map(([a, v], i) => <Bubble key={i} i={i} real={a} fake={v} spot={spots[i]} size={tall ? 47 : 38} />)}
        <Photo part="mask" home={home} />
        <Say text={t.talk} from={0.35} to={LISTEN - 0.7} size={tall ? 214 : 236} color={WHITE} style={{ left, top: tall ? 180 : 250 }} step={0.5} />
        <Say text={t.listen} from={LISTEN + 0.5} to={SLAM - 0.9} size={head} color={WHITE} style={title} />
        <Say text={t.mask} from={SLAM + 0.15} to={HOME - 0.6} size={tall ? 168 : 128} style={{ ...title, top: tall ? 120 : 330 }} step={0.25} />
        <Say text={t.auto} from={HOME + 0.7} to={COMPARE - 0.9} size={tall ? 96 : 92} style={{ ...title, top: tall ? 180 : 400 }} />
        <Say text={t.compare} from={COMPARE - 0.1} to={MONTHS - 0.6} size={tall ? 116 : 104} style={{ ...title, top: tall ? 150 : 400 }} />
      </Between>

      <Between from={MONTHS} to={COVER + 1}><Months cities={s.cities} title={t.months} /></Between>

      {/* 6: faces */}
      <Between from={COVER - 0.2} to={DOC + 1}>
        <Wipe from={COVER - 0.2} color={CORAL} x={width / 2} y={height} />
        <Window open={close}><div style={{ position: "absolute", inset: 0, ...zoom([540, tall ? 1100 : 1020], tall ? 1.45 : 1.6, close) }}>
          <Phone width={phone.w} style={{ ...place, translate: rise(COVER, DOC) }}>
            <Shot src={src("share1")} />
            <Shot src={src("cover0")} from={COVER + 2} />
            <Shot src={src("cover1")} from={COVER + 4} />
            <Shot src={src("cover2")} from={COVER + 5.5} />
            <Shot src={src("share2")} from={COVER + 8} />
            <Tap x={s.pill[0]} y={s.pill[1]} when={COVER + 2} />
            <Tap x={f1[0]} y={f1[1]} when={COVER + 4} />
            <Tap x={f2[0]} y={f2[1]} when={COVER + 5.5} from={[f1[0], f1[1]]} />
            <Tap x={s.done[0]} y={s.done[1]} when={COVER + 8} from={[f2[0], f2[1]]} />
          </Phone>
        </div></Window>
        <Say text={t.faces} from={COVER + 0.7} to={DOC - 0.6} size={tall ? 134 : 124} style={title} />
      </Between>

      {/* 7: documents */}
      <Between from={DOC - 0.2} to={OFFLINE + 1}>
        <Wipe from={DOC - 0.2} color={PINK} x={width / 2} y={height} />
        <Paper pdf={t.pdf} w={tall ? 860 : 800} style={{ left: tall ? 110 : 1000, top: tall ? 620 : 170, translate: `${at(b, [DOC + 5.5, DOC + 6.3], [0, -width], IN)}px ${at(b, [DOC, DOC + 1.2], [height, 0])}px`, rotate: `${at(b, [DOC, DOC + 1.4], [9, 2])}deg` }} />
        <Phone width={phone.w} style={{ ...place, top: phone.y + (tall ? 20 : 0), translate: rise(DOC + 5.5, 99) }}>
          <Shot src={src("doc")} />
          <Shot src={src("docdone")} from={DOC + 8} slide />
          <Tap x={540} y={2056} when={DOC + 8} />
        </Phone>
        <Say text={t.doc} from={DOC + 0.6} to={DOC + 5.1} size={tall ? 134 : 124} style={title} />
        <Say text={t.doc2} from={DOC + 5.7} to={OFFLINE - 0.5} size={tall ? 124 : 112} style={{ ...title, top: tall ? 100 : 330 }} />
        <div style={{ position: "absolute", left, top: tall ? 372 : 640, width: tall ? undefined : 760, fontFamily: "Instrument", fontWeight: 600, fontSize: tall ? 43 : 44, lineHeight: 1.3, textWrap: "balance", color: INK, opacity: at(b, [DOC + 6.8, DOC + 7.4, OFFLINE - 0.5, OFFLINE - 0.1], [0, 1, 1, 0], LINEAR) }}>{t.formats}</div>
      </Between>

      {/* 8: no internet */}
      <Between from={OFFLINE - 0.4} to={END + 1.2}>
        <Wipe from={OFFLINE - 0.4} color={INK} x={width / 2} y={height / 2} />
        <Say text={t.offline} from={OFFLINE + 0.3} to={END - 0.3} size={tall ? 176 : 220} color={WHITE} style={{ left, top: tall ? 660 : 230 }} step={0.2} />
        <Say text={t.offline2} from={OFFLINE + 1.6} to={END - 0.4} size={tall ? 66 : 68} color={SKY} style={{ left, top: tall ? 1070 : 720 }} step={0.06} />
      </Between>

      {/* 9: the name */}
      <Between from={END - 0.2} to={BEATS + 1}>
        <Wipe from={END - 0.2} color={YELLOW} x={width / 2} y={tall ? 760 : height / 2} />
        <End line={t.end} />
      </Between>
    </AbsoluteFill>
  );
};

const End = ({ line }: { line: string }) => {
  const b = useBeat(), tall = useTall(), { width, height } = useVideoConfig(), hit = END + 1;
  const w = tall ? 460 : 400, drop = at(b, [hit - 0.5, hit], [0, 1], IN), squash = at(b, [hit, hit + 0.12, hit + 0.8], [0, 1, 0]);
  const x = tall ? width / 2 : 560, y = tall ? 700 : height / 2;
  const box: CSSProperties = tall ? { left: 0, width, textAlign: "center" } : { left: 850 };
  return (
    <>
      <Mask slot={11} width={w} style={{ position: "absolute", left: x - w / 2, top: y - (w * 70) / 120, scale: `${1 + squash * 0.1} ${1 - squash * 0.12}`, rotate: `${(1 - drop) * -18}deg`, translate: `0 ${(1 - drop) * -height}px`, transformOrigin: "50% 90%" }} />
      <Say text="Careta" from={hit + 0.1} to={99} size={tall ? 250 : 260} style={{ ...box, top: tall ? 1010 : 270 }} />
      <div style={{ position: "absolute", ...box, top: tall ? 1320 : 590, fontFamily: "Instrument", fontWeight: 600, fontSize: tall ? 54 : 50, color: INK, opacity: at(b, [hit + 0.9, hit + 1.5], [0, 1], LINEAR) }}>{line}</div>
      <div style={{ position: "absolute", ...box, top: tall ? 1420 : 680, opacity: at(b, [hit + 1.4, hit + 1.5], [0, 1], LINEAR), scale: String(at(b, [hit + 1.4, hit + 2.1], [0.86, 1])), transformOrigin: tall ? "50% 50%" : "0 50%" }}>
        <span style={{ display: "inline-block", padding: "0.5em 0.85em", borderRadius: 100, backgroundColor: INK, color: WHITE, fontFamily: "Instrument", fontWeight: 700, fontSize: tall ? 46 : 44 }}>github.com/luk4sk4/careta</span>
      </div>
    </>
  );
};
