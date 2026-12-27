export type Lang = "es" | "en";

/** What the photo says about whoever took it, and what its copy says. Null when the copy keeps quiet about it. */
type Voice = [real: string, fake: string | null];

export const WORDS: Record<Lang, {
  talk: string; mask: string; listen: string; voices: Voice[];
  auto: string; compare: string; months: string; cities: string[]; faces: string; doc: string; doc2: string; formats: string; offline: string; offline2: string; end: string; pdf: { title: string; rows: [string, string][]; end: string };
}> = {
  es: {
    talk: "Las fotos\nhablan.", mask: "Ponles\nuna careta.", listen: "Y cuentan\nesto de ti:",
    voices: [["Estabas en 40.4270, −3.7040", "Estabas en Pisa"], ["Era sábado, a las 12:41", "TIME"], ["Tienes un Galaxy S23", "Tienes un Pixel 8"], ["Te llamas Marta Vidal", null], ["Y llevo un vídeo escondido", null]],
    auto: "Haces una foto.\nLa copia se hace sola.", compare: "La misma foto,\ncon otra historia.", months: "Cada mes,\notra identidad.",
    cities: [], faces: "Un toque\ntapa cada cara.", doc: "Ese tachón\nno borra nada.", doc2: "Careta sí borra\nlo de debajo.", formats: "PDF, Word, Excel, PowerPoint y vídeos",
    offline: "Sin permiso\nde internet.", offline2: "Careta no puede enviar nada,\nni aunque quisiera.", end: "Código abierto, para Android",
    pdf: { title: "Solicitud de alquiler", rows: [["Piso", "Calle del Olmo, 2.º B"], ["Entrada", "1 de febrero de 2027"], ["Contrato", "Indefinido, desde 2022"], ["Sueldo", "2.140 € al mes"], ["Motivo", "Me mudo por trabajo"]], end: "Tengo un perro pequeño que casi nunca ladra." },
  },
  en: {
    talk: "Photos\ntalk.", mask: "Give them\na mask.", listen: "This is what\nthey say:",
    voices: [["You were at 40.4270, −3.7040", "You were in Pisa"], ["It was Saturday, 12:41", "TIME"], ["You own a Galaxy S23", "You own a Pixel 8"], ["Your name is Marta Vidal", null], ["And I’m hiding a video", null]],
    auto: "Take a photo.\nIts copy makes itself.", compare: "The same photo,\na different story.", months: "A new identity\nevery month.",
    cities: [], faces: "One tap\ncovers a face.", doc: "That black box\nhides nothing.", doc2: "Careta removes\nwhat’s under it.", formats: "PDF, Word, Excel, PowerPoint and videos",
    offline: "No internet\npermission.", offline2: "Careta couldn’t send anything\neven if it wanted to.", end: "Open source, for Android",
    pdf: { title: "Rental application", rows: [["Flat", "Olmo Street, 2B"], ["Move in", "1 February 2027"], ["Contract", "Permanent, since 2022"], ["Salary", "€2,140 a month"], ["Reason", "Moving for work"]], end: "I have a small dog who hardly ever barks." },
  },
};
