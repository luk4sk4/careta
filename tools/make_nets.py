"""Turns two open ONNX models into the small files the app reads (app/src/main/assets/*.net).

    python tools/make_nets.py FOLDER       with yunet.onnx and ppocr.onnx from https://github.com/opencv/opencv_zoo

faces.net  YuNet, MIT licence, Shiqi Yu.  signs.net  PP-OCRv3 text detection, Apache 2.0, PaddlePaddle.
A file is a list of steps: what to do, which results it takes, a few whole numbers, and its weights as 16-bit floats.
"""
import os, struct, sys
import numpy as np
import onnx_lite

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets")
CONV, RELU, HARDSWISH, HARDSIGMOID, SIGMOID, POOL, MEAN, ADD, MUL, GROW, JOIN, UP = range(12)

def convert(path, outputs=None):
    nodes, w, ins, outs = onnx_lite.load(path)
    steps, ids = [], {ins[0]: 0}
    same = {}                       # names that only rearrange another result
    real = lambda n: real(same[n]) if n in same else n
    uses = {}
    for x in nodes:
        for i in x["in"]: uses[i] = uses.get(i, 0) + 1
    byname = {}
    def step(op, inputs, out, ints=(), weights=()):
        ids[out] = len(ids); steps.append([op, [ids[real(i)] for i in inputs], list(ints), [np.asarray(a, "<f4") for a in weights]]); byname[out] = steps[-1]
    for x in nodes:
        op, i, o, at = x["op"], x["in"], x["out"][0], x["at"]
        if op == "Conv":
            k = w[i[1]]; b = w[i[2]].ravel() if len(i) > 2 else np.zeros(k.shape[0])
            g = at.get("group", 1); s = at["strides"]; p = at["pads"]
            assert g in (1, k.shape[0]) and s[0] == s[1] and len(set(p)) == 1 and set(at["dilations"]) == {1} and k.shape[2] == k.shape[3]
            step(CONV, i[:1], o, (k.shape[0], k.shape[2], s[0], p[0], int(g > 1)), (k, b))
        elif op == "BatchNormalization":      # folded into the convolution before it
            before = byname[real(i[0])]; assert before[0] in (CONV, UP) and uses[i[0]] == 1
            scale, shift, mean, var = (w[n] for n in i[1:5]); m = scale / np.sqrt(var + at.get("epsilon", 1e-5))
            k, b = before[3]; shape = (-1, 1, 1, 1) if before[0] == CONV else (1, -1, 1, 1)
            before[3] = [k * m.reshape(shape), (b - mean) * m + shift]; same[o] = i[0]
        elif op == "ConvTranspose":
            k = w[i[1]]; assert k.shape[2:] == (2, 2) and at["strides"] == [2, 2]
            step(UP, i[:1], o, (k.shape[1],), (k, w[i[2]].ravel() if len(i) > 2 else np.zeros(k.shape[1])))
        elif op == "Relu": step(RELU, i, o)
        elif op == "HardSwish": step(HARDSWISH, i, o)
        elif op == "HardSigmoid": step(HARDSIGMOID, i, o, (), ([at.get("alpha", .2), at.get("beta", .5)],))
        elif op == "Sigmoid": step(SIGMOID, i, o)
        elif op == "MaxPool": assert at["kernel_shape"] == [2, 2] == at["strides"]; step(POOL, i, o)
        elif op == "GlobalAveragePool": step(MEAN, i, o)
        elif op in ("Add", "Mul"):
            const = [n for n in i if real(n) in w]
            if const:                         # a bias that came separately
                before = byname[real(next(n for n in i if n not in const))]; assert op == "Add" and before[0] in (CONV, UP), x
                before[3][1] = before[3][1] + w[const[0]].ravel(); same[o] = next(n for n in i if n not in const)
            else: step(ADD if op == "Add" else MUL, i, o)
        elif op == "Resize":
            assert at["mode"] == "nearest"; scale = w[i[2]] if len(i) > 2 and i[2] in w and w[i[2]].size else [1, 1, 2, 2]
            step(GROW, i[:1], o, (int(scale[2]),))
        elif op == "Concat": step(JOIN, i, o)
        elif op in ("Reshape", "Transpose", "Squeeze", "Unsqueeze", "Identity"): same[o] = i[0]
        else: raise ValueError(op)
    return steps, [ids[real(n)] for n in outs]

def write(name, steps, outs):
    b = bytearray(b"NET1" + struct.pack("<HH", len(steps), len(outs))) + b"".join(struct.pack("<H", o) for o in outs)
    for op, inputs, ints, weights in steps:
        b += struct.pack("<BBBB", op, len(inputs), len(ints), len(weights)) + b"".join(struct.pack("<H", i) for i in inputs) + b"".join(struct.pack("<H", i) for i in ints)
        for a in weights:
            h = np.asarray(a).ravel().astype("<f2"); assert np.isfinite(h).all(); b += struct.pack("<I", h.size) + h.tobytes()
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, name), "wb") as f: f.write(b)
    print(name, len(steps), "steps", len(b) // 1024, "KB, results", outs)

if __name__ == "__main__":
    for source, name in (("yunet.onnx", "faces.net"), ("ppocr.onnx", "signs.net")): write(name, *convert(os.path.join(sys.argv[1], source)))
