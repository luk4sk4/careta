"""Makes the music and sounds of the promo from nothing, so there is no licence to worry about.

    python make_music.py            writes public/music.wav (needs numpy)

120 beats a minute, one minor key, and every hit where src/Story.tsx has something happen.
"""
import wave
import numpy as np

SR, BEAT, BEATS = 48000, 0.5, 80
N = int(SR * BEAT * BEATS)
rng = np.random.default_rng(12)
left, right = np.zeros(N + SR * 3), np.zeros(N + SR * 3)


def put(sound, beat, gain=1.0, pan=0.0):
    i = int(beat * BEAT * SR)
    if i < 0 or i >= N: return
    a = np.sqrt((1 - pan) / 2) * 1.414; b = np.sqrt((1 + pan) / 2) * 1.414
    left[i:i + len(sound)] += sound * gain * a
    right[i:i + len(sound)] += sound * gain * b


def t(seconds): return np.arange(int(SR * seconds)) / SR
def hz(note): return 440 * 2 ** ((note - 69) / 12)


def smooth(x, k):
    """A soft low-pass: a moving average over k samples, twice."""
    c = np.ones(k) / k
    return np.convolve(np.convolve(x, c, "same"), c, "same")


def marimba(note, length=0.7):
    x = t(length); f = hz(note)
    s = np.sin(2 * np.pi * f * x) * np.exp(-6 * x) + 0.35 * np.sin(2 * np.pi * f * 3.93 * x) * np.exp(-22 * x) + 0.1 * np.sin(2 * np.pi * f * 9.6 * x) * np.exp(-55 * x)
    return s * np.minimum(1, x / 0.002) * np.minimum(1, (length - x) / 0.02)


def bass(note, length=0.42):
    x = t(length); f = hz(note)
    s = np.tanh(1.6 * (np.sin(2 * np.pi * f * x) + 0.3 * np.sin(4 * np.pi * f * x)))
    return s * np.minimum(1, x / 0.004) * np.exp(-3.2 * x) * np.minimum(1, (length - x) / 0.03)


def kick():
    x = t(0.32); f = 48 + 95 * np.exp(-38 * x)
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-10 * x) + 0.12 * rng.normal(size=len(x)) * np.exp(-300 * x)


def clap():
    x = t(0.2); n = rng.normal(size=len(x)); n = n - smooth(n, 12)
    e = sum(np.where(x >= d, np.exp(-(x - d) * r), 0) for d, r in ((0, 180), (0.011, 180), (0.022, 26)))
    return smooth(n, 3) * e * 0.7


def hat(r=95):
    x = t(0.09); n = rng.normal(size=len(x)); return (n - smooth(n, 5)) * np.exp(-r * x)


def pad(notes, length):
    x = t(length); s = np.zeros(len(x))
    for n in notes:
        for d in (-0.05, 0.05): s += np.sin(2 * np.pi * hz(n + d) * x + n) + 0.2 * np.sin(4 * np.pi * hz(n + d) * x)
    return s / len(notes) / 2 * np.minimum(1, x / 0.35) * np.minimum(1, (length - x) / 0.35)


# What the picture does.
def pop(note):
    x = t(0.13); f = hz(note) * (1 + 0.6 * np.exp(-45 * x))
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-26 * x) * np.minimum(1, x / 0.002)


def whoosh(length=0.5, up=True):
    x = t(length); n = rng.normal(size=len(x)); low = smooth(n, 46); high = smooth(n, 9) - low
    k = x / length if up else 1 - x / length
    return (low * (1 - k) * 2.2 + high * k) * np.sin(np.pi * x / length) ** 2


def slam():
    x = t(1.1); f = 38 + 120 * np.exp(-26 * x)
    return np.tanh(2 * np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-4.5 * x)) + smooth(rng.normal(size=len(x)), 7) * np.exp(-28 * x) * 1.6


def click():
    x = t(0.05); return (np.sin(2 * np.pi * 1900 * x) + 0.5 * np.sin(2 * np.pi * 900 * x)) * np.exp(-130 * x)


K, C, SLAM = kick(), clap(), slam()
# A minor, F, C, G: two bars each.
CHORDS = [(45, (57, 60, 64)), (41, (57, 60, 65)), (48, (55, 60, 64)), (43, (55, 59, 62))]
RIFF = [0, 2, 1, 2, 0, 1, 2, 1]
QUIET = [(0, 17), (66, 72)]
quiet = lambda b: any(a <= b < z for a, z in QUIET)

for bar in range(BEATS // 4):
    root, notes = CHORDS[bar // 2 % 4]; b0 = bar * 4
    put(pad(notes, 2.2), b0, 0.10 if quiet(b0) else 0.06)
    for i in range(8):
        b = b0 + i / 2
        if b >= 76 or 15.9 < b < 17: continue
        put(marimba(notes[RIFF[i]] + (12 if i % 4 == 3 else 0)), b, (0.13 if b < 6 else 0.17) * (0.8 if i % 2 else 1), pan=(-0.35, 0.35)[i % 2])
    for i in range(4):
        b = b0 + i
        if quiet(b) or b >= 76: continue
        put(K, b, 0.62); put(bass(root), b, 0.30); put(bass(root + (12 if i == 3 else 0), 0.24), b + 0.5, 0.20)
        if i % 2: put(C, b, 0.24)
        put(hat(), b + 0.5, 0.10, 0.2)
        if b >= 34: put(hat(140), b + 0.25, 0.045, -0.3); put(hat(140), b + 0.75, 0.045, -0.3)
for b in range(6, 16): put(K, b, 0.30)

for i, b in enumerate((7.5, 8.75, 10, 11.25, 12.5)): put(pop(69 + (0, 3, 5, 7, 10)[i]), b, 0.34, (-0.3, 0.3)[i % 2])
put(whoosh(0.55), 5.7, 0.55); put(whoosh(0.55), 15.9, 0.8); put(SLAM, 17, 0.75)
for i in range(3): put(pop(76 + 3 * i), 17.6 + i * 0.25, 0.22)
put(whoosh(0.5), 21.8, 0.5)
for b in (27.4, 28.6, 46, 48, 49.5, 52, 64): put(click(), b, 0.30)
put(pop(81), 25, 0.3)
put(whoosh(0.4), 33.6, 0.45)
for i in range(12): put(pop(64 + (0, 3, 5, 7, 10, 12)[i % 6] + (5 if i > 5 else 0)), 34 + i / 2, 0.20, (-0.4, 0.4)[i % 2])
put(whoosh(0.45), 43.7, 0.5); put(pop(72), 48.05, 0.35); put(pop(77), 49.55, 0.35)
put(whoosh(0.45), 55.7, 0.5); put(whoosh(0.35, False), 59, 0.45); put(whoosh(0.4), 61.5, 0.4)
put(whoosh(0.6, False), 65.6, 0.6); put(SLAM, 66.4, 0.45); put(whoosh(0.5), 71.6, 0.6); put(SLAM, 73, 0.6)
put(sum(np.pad(marimba(n, 2.4), (0, 0)) for n in (57, 64, 69, 72)), 76, 0.16)

s = np.stack([left, right], 1)[:N]
# A small room, so that it doesn't sound bare.
for d, g in ((0.031, 0.16), (0.047, 0.12), (0.071, 0.08), (0.113, 0.05)):
    k = int(d * SR); s[k:] += s[:-k, ::-1] * g
s = np.tanh(s * 1.25)
s *= 0.89 / np.abs(s).max()
s[-SR // 2:] *= np.linspace(1, 0, SR // 2)[:, None] ** 1.5
with wave.open("public/music.wav", "wb") as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes((s * 32767).astype("<i2").tobytes())
