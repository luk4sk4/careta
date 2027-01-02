# Careta

An Android app that makes copies of your photos, videos and documents with someone else's metadata: another name, another phone,
another city, another time. You get a new identity each month. Originals are never changed, and the app has no internet permission.

**[Try it in your browser](https://luk4sk4.github.io/careta/)**: real screens of the app you can press, and a video of 40 seconds.

[![Careta’s promo video](demo/video/poster-en-wide.jpg)](https://luk4sk4.github.io/careta/)

## Install

Download the APK from the [latest release](https://github.com/luk4sk4/careta/releases/latest) and open it on a phone with Android 10
or newer. Android asks you to allow apps from outside its store. Careta doesn't update itself: new versions appear on that page.

## Photos

1. Android wakes the app when a new photo appears (`work/Watcher.kt`).
2. The picture is redrawn from its pixels, so nothing hidden in the original file comes along (`media/Processor.kt`).
3. Metadata is written from scratch for the identity of the month the photo was taken (`core/Faker.kt`, `core/ExifWriter.kt`).
   The file is laid out and compressed the way that phone's camera does it (`core/Camera.kt`, `core/JpegWriter.kt`).
4. The copy is read back and checked. If anything is off, it is thrown away and the photo is listed as a problem.
5. The copy goes to `Pictures/Safe`. The share menu does the same for one share, using the rule for the chosen app. Its first
   choice, "Just copy", saves the copy in `Pictures/Safe` instead of sending it. Copies saved that way are never deleted on their own.

New photos are looked for in the camera's folders, Download and Screenshots, and in any other folder you add in Settings, with
everything inside it. The time moves 3 days, 1 hour and 27 minutes earlier, or by as much as you choose, always the same for every
copy. A copy never comes from the future: if your choice would put it there, it moves by the usual amount instead. Everyone who
reads this knows that amount, so pick your own if someone might work out the real time from a copy.

Copies with an identity are always JPEG files. Four kinds of picture need more care:

- **HEIC and AVIF.** `core/Hidden.kt` reads the turn, the metadata and the notes from the file's own container, because Android's
  reader misses some of them, such as those of recent Samsungs.
- **Photos with motion.** The seconds of video inside, and Samsung's own notes after the picture, never reach the copy. The scan
  names them. A Samsung may even note the country of the mobile network with location turned off.
- **HDR.** A photo may carry a second, grey picture that says how much brighter a screen may show each part. Copies keep it, drawn
  again and black under covers, when the fake phone writes it: Pixels since October 2023 and the Galaxy S24 (`core/BrightMap.kt`).
  This needs Android 14. Without it, and in HEIC photos from iPhones, the copy looks as it does on an ordinary screen.

- **GIF, and WebP and PNG that move.** The copy keeps every frame as it is and stays the same kind of file (`core/Moving.kt`).
  Only the parts needed to play it are copied, so comments, editing notes, metadata, colour profiles and anything after the end
  stay behind. It gets no identity: a GIF that says it comes from a camera would stand out. Covering something makes a photo of
  its first moment instead. The share menu plays it, because faces and writing are only looked for in that first moment. AVIF
  that moves becomes a photo.

### Phones and time

Makers change how their cameras write files. Samsung did with One UI 6.1 in the spring of 2024 and Google did several times, so a
copy follows the version its phone had on the day of the photo. `core/Updates.kt` holds what Samsung has released, and
`tools/fetch_updates.py` brings it up to date. Run it now and then: otherwise copies of new photos come from a phone that stopped
updating.

The numbers follow the phone too: time, ISO, brightness and focus. `core/Meter.kt` takes from the real photo only how much light
there was, a little changed, and splits it as the fake phone's camera would. Your own numbers would give the copy away, and could
lead back to the original.

### Covering what can be seen

Before you share or save a photo, Careta looks for faces and writing and offers to cover them. You can tap each one or draw over
anything else with a box, an oval, a brush, a mask or a blur, and undo and redo each step. Covers are painted into the pixels
before the copy is made, so nothing is left underneath.

A usual blur can sometimes be undone: [this study](https://petsymposium.org/popets/2016/popets-2016-0047.php) read blurred and
pixelated text. Careta's (`Smear` in `media/Covers.kt`) keeps only a few average colours, each a bit wrong at random, and paints a
soft surface with them. A face comes down to about five by six colours. It still says a little, such as the colour of the hair, so
the app recommends a box for names and numbers.

**Copies for one use.** When someone asks for a photo of your ID, "ID card" on the home screen makes a copy marked for them (`core/Stamp.kt`,
`media/Stamps.kt`). Who it is for, why and the date go across the whole picture, all the faces and writing that are found start covered, and you
tap what they need to see. It carries no metadata and no made-up identity. Every letter of the mark is placed a little differently,
because [a regular watermark can be taken off](https://research.google/blog/making-visible-watermarks-more-effective/). With care it can still be painted over: it says what the copy is for, it doesn't
lock it. Spain's data protection agency [advises covering](https://www.aepd.es/preguntas-frecuentes/1-tus-derechos/3-identificacion-con-dni) what isn't needed to identify you, such as the support number and the issuing team.

Two small open models do the looking, on the phone (`core/Finder.kt`). `core/Net.kt` runs them, about 200 lines instead of a
library of several megabytes. The photo is searched whole and then in four overlapping parts, enlarged, for small faces
(`Search`). It can miss some, and it doesn't recognise places, so the app asks you to look too.

How many does it miss? In 538 hard photos, mostly crowds, with 5,779 faces marked by hand, it left out 5% of those at least 80 pixels
high (1% of the sharp ones with nothing in front), 9% of those from 40 to 80, 12% from 24 to 40 and 19% from 16 to 24. It also proposes
about one mark per photo where nobody had marked a face. Some of those are heads seen from behind; the rest are mistakes you can ignore. To measure it again:

    python tools/fetch_faces.py
    ./gradlew -p core-tests faces

## Documents

Choosing a file with the button in the middle, or sharing one to Careta, shows what a PDF, Word, Excel or PowerPoint file gives away and makes a copy.

1. The file is copied to a private folder and recognised by its content (`docs/Documents.kt`).
2. A new file is built, and only known parts go into it (`docs/pdf/PdfRebuild.kt`, `docs/office/OfficeJob.kt`). Pages are
   never turned into pictures: text stays text.
3. Covered, invisible and off-page text is removed from PDFs, and so are covered or cropped parts of photos
   (`docs/pdf/HiddenText.kt`, `docs/pdf/HiddenPixels.kt`).
4. The copy is opened again and compared with the original, page by page (`docs/pdf/PdfCheck.kt`,
   `docs/office/OfficeCheck.kt`). If anything is off there is no copy, and Careta says why.
5. The copy goes to `Download/Safe` and isn't deleted automatically.

## Videos

Share a video to Careta, alone or together with photos, or choose one in the app to see what it gives away
(`core/Clip.kt`). New videos can get a copy in `Movies/Safe` as well. That is off until you turn on "Videos" in Settings,
because each copy takes as much space as the video. `media/Videos.kt` connects the app to the engine, which needs no Android:

1. The file's index is read, and only the picture and the sound are taken out (`core/Mp4.kt`). H.264 and H.265 with AAC
   sound, in `.mp4` or `.mov`, which is what phones record.
2. The frames aren't compressed again, so the quality is exactly the same. Notes that cameras and editors hide between
   them are removed (`core/Codec.kt`).
3. A new file is built around them, laid out and labelled the way the fake phone does it (`core/VideoCopy.kt`,
   `core/Faker.kt`). Motion and GPS tracks, trimmed parts, the edit history and leftovers stay behind.
4. The copy is opened again and must hold the same frames, our labels and not one byte more.

The layout follows Android's own `MPEG4Writer.cpp`, the tag names in ExifTool, and real recordings from a Samsung and a
Pixel. Two details matter: phones name a video when it starts and date it when it ends, and they store that date in UTC.

## Text for an AI

Before you paste something into an AI, Careta changes the personal data in it for made-up data of the same kind, and puts yours back
in the answer. It's on the home screen, in the share menu, and in the menu that appears over chosen text, next to Copy. In a box you are
writing in, that one puts the result in its place.

**What changes** (`core/Swap.kt`). Names, emails, profiles, phones, DNI, NIE, CIF, passports, bank accounts, cards, social security numbers,
number plates, addresses, dates of birth, internet addresses, passwords and keys, and the words you add. A number only counts when its
check letter or digits are right, so an order number isn't taken for an ID. Each one can be left as it is.

Other tools leave tags such as `[NAME_1]`. Made-up data keeps the text readable: the AI sees a person, a bank account that adds up
or a street. The numbers come from ranges nobody has been given: phones starting with 79, which Spain
[keeps for when mobiles need more](https://www.boe.es/diario_boe/txt.php?id=BOE-A-2010-5251), or with 99, which [has no use yet](https://www.boe.es/buscar/act.php?id=BOE-A-2004-21841), accounts of a bank that doesn't exist, and `example.com`. What stands for what stays in a
private file on the phone, for as many days as copies do.

What you write, and the answer you paste, are still there when you come back to the screen. They stay in another private file (`data/Draft.kt`)
until you delete them, and for no more days than copies do. Text that comes from another app is not kept there, and never shows the one that is: that
way in doesn't ask for the fingerprint.

**How you write** (`core/Style.kt`). It can also remove habits a program can count: emojis, laughs, exclamations, shortened words, missing
accents, fillers, favourite connectors and very long sentences. It makes two texts harder to link, not impossible, and nobody has measured by how
much yet. The other choice adds a line that asks the AI to rewrite the text. In
[a study of 2023](https://arxiv.org/abs/2310.16111) that cut by about half how often a program guessed the author, and by a quarter when the program was ready for it. But the AI sees how you write.

### On a computer

`desktop/` has the same for the clipboard. It needs Java 17.

```
./gradlew -p desktop installDist
desktop/build/install/careta/bin/careta out           # changes what you copied. Now paste it
desktop/build/install/careta/bin/careta back          # copy the answer first: this puts your data back in it
desktop/build/install/careta/bin/careta out --plain   # also takes out how you write
desktop/build/install/careta/bin/careta forget
```

With `-` at the end it reads from a pipe instead. Your own words go in `.careta/words.txt` in your personal folder, one on each line. What stands
for what is next to it for 7 days, without a password: anybody who can read your files can read it.

## Voice notes

Careta says the same with another voice. Share a recording to it, or choose one in the app, listen to the result and send it. Each
note gets a new voice at random, so two of them are harder to link, and you can ask for another one.

`core/Voice.kt` takes apart the sound of the throat and the shape the mouth gives it, and changes both: the pitch, the tune, the length of
the mouth, the places of its resonances, the tone and, a little, the pace. Changing only the pitch would leave the mouth as it was. The idea comes from
[the McAdams method](https://arxiv.org/abs/2011.01130), the usual starting point in research on hiding voices.

The new file holds only the sound: no name, no date, no place, no phone. It's an Opus voice note, like those of messaging apps. Nothing leaves
the phone.

**What was measured.** In 18 notes made from two voices of Windows, in English, a speech recogniser misheard 3.1% of the words, and 1.7% before
the change. How often a program still recognises the person was not measured, nor were real people or other languages. `tools/voices.py` has the first test.
On a TCL 50 Pro NXTPAPER, a note of one minute takes 18 seconds and one of five, a minute and a half.

## Limits

- A new voice doesn't hide your words, your accent, your pauses or the noise behind you. A program made to compare voices, run by someone who knows how
  Careta works, may still recognise you. Recordings can last up to 10 minutes, and when two people speak both get the same change.
- In a text it can't find what only makes sense to a person, such as "the only florist in my village", a name it doesn't know without
  something like "my name is" before it, or a city on its own.
- It can cover faces and writing in photos, but it may miss some, and it can't tell which landmarks give a place away. In
  videos, and in pictures that keep moving, it covers nothing.
- It can't hide the sensor noise pattern experts can use to match photos to a camera.
- Makers add private blocks and notes to their photos. Careta doesn't invent those, so an expert
  can tell a copy from a photo straight from the camera. For the newer format of the Galaxy S21, S22 and A54 there was no real photo
  of the same phone to compare with, only other Galaxys. The Xiaomi 13 puts such blocks inside its metadata, so new
  identities no longer get that phone, though you can still choose it.
- It doesn't open RAW photos or any other kind of file it doesn't know (`core/Format.kt`), whatever their name says. Careta opens new
  photos by itself, and [spyware has come into phones](https://unit42.paloaltonetworks.com/landfall-is-new-commercial-grade-android-spyware/) in a
  RAW photo called `.jpg`. A flaw in how Android reads the usual kinds could still be used: keep your phone up to date.
- Android can't open some HEIC photos, such as the 10-bit ones of Sony cameras. Careta says so and makes no copy.
- Apps that can read your whole gallery still see the originals.
- Many apps get no location at all when they read the Safe album, because Android blanks it. The share menu avoids that.
- It doesn't change what you wrote in a document. Your name in the text, your language and your style stay.
- An expert can tell that a document was rebuilt, and the size of a black box hints at how long the text under it was.
- Not supported: protected PDFs, Adobe XFA forms, PDFs over 50 MB or 300 pages, `.doc`, `.xls`, `.ppt`, files with macros.
- Videos stored in pieces by streaming apps, other formats such as AV1, and videos that were cut and joined without
  exporting them aren't copied. Careta says why.
- A copy needs free space for a second video, or for a third while it is saved in `Movies/Safe`. Shared copies are deleted
  after a day.
- A trimmed video can only start at a complete frame, so its copy may start a moment later than the original.
- The way a phone compresses video depends on its chip. An expert can tell that it doesn't match the fake phone.

## Build

Needs JDK 17 or newer and the Android SDK.

    ./gradlew :app:testDebugUnitTest
    ./gradlew :app:assembleRelease

Release builds are signed when `signing.properties` and `careta.jks` are in this folder. Keep both private and safe:
updates only install over the current app if they are signed with the same key.

R8 takes out of a release what Careta doesn't use, so what goes wrong there may not show in the other tests. These run on a phone with that same
build, and say in the log how long the slow parts take with its newest photo:

    ./gradlew -PtestBuildType=release :app:assembleRelease :app:assembleReleaseAndroidTest
    adb install -r app/build/outputs/apk/release/app-release.apk
    adb install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
    adb shell am instrument -w -e speed 5 app.careta.test/androidx.test.runner.AndroidJUnitRunner
    adb logcat -d -s speed

`app/src/main/baseline-prof.txt` says what Android should translate before the first start.

The part in `core/` doesn't need the Android SDK. This compiles it and runs its tests, videos included:

    ./gradlew -p core-tests test

`core/Catalog.kt` holds the phones, cities and names. `core/Spanish.kt` holds the Spanish text; the English sentences in the
code are its keys, and a test fails if one has no translation.

`tools/voices.py` checks whether new voices are still understood. It needs `faster-whisper`, and a folder of WAVs:

```
./gradlew -p core-tests voices -Pfrom=voices -Pto=changed -Ptimes=3
python tools/voices.py changed
```

`tools/delator.py` attacks the copies: `judge FILE…` compares them with real photos of the same phone and lists every
difference in the format. It only compares photos of the same period. `tools/fetch_samples.py` downloads the real ones from Wikimedia
Commons into `pruebas/`, which isn't in git. `tools/check_cities.py` checks the neighbourhoods of the catalogue against
OpenStreetMap: no rivers, no sea, no wrong heights.

`tools/lab.py` turns that into a score. It plays an expert who has read this code, made copies with it and compared them with real photos: 100
means they do no better than tossing a coin, 0 that they are always right. It runs with every push and fails if copies pass worse than before.
What it measures, what it leaves out and how it checks itself is in [lab/LABORATORIO.md](lab/LABORATORIO.md) (in Spanish).

    pip install -r lab/requirements.txt
    ./gradlew -p core-tests copies
    python tools/lab.py score
    python tools/test_lab.py

`python tools/lab.py collect` sums up the photos of `tools/fetch_samples.py` again in `lab/real.json` and `lab/sources.tsv`. Those two hold numbers about how
photos are written, without pictures, names, places or exact times.

Opening HEIC, wide colours and HDR, and reading and saving recordings, only work on a real Android, so those tests need a phone or an emulator:

    ./gradlew :app:connectedDebugAndroidTest

`tools/fetch_special.py` gets real photos for them, and `tools/make_heic.py` made the small ones in the repository.

The tests also run on Windows. The PDF ones draw pages with `tools/render_pdf.py`, which needs Python 3 with `pypdfium2`, `numpy` and `pillow`. Set
`RENDER=android` to imitate the viewer on a phone. `tools/make_pdf_samples.py` and `tools/make_office_samples.py` make the
sample files, and `tools/make_video_samples.py` the videos (needs ffmpeg); every hidden thing in them is a word starting
with SECRET. With ffmpeg installed, the video tests also check that every frame and sound decodes the same as before.

## Demo and video

`demo/` is the page above, plain HTML, CSS and JavaScript. `.github/workflows/pages.yml` publishes it with each push that
changes it. `node demo/check.mjs` checks that every button leads somewhere and nothing is missing. To see it, run
`python -m http.server` inside `demo/`.

`promo/` makes the video with [Remotion](https://www.remotion.dev) from the same screens, in Spanish and English, upright and wide:

    npm install
    npx remotion studio
    npx remotion render en-wide out/careta-en-wide.mp4

Every text is in `src/words.ts`. `make_music.py` writes the music with `numpy`, and it follows the same beats as `src/Story.tsx`, so
move both together. Remotion has [its own licence](https://www.remotion.dev/license), free for individuals.

The screens come from an emulator with invented data. The photos in them are from Unsplash under CC0; the page names who took each one.

## Changelog

**1.5** (not released yet)

- A new look, in the colours of the mask of each month, with what you send on the home screen and one button that takes any file
- It opens a little sooner, finds faces and writing in less time, and takes up less than half the space
- Several copies can be shared, kept or deleted at once
- Copies of an ID for one use, marked with who they are for
- Text for an AI: made-up data instead of yours, and yours back in the answer. Also on a computer, for the clipboard
- Voice notes with another voice
- Any part of a photo can be covered with a box, an oval, a brush, a mask or a blur, with undo and redo
- GIF, WebP and PNG pictures keep moving in their copies
- "Just copy" in the share menu, to save the copy without sending it
- New photos are looked for in any folder you add
- The time moves by any amount you choose
- Time, ISO, brightness and focus are written as the fake phone's camera would
- Fewer faces are missed
- RAW photos and unknown files are never opened, whatever their name says
- PDF copies no longer keep links, pen strokes or bookmarks that told what was covered
- What you write is still there when you come back, and Careta asks before you leave something it can't keep

**1.4.1**

- Free software, under the AGPL 3.0
- A demo to use in the browser, and a video
- The newest copy is shown on the home screen
- Photos the camera was still saving are copied too

**1.4**

- HEIC and AVIF photos, photos with motion, and the brightness of HDR photos
- Each photo is written as its phone did on that day
- New phones: Galaxy S24, A35 and A34, and Pixel 9 and 9a
- From 16 to 44 cities, each checked against the map

**1.3**

- Faces and writing are found and can be covered before sharing a photo
- Each copy is laid out and compressed the way the phone it claims to be does it
- Careta speaks Spanish

**1.2**

- Videos can be scanned, shared and copied

**1.1**

- Copies of photos and documents, with a new identity each month

## Licence

Careta is free software under the [GNU Affero General Public License 3.0](LICENSE).

## Libraries

PDFBox for Android 2.0.27.0 (Apache License 2.0), Bouncy Castle 1.87 (MIT-style licence), AndroidX and Kotlin (Apache
License 2.0). Models: YuNet for faces (MIT) and PP-OCRv3 text detection (Apache License 2.0). Fonts: Platypi and Host
Grotesk (SIL Open Font License), cut down to the letters the app needs. Their licences are in `licenses/`.
