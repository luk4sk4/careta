"""Makes the sample videos for VideoTest. Needs ffmpeg with x264 and x265. Every hidden thing is a word starting with SECRET.

    python tools/make_video_samples.py app/src/test/resources/videos
"""
import pathlib, struct, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor

OUT = pathlib.Path(sys.argv[1]); OUT.mkdir(parents=True, exist_ok=True)
TMP = pathlib.Path(tempfile.mkdtemp())
WHEN = "2026-12-24T13:32:07Z"
SEI = "086f3693-b7b3-4f2c-9653-21492feee5b8+SECRETsei"


def ffmpeg(out, *args):
    subprocess.run(["ffmpeg", "-v", "error", "-y", *map(str, args), str(out)], check=True)
    return pathlib.Path(out)


def source(seconds, size="320x180", rate=30):
    return ["-f", "lavfi", "-i", f"testsrc2=s={size}:r={rate}:d={seconds}", "-f", "lavfi", "-i", f"sine=440:r=48000:d={seconds}"]


def box(kind, *inside):
    body = b"".join(inside)
    return struct.pack(">I", len(body) + 8) + (kind.encode("latin1") if isinstance(kind, str) else kind) + body


def boxes(data):
    at, found = 0, []
    while at + 8 <= len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        found.append((kind, data[at + 8:at + size])); at += size
    return found


def edit(data, path, change):
    """Replaces the contents of every box at [path]."""
    return b"".join(box(k, (change(b) if len(path) == 1 else edit(b, path[1:], change)) if k == path[0] else b) for k, b in boxes(data))


def keys(pairs):
    names = b"".join(struct.pack(">I", len(k) + 8) + b"mdta" + k.encode() for k, _ in pairs)
    values = b"".join(box(struct.pack(">I", i + 1), box("data", struct.pack(">II", 1, 0), v.encode())) for i, (_, v) in enumerate(pairs))
    return box("meta", box("hdlr", bytes(8), b"mdta", bytes(13)), box("keys", struct.pack(">II", 0, len(pairs)), names), box("ilst", values))


def text(kind, value):
    return box(kind, struct.pack(">HH", len(value), 0x15C7), value.encode())


def phone():
    """A phone's recording with every kind of hidden thing we know about."""
    (TMP / "gps.srt").write_text("1\n00:00:00,000 --> 00:00:02,000\nSECRETgpslog\n")
    made = ffmpeg(TMP / "phone.mp4", *source(2), "-i", TMP / "gps.srt", "-map", 0, "-map", 1, "-map", 2, "-c:v", "libx264", "-g", 15, "-bf", 0, "-b:v", "120k",
                  "-bsf:v", f"h264_metadata=sei_user_data={SEI}", "-c:a", "aac", "-ac", 2, "-c:s", "mov_text", "-metadata", f"creation_time={WHEN}",
                  "-metadata:s:v", "handler_name=SECREThandler", "-metadata:s:v", "encoder=SECRETencoder", "-metadata", "title=SECRETtitle").read_bytes()
    out = b""
    for kind, body in boxes(made):
        if kind == b"mdat": body += b"SECRETbetween the samples"
        if kind == b"moov":
            udta = box("udta", text("\u00a9xyz", "+39.4621-000.3744/"), box("auth", bytes(4), b"\x15\xc7SECRETowner\0"),
                       box("smta", bytes(4), box("saut", bytes(6)), box("mdln", b"SM-SECRETmodel")), box("cami", bytes(4), b"SECRETcamera"), box("XMP_", b"<x:xmpmeta>SECRETxmp</x:xmpmeta>"))
            body = b"".join(box(k, b) for k, b in boxes(body) if k != b"udta") + udta
            body += keys([("com.android.version", "15"), ("com.samsung.android.utc_offset", "+0100"), ("com.example", "SECRETkey")]) + box("free", b"SECRETfree")
        out += box(kind, body)
    out += box("uuid", bytes.fromhex("be7acfcb97a942e89c71999491e3afac"), b"<x:xmpmeta>SECRETuuid</x:xmpmeta>") + b"\0\0\0\0SECRETtail"
    (OUT / "phone.mp4").write_bytes(out)


def hevc():
    """H.265 with frames out of order, turned a quarter, with the encoder's own notes."""
    flat = ffmpeg(TMP / "flat.mp4", *source(2), "-c:v", "libx265", "-x265-params", "log-level=none:keyint=30:bframes=3", "-tag:v", "hvc1", "-b:v", "120k",
                  "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-c:a", "aac", "-metadata", f"creation_time={WHEN}")
    ffmpeg(OUT / "hevc.mp4", "-display_rotation", 90, "-i", flat, "-c", "copy", "-map_metadata", 0)


def iphone():
    ffmpeg(OUT / "iphone.mov", *source(2), "-c:v", "libx264", "-g", 30, "-b:v", "120k", "-c:a", "aac", "-metadata", f"creation_time={WHEN}", "-movflags", "use_metadata_tags",
           "-metadata", "com.apple.quicktime.location.ISO6709=+39.4621-000.3744+012.345/", "-metadata", "com.apple.quicktime.make=Apple", "-metadata", "com.apple.quicktime.model=iPhone SECRET",
           "-metadata", "com.apple.quicktime.software=SECRETsoftware")


def trimmed():
    """The first second and a half was trimmed off without touching the frames, so it is still there."""
    whole = ffmpeg(TMP / "whole.mp4", *source(5), "-c:v", "libx264", "-g", 60, "-b:v", "120k", "-c:a", "aac")
    ffmpeg(OUT / "trimmed.mp4", "-ss", 1.5, "-i", whole, "-c", "copy")
    # One complete frame at the very start: there is nowhere else to begin.
    long = ffmpeg(TMP / "long.mp4", *source(2), "-c:v", "libx264", "-g", 300, "-sc_threshold", 0, "-b:v", "80k", "-c:a", "aac")
    ffmpeg(OUT / "stuck.mp4", "-ss", 1, "-i", long, "-c", "copy")

    def twice(b): return b[:4] + struct.pack(">I", 2) + b[8:20] * 2
    (OUT / "joined.mp4").write_bytes(edit(long.read_bytes(), [b"moov", b"trak", b"edts", b"elst"], twice))


def others():
    ffmpeg(OUT / "silent.mp4", *source(1)[:4], "-c:v", "libx264", "-b:v", "80k")
    ffmpeg(OUT / "pieces.mp4", *source(1), "-c:v", "libx264", "-b:v", "80k", "-c:a", "aac", "-movflags", "frag_keyframe+empty_moov")
    ffmpeg(OUT / "old.mp4", *source(1), "-c:v", "mpeg4", "-b:v", "80k", "-c:a", "aac")
    ffmpeg(OUT / "sound.mp4", *source(1), "-map", 1, "-c:a", "aac")
    whole = ffmpeg(TMP / "front.mp4", *source(1), "-c:v", "libx264", "-b:v", "80k", "-c:a", "aac", "-movflags", "faststart").read_bytes()
    (OUT / "cut.mp4").write_bytes(whole[:len(whole) * 3 // 4])


with ThreadPoolExecutor(4) as pool:
    for job in [pool.submit(f) for f in (phone, hevc, iphone, trimmed, others)]: job.result()
