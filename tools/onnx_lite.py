"""Reads the few parts of an ONNX file that small vision models use, without the onnx package."""
import struct
import numpy as np

def fields(b):
    i = 0
    def varint():
        nonlocal i
        r = s = 0
        while True:
            c = b[i]; i += 1; r |= (c & 127) << s; s += 7
            if c < 128: return r
    while i < len(b):
        k = varint(); n, w = k >> 3, k & 7
        if w == 0: yield n, varint()
        elif w == 1: yield n, b[i:i + 8]; i += 8
        elif w == 5: yield n, b[i:i + 4]; i += 4
        else:
            size = varint(); yield n, b[i:i + size]; i += size

signed = lambda v: v - (1 << 64) if v >= 1 << 63 else v
def packed(b):
    out = []; i = 0
    while i < len(b):
        r = s = 0
        while True:
            c = b[i]; i += 1; r |= (c & 127) << s; s += 7
            if c < 128: break
        out.append(signed(r))
    return out

def tensor(b):
    dims, kind, raw, name, floats, ints = [], 1, None, "", [], []
    for n, v in fields(b):
        if n == 1: dims += packed(v) if isinstance(v, bytes) else [v]
        elif n == 2: kind = v
        elif n == 4: floats += list(np.frombuffer(v, "<f4"))
        elif n == 7: ints += packed(v) if isinstance(v, bytes) else [signed(v)]
        elif n == 8: name = v.decode()
        elif n == 9: raw = v
    t = {1: "<f4", 6: "<i4", 7: "<i8", 10: "<f2", 11: "<f8", 9: "?"}[kind]
    a = np.frombuffer(raw, t) if raw is not None else np.array(floats or ints, t)
    return name, a.reshape(dims)

def attribute(b):
    name, v = "", None; ints = []; floats = []
    for n, x in fields(b):
        if n == 1: name = x.decode()
        elif n == 2: v = struct.unpack("<f", x)[0]
        elif n == 3: v = signed(x)
        elif n == 4: v = x.decode("latin1")
        elif n == 5: v = tensor(x)[1]
        elif n == 7: floats += list(np.frombuffer(x, "<f4"))
        elif n == 8: ints += packed(x) if isinstance(x, bytes) else [signed(x)]
    return name, ints or floats or v

def load(path):
    """Nodes in order, the numbers they use, and the names of what comes in and out."""
    with open(path, "rb") as f: graph = next(v for n, v in fields(f.read()) if n == 7)
    nodes, weights, ins, outs = [], {}, [], []
    for n, v in fields(graph):
        if n == 1:
            node = {"in": [], "out": [], "op": "", "at": {}}
            for k, x in fields(v):
                if k == 1: node["in"].append(x.decode())
                elif k == 2: node["out"].append(x.decode())
                elif k == 4: node["op"] = x.decode()
                elif k == 5: a, val = attribute(x); node["at"][a] = val
            nodes.append(node)
        elif n == 5: name, a = tensor(v); weights[name] = a
        elif n in (11, 12): (ins if n == 11 else outs).append(next(x.decode() for k, x in fields(v) if k == 1))
    for x in nodes:
        if x["op"] == "Constant": weights[x["out"][0]] = np.asarray(x["at"]["value"])
    return [x for x in nodes if x["op"] != "Constant"], weights, [i for i in ins if i not in weights], outs
