"""Measures what `./gradlew -p core-tests voices` did to a folder of voices: whether the words are still understood.

    python tools/voices.py folder [--model tiny] [--language en]

It needs faster-whisper. `name.same.wav` is the original at the same rate and `name.newN.wav` each new voice. The reference is what is
understood in the original, or `name.txt` if it is there. How well a program still recognises the speaker is not measured here yet.
"""
import argparse
import pathlib
import re
import statistics
import wave


def words(s):
    return re.findall(r"\w+", s.lower())


def wrong(said, heard):
    """Words changed, missing or added, for each word said."""
    row = list(range(len(heard) + 1))
    for i, a in enumerate(said, 1):
        last, row[0] = row[0], i
        for j, b in enumerate(heard, 1):
            last, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, last + (a != b))
    return row[-1] / max(1, len(said))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("folder", type=pathlib.Path)
    p.add_argument("--model", default="tiny")
    p.add_argument("--language", default="en")
    a = p.parse_args()
    import numpy
    from faster_whisper import WhisperModel

    model = WhisperModel(a.model, device="cpu", compute_type="int8", local_files_only=True)

    def hear(f):
        with wave.open(str(f)) as w:  # 16,000 a second, as Careta writes them
            sound = numpy.frombuffer(w.readframes(w.getnframes()), "<i2").astype("float32") / 32768
        return " ".join(s.text for s in model.transcribe(sound, language=a.language, beam_size=5)[0]).strip()

    before, after = [], []
    for same in sorted(a.folder.glob("*.same.wav")):
        name = same.name[: -len(".same.wav")]
        text = a.folder / f"{name}.txt"
        heard = hear(same)
        said = words(text.read_text("utf-8") if text.exists() else heard)
        before.append(wrong(said, words(heard)))
        for new in sorted(a.folder.glob(f"{name}.new*.wav")):
            heard = hear(new)
            after.append(wrong(said, words(heard)))
            print(f"{new.name}: {after[-1]:.0%}  {heard}")
    print(f"words misheard: {statistics.mean(before):.1%} before, {statistics.mean(after):.1%} after, in {len(after)} notes")


if __name__ == "__main__":
    main()
