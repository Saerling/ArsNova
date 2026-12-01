"""Modelos ABNN (los de AbelNotes y ArsNova) como redes de PyTorch entrenables, y de vuelta a ABNN.

Cada operación replica la de packages/circuit_engine/src/abnn.c (y ink/Abnn.kt); los pesos del archivo pasan a ser
parámetros. Sirve para afinar el lector de texto (y cualquier otro ABNN) con tus muestras y exportarlo igual.
"""
import json, math, struct
import numpy as np
import torch

OPS = "CONV ADD SUB MUL DIV ERF RELU SIGMOID CLIP SOFTMAX LAYERNORM REDUCEMEAN GEMM MATMUL TRANSPOSE RESHAPE SLICE SQUEEZE UNSQUEEZE CONCAT GATHER SHAPE MAXPOOL AVGPOOL IDENTITY POW SQRT HARDSIGMOID".split()
ATT = "AXIS AXES PERM KERNEL STRIDES PADS GROUP EPS ALPHA BETA TRANS_A TRANS_B KEEPDIMS MIN MAX DILATIONS CEIL COUNT_PAD".split()


def leer(path):
    b = open(path, "rb").read(); o = 4

    def rd(f):
        nonlocal o; v = struct.unpack_from("<" + f, b, o); o += struct.calcsize("<" + f); return v
    ver, nv, ni, nn = rd("4I")
    if ver >= 2:
        k, = rd("I"); ins = list(rd(f"{k}i")); out, = rd("i")
    else:
        i0, out = rd("2i"); ins = [i0]
    head_end = o; inits = {}; orden = []
    for _ in range(ni):
        i, = rd("i"); dt, nd = rd("2B"); dims = rd(f"{nd}q") if nd else (); cnt = int(np.prod(dims)) if nd else 1
        a = np.frombuffer(b, np.float32 if dt == 0 else np.int64, cnt, o).reshape(dims).copy(); o += a.nbytes; inits[i] = a; orden.append(i)
    nodes_start = o; nodes = []
    for _ in range(nn):
        op, k = rd("2B"); ii = list(rd(f"{k}i")); no, = rd("B"); oo = list(rd(f"{no}i")); na, = rd("B"); at = {}
        for _ in range(na):
            key, t = rd("2B")
            if t == 0: v, = rd("q")
            elif t == 1: c, = rd("B"); v = list(rd(f"{c}q"))
            else: v, = rd("f")
            at[ATT[key]] = v
        nodes.append((OPS[op], ii, oo, at))
    return dict(ver=ver, nv=nv, ins=ins, out=out, inits=inits, orden=orden, nodes=nodes, raw=b, head=b[:head_end], nodes_bytes=b[nodes_start:])


def escribir(m, inits, path):
    """Mismo grafo, pesos nuevos (pueden cambiar de tamaño, p. ej. más letras)."""
    buf = bytearray(m["head"])
    struct.pack_into("<I", buf, 12, len(m["orden"]))
    for i in m["orden"]:
        a = inits[i]
        buf += struct.pack("<iBB", i, 1 if a.dtype == np.int64 else 0, a.ndim) + (struct.pack(f"<{a.ndim}q", *a.shape) if a.ndim else b"")
        buf += a.astype("<i8" if a.dtype == np.int64 else "<f4").tobytes()
    buf += m["nodes_bytes"]
    open(path, "wb").write(bytes(buf))


class Red(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m; self.p = torch.nn.ParameterDict(); self.c = {}
        for i, a in m["inits"].items():
            if a.dtype == np.float32 and a.size > 1: self.p[str(i)] = torch.nn.Parameter(torch.from_numpy(a.copy()))
            else: self.c[i] = torch.from_numpy(a.copy())

    def val(self, v, i):
        if i < 0: return None
        if str(i) in self.p: return self.p[str(i)]
        if i in self.c: return self.c[i]
        return v[i]

    def pesos(self):
        out = {}
        for i in self.m["inits"]:
            t = self.p[str(i)] if str(i) in self.p else self.c[i]
            out[i] = t.detach().cpu().numpy().astype(np.float32 if t.dtype.is_floating_point else np.int64)
        return out

    def forward(self, *xs, hasta=None):
        F = torch.nn.functional; v = {}
        for k, i in enumerate(self.m["ins"]): v[i] = xs[k]
        for op, ii, oo, a in self.m["nodes"]:
            g = [self.val(v, i) for i in ii]; x = g[0]
            if op == "CONV":
                pt, pl, pb, pr = a.get("PADS", [0, 0, 0, 0])
                y = F.conv2d(F.pad(x, (pl, pr, pt, pb)), g[1], g[2] if len(g) > 2 else None, stride=a.get("STRIDES", [1, 1]), dilation=a.get("DILATIONS", [1, 1]), groups=a.get("GROUP", 1))
            elif op in ("ADD", "SUB", "MUL", "DIV", "POW"):
                z = g[1]
                if x.dtype == torch.int64 and z.dtype == torch.int64:
                    y = {"ADD": x + z, "SUB": x - z, "MUL": x * z, "DIV": torch.div(x, z, rounding_mode="trunc")}[op]
                else:
                    x = x.float(); z = z.float(); y = {"ADD": x + z, "SUB": x - z, "MUL": x * z, "DIV": x / z, "POW": torch.pow(x, z)}[op]
            elif op == "ERF": y = torch.erf(x)
            elif op == "RELU": y = torch.relu(x)
            elif op == "SIGMOID": y = torch.sigmoid(x)
            elif op == "SQRT": y = torch.sqrt(x)
            elif op == "HARDSIGMOID": y = torch.clamp(a.get("ALPHA", 0.2) * x + a.get("BETA", 0.5), 0, 1)
            elif op == "CLIP":
                lo = g[1].item() if len(g) > 1 and g[1] is not None else a.get("MIN", -math.inf); hi = g[2].item() if len(g) > 2 and g[2] is not None else a.get("MAX", math.inf)
                y = torch.clamp(x, lo, hi)
            elif op == "SOFTMAX": y = torch.softmax(x, a.get("AXIS", -1))
            elif op == "LAYERNORM":
                ax = a.get("AXIS", -1); ax = ax + x.dim() if ax < 0 else ax
                y = F.layer_norm(x, x.shape[ax:], g[1] if len(g) > 1 else None, g[2] if len(g) > 2 else None, a.get("EPS", 1e-5))
            elif op == "REDUCEMEAN":
                axes = a.get("AXES") or (g[1].tolist() if len(g) > 1 and g[1] is not None else list(range(x.dim())))
                y = x.mean(dim=axes, keepdim=bool(a.get("KEEPDIMS", 1)))
            elif op == "GEMM":
                A = x.t() if a.get("TRANS_A", 0) else x; B = g[1].t() if a.get("TRANS_B", 0) else g[1]
                y = a.get("ALPHA", 1.0) * (A @ B) + (a.get("BETA", 1.0) * g[2] if len(g) > 2 else 0)
            elif op == "MATMUL": y = torch.matmul(x, g[1])
            elif op == "TRANSPOSE": y = x.permute(*(a.get("PERM") or list(range(x.dim()))[::-1]))
            elif op == "RESHAPE":
                d = [int(s) for s in g[1].tolist()]; d = [x.shape[k] if s == 0 else s for k, s in enumerate(d)]; y = x.reshape(d)
            elif op == "SLICE":
                st = g[1].tolist(); en = g[2].tolist(); axs = g[3].tolist() if len(g) > 3 and g[3] is not None else list(range(len(st)))
                sp = g[4].tolist() if len(g) > 4 and g[4] is not None else [1] * len(st); y = x
                for s, e, ax, p in zip(st, en, axs, sp):
                    D = x.shape[ax]; s = s + D if s < 0 else s; e = e + D if e < 0 else e
                    s = max(0, min(s, D)); e = max(0, min(e, D)); y = y.narrow(ax, s, max(0, e - s))[(slice(None),) * ax + (slice(None, None, p),)]
            elif op in ("SQUEEZE", "UNSQUEEZE"):
                axes = a.get("AXES") or (g[1].tolist() if len(g) > 1 and g[1] is not None else [])
                if op == "SQUEEZE":
                    y = x.squeeze() if not axes else x
                    for ax in sorted([ax + x.dim() if ax < 0 else ax for ax in axes], reverse=True): y = y.squeeze(ax)
                else:
                    y = x; nd = x.dim() + len(axes)
                    for ax in sorted([ax + nd if ax < 0 else ax for ax in axes]): y = y.unsqueeze(ax)
            elif op == "CONCAT": y = torch.cat([t.to(x.device) for t in g], a.get("AXIS", 0))
            elif op == "GATHER": y = torch.index_select(x, a.get("AXIS", 0), g[1].reshape(-1).to(x.device)).reshape(list(x.shape[:a.get("AXIS", 0)]) + list(g[1].shape) + list(x.shape[a.get("AXIS", 0) + 1:]))
            elif op == "SHAPE": y = torch.tensor(list(x.shape), dtype=torch.int64, device=x.device)
            elif op == "MAXPOOL":
                pt, pl, pb, pr = a.get("PADS", [0, 0, 0, 0]); k = a["KERNEL"]
                y = F.max_pool2d(F.pad(x, (pl, pr, pt, pb), value=-math.inf), k, a.get("STRIDES", k), ceil_mode=bool(a.get("CEIL", 0)))
            elif op == "AVGPOOL":
                pt, pl, pb, pr = a.get("PADS", [0, 0, 0, 0]); k = a["KERNEL"]
                y = F.avg_pool2d(x, k, a.get("STRIDES", k), padding=0 if not any((pt, pl, pb, pr)) else (pt, pl), ceil_mode=bool(a.get("CEIL", 0)), count_include_pad=bool(a.get("COUNT_PAD", 0)))
            elif op == "IDENTITY": y = x
            else: raise ValueError(op)
            v[oo[0]] = y
            if hasta is not None and oo[0] == hasta: return y
        return v[self.m["out"]]


# ---------------- lector de texto ----------------
def cov(p, starts, lw, W, H):
    """Igual que TextInk.cov / abnn_raster_cov: cobertura 0..1 de los trazos (ya en píxeles)."""
    out = np.zeros((H, W), np.float32); r = np.float32(lw) * np.float32(0.5)
    ys, xs = np.mgrid[0:H, 0:W].astype(np.float32); xs += 0.5; ys += 0.5
    ends = list(starts[1:]) + [len(p)]
    for a, b in zip(starts, ends):
        for i in range(a, b):
            ax, ay = p[i]; bx, by = (p[i + 1] if i + 1 < b else p[i])
            x0 = max(int(math.floor(min(ax, bx) - r - 1)), 0); x1 = min(int(math.ceil(max(ax, bx) + r + 1)), W - 1)
            y0 = max(int(math.floor(min(ay, by) - r - 1)), 0); y1 = min(int(math.ceil(max(ay, by) + r + 1)), H - 1)
            if x0 > x1 or y0 > y1: continue
            dx, dy = bx - ax, by - ay; l2 = dx * dx + dy * dy
            px = xs[y0:y1 + 1, x0:x1 + 1] - ax; py = ys[y0:y1 + 1, x0:x1 + 1] - ay
            t = np.clip((px * dx + py * dy) / l2, 0, 1) if l2 > 0 else np.zeros_like(px)
            c = np.clip(r + np.float32(0.5) - np.sqrt((px - t * dx) ** 2 + (py - t * dy) ** 2), 0, 1)
            blk = out[y0:y1 + 1, x0:x1 + 1]; np.maximum(blk, c, out=blk)
    return out


def texto_entrada(strokes, meta):
    """strokes: lista de arrays (n, 2) en coordenadas de la página. Devuelve la imagen [1, 3, alto, ancho]."""
    pts = np.concatenate(strokes).astype(np.float32); x0, y0 = pts.min(0); x1, y1 = pts.max(0)
    h = meta["height"]; pad = meta["pad"]; sc = np.float32(h / (y1 - y0 + 2 * pad))
    w = int(math.floor((x1 - x0 + 2 * pad) * sc)) + 8; w = max(32, min((w + 31) // 32 * 32, 2048))
    p = ((pts - [x0, y0] + pad) * sc).astype(np.float32); starts = np.cumsum([0] + [len(s) for s in strokes[:-1]])
    lw = max(1.0, float(math.floor(meta["line_width"] * sc / 2 + 0.5)))
    c = cov(p, starts, lw, w, h); img = np.repeat((1 - 2 * c)[None], 3, 0)
    return torch.from_numpy(img[None].copy())
