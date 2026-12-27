"""Downloads photos with every face marked by hand into pruebas/wider, to count the ones Careta misses. Nothing here is part of the app.

    python tools/fetch_faces.py
    ./gradlew -p core-tests faces

It is the validation part of WIDER FACE (Yang, Luo, Loy and Tang, 2016), 363 MB, which the model in the app didn't learn from. The photos are for research: don't publish them.
"""
import os, shutil, urllib.request as U

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "pruebas", "wider")
BASE = "https://huggingface.co/datasets/CUHK-CSE/wider_face/resolve/main/data/"

if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for name, there in (("split.zip", "wider_face_split.zip"), ("val.zip", "WIDER_val.zip")):
        path = os.path.join(OUT, name)
        if os.path.exists(path): continue
        with U.urlopen(U.Request(BASE + there, headers={"User-Agent": "metadata-test-fetcher/1.0 (offline metadata tests)"}), timeout=60) as r, open(path + ".part", "wb") as f: shutil.copyfileobj(r, f)
        os.replace(path + ".part", path); print(name, os.path.getsize(path))
