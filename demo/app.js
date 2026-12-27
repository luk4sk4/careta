import { WORDS } from "./words.js";
import { SCREENS, TIME } from "./screens.js";

const $ = (id) => document.getElementById(id), calm = matchMedia("(prefers-reduced-motion: reduce)"), narrow = matchMedia("(max-width: 860px)");
const el = (tag, set = {}) => Object.assign(document.createElement(tag), set);
let lang = new URLSearchParams(location.search).get("lang") ?? (navigator.language.startsWith("es") ? "es" : "en");
if (!WORDS[lang]) lang = "en";
let worn = false;

// ---- the photo and its mask ----

const stage = $("stage"), mask = $("mask"), photo = $("photo"), wear = $("wear");

function tell() {
  const w = WORDS[lang];
  $("talk").textContent = worn ? w.quiet : w.talk;
  wear.textContent = worn ? w.off : w.on;
  wear.setAttribute("aria-pressed", worn);
  [...$("bubbles").children].forEach((li, i) => {
    const [real, fake] = w.bubbles[i], text = worn ? fake.replace("TIME", TIME[lang]) : real;
    li.classList.toggle("fake", worn); li.classList.toggle("gone", !text);
    if (text) li.firstElementChild.textContent = text;
  });
}

const HIT = 260; // how long the mask takes to reach the photo, as in style.css
function setWorn(on) {
  if (on === worn) return;
  worn = on;
  const p = photo.getBoundingClientRect(), s = stage.getBoundingClientRect();
  stage.style.setProperty("--x", `${p.x + p.width / 2 - s.x}px`); stage.style.setProperty("--y", `${p.y + p.height / 2 - s.y}px`);
  stage.classList.toggle("worn", on);
  if (calm.matches) return tell();
  const items = [...$("bubbles").children];
  // Each bubble folds after the hit, changes its words and opens again.
  const flip = (li, i, from) => li.animate([{ scale: from }, { scale: "1 0" }], { duration: 110, delay: on ? HIT + 90 + i * 60 : i * 40, easing: "cubic-bezier(.7,0,.84,0)", fill: "both" }).finished;
  Promise.all(items.map((li, i) => flip(li, i, "1 1"))).then(() => {
    if (worn !== on) return;
    tell();
    items.forEach((li, i) => { li.getAnimations().forEach((a) => a.cancel()); li.animate([{ scale: "1 0" }, { scale: "1 1" }], { duration: 320, delay: i * 50, easing: "cubic-bezier(.34,1.5,.64,1)", fill: "backwards" }); });
  }, () => {});
}
wear.addEventListener("click", () => setWorn(!worn));

/** Where the mask waits: at a corner of the photo, inside the page. */
function rest() {
  const t = photo.parentElement.getBoundingClientRect();
  mask.style.setProperty("--mx", `${Math.min(t.width / 2 - 55, narrow.matches ? 150 : 320)}px`); mask.style.setProperty("--my", `${t.height * (narrow.matches ? 0.4 : 0.36)}px`);
}
let grab = null;
mask.addEventListener("pointerdown", (e) => {
  if (worn) return setWorn(false);
  const b = mask.getBoundingClientRect(), t = photo.parentElement.getBoundingClientRect();
  grab = { x: e.clientX - (b.x + b.width / 2), y: e.clientY - (b.y + b.height / 2), cx: t.x + t.width / 2, cy: t.y + t.height / 2 };
  mask.setPointerCapture(e.pointerId); mask.classList.add("held");
});
mask.addEventListener("pointermove", (e) => {
  if (!grab) return;
  mask.style.setProperty("--mx", `${e.clientX - grab.x - grab.cx}px`); mask.style.setProperty("--my", `${e.clientY - grab.y - grab.cy}px`);
});
const drop = (e) => {
  if (!grab) return;
  grab = null; mask.classList.remove("held");
  const p = photo.getBoundingClientRect(), on = e.type === "pointerup" && e.clientX > p.left && e.clientX < p.right && e.clientY > p.top && e.clientY < p.bottom;
  if (on) setWorn(true);
  rest();
};
mask.addEventListener("pointerup", drop); mask.addEventListener("pointercancel", drop);
addEventListener("resize", rest);

// ---- the phone ----

const STARTS = ["setup1", "home", "compare", "ids", "report", "share1", "doc", "settings"];
const PART = { setup1: 0, setup2: 0, setup3: 0, home0: 0, home: 1, photos: 1, compare: 2, ids: 3, edit: 3, scan: 4, pick: 4, report: 4, share1: 5, cover0: 5, cover1: 5, cover2: 5, share2: 5, doc: 6, docdone: 6, settings: 7, rules: 7 };
const screen = $("screen");
let at = "home", top = null; // the screen asked for last, and the one on the phone

function show(name, move = "none", focus = false) {
  at = name;
  const s = SCREENS[lang][name], view = el("div", { className: "view" }), img = el("img", { src: `${lang}/${name}.webp`, alt: "", width: 1080, height: 2400 });
  view.append(img);
  for (const [label, x, y, w, h, to, how] of s) {
    const b = el("button", { type: "button", className: how === "next" ? "spot next" : "spot" });
    b.setAttribute("aria-label", label);
    Object.assign(b.style, { left: `${x}%`, top: `${y}%`, width: `${w}%`, height: `${h}%` });
    b.addEventListener("click", (e) => { e.stopPropagation(); show(to, how === "back" ? "back" : how === "tab" || how === "next" ? "none" : "in", true); });
    view.append(b);
  }
  // The picture is ready before it takes the place of the last one, so the phone never flashes.
  const swap = () => {
    if (at !== name) return;
    const old = top;
    screen.append(view);
    top = view;
    const gone = () => [...screen.children].forEach((c) => c !== top && c.remove()); // whichever is on top by then stays
    if (move === "none" || !old || calm.matches) gone();
    else if (move === "in") view.animate([{ translate: "100% 0" }, { translate: "0 0" }], { duration: 300, easing: "cubic-bezier(.16,1,.3,1)" }).finished.then(gone, gone);
    else { screen.insertBefore(view, old); old.animate([{ translate: "0 0" }, { translate: "100% 0" }], { duration: 220, easing: "cubic-bezier(.7,0,.84,0)" }).finished.then(gone, gone); }
    if (focus) view.querySelector(".spot.next, .spot")?.focus({ preventScroll: true });
  };
  img.decode().then(swap, swap);
  $("now").textContent = WORDS[lang].says[name];
  [...$("parts").children].forEach((b, i) => (i === PART[name] ? b.setAttribute("aria-current", "true") : b.removeAttribute("aria-current")));
}
// A press where there is nothing shows what can be pressed.
screen.addEventListener("click", () => { screen.classList.remove("show"); void screen.offsetWidth; screen.classList.add("show"); });
screen.classList.add("guide");

// ---- words ----

/** Who took each photo, and its page on Wikimedia Commons. */
const CREDITS = [["PICSELI", "Scooter_and_brick_building"], ["Alexis Brown", "Young_people_in_conversation"], ["Artur Aleksanian", "Balcony_in_Kyiv"], ["Margo Brodowicz", "Jack_Russell_puppy"], ["Sergei Solovev", "Happy_Birthday!"],
  ["Zeny Rosalina", "Interior_of_a_restaurant"], ["Jed Dela Cruz", "Subway_train_at_Spadina"], ["Vincent Versluis", "Red_Vespa"], ["Phil Coffman", "Happy_young_people_near_fire"], ["Mario Purisic", "Crowd_at_a_party"], ["Loic Djim", "On_a_balcony_in_Barcelona"], ["Tim Mossholder", "Sign_Inn"]];
$("credits").append(...CREDITS.flatMap(([by, page], i) => [i ? ", " : "", el("a", { textContent: by, href: `https://commons.wikimedia.org/wiki/File:${page}_(Unsplash).jpg` })]), ".");

function speak() {
  const w = WORDS[lang];
  document.documentElement.lang = lang; document.title = w.title;
  document.querySelectorAll("[data-w]").forEach((n) => (n.textContent = w[n.dataset.w]));
  document.querySelector("[data-alt]").alt = w.photoAlt;
  document.querySelector("[data-label]").setAttribute("aria-label", w.phone);
  $("lang").textContent = w.other; $("lang").lang = lang === "es" ? "en" : "es";
  $("parts").replaceChildren(...w.chapters.map((c, i) => { const b = el("button", { type: "button", textContent: c }); b.addEventListener("click", () => show(STARTS[i])); return b; }));
  $("list").replaceChildren(...w.facts.map(([t, d]) => { const div = el("div"); div.append(el("dt", { textContent: t }), el("dd", { textContent: d })); return div; }));
  const v = $("video"), shape = narrow.matches ? "vertical" : "wide";
  v.className = narrow.matches ? "tall" : ""; v.src = `video/careta-${lang}-${shape}.mp4`; v.poster = `video/poster-${lang}-${shape}.jpg`; v.setAttribute("aria-label", w.videoAlt);
  tell(); show(at);
}
$("lang").addEventListener("click", () => { lang = lang === "es" ? "en" : "es"; history.replaceState(null, "", `?lang=${lang}`); speak(); });
rest(); speak();
