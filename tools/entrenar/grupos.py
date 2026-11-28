"""Clasificadores de grupos de trazos de ArsNova (el decisor texto/fórmula/dibujo y el de figuras).

Misma entrada y misma red que el decisor de AbelNotes (packages/circuit_engine/src/region_router.c, AGPL-3.0):
24 rasgos de los trazos + vista de 64x64 del grupo + franja de 32x192 a tamaño de letra. Aquí están:
  - inputs(): las tres entradas, idénticas a ink/Router.kt (comprobado con los datos de prueba de AbelNotes),
  - Net: la red en PyTorch, con cualquier número de clases,
  - load_abnn() / save_abnn(): leer el modelo de la app y escribir uno nuevo en el mismo formato ABNN v2.
"""
import json, math, struct
import numpy as np

NF, GH, GW, LH, LW, U_PX = 24, 64, 64, 32, 192, 10.0


def _median(v):
    return float(np.median(np.asarray(v, dtype=np.float64)))


def _medianf(v):
    a = np.sort(np.asarray(v, dtype=np.float32)); n = len(a)
    return float(a[n // 2]) if n % 2 else float(np.float32((a[n // 2 - 1] + a[n // 2]) / np.float32(2)))


def _view(xy, starts, sc, ox, oy, lw, H, W):
    p = xy.astype(np.float32).copy()
    p[:, 0] = p[:, 0] * np.float32(sc) + np.float32(ox); p[:, 1] = p[:, 1] * np.float32(sc) + np.float32(oy)
    cov = np.zeros((H, W), np.float32); r = np.float32(lw) * np.float32(0.5)
    ys, xs = np.mgrid[0:H, 0:W].astype(np.float32); xs += 0.5; ys += 0.5
    ends = list(starts[1:]) + [len(p)]
    for a, b in zip(starts, ends):
        for i in range(a, b):
            ax, ay = p[i]; bx, by = (p[i + 1] if i + 1 < b else p[i])
            x0 = max(int(math.floor(min(ax, bx) - r - 1)), 0); x1 = min(int(math.ceil(max(ax, bx) + r + 1)), W - 1)
            y0 = max(int(math.floor(min(ay, by) - r - 1)), 0); y1 = min(int(math.ceil(max(ay, by) + r + 1)), H - 1)
            if x0 > x1 or y0 > y1:
                continue
            dx, dy = bx - ax, by - ay; l2 = dx * dx + dy * dy
            px = xs[y0:y1 + 1, x0:x1 + 1] - ax; py = ys[y0:y1 + 1, x0:x1 + 1] - ay
            t = np.clip((px * dx + py * dy) / l2, 0, 1) if l2 > 0 else np.zeros_like(px)
            ex = px - t * dx; ey = py - t * dy
            c = np.clip(r + np.float32(0.5) - np.sqrt(ex * ex + ey * ey), 0, 1)
            blk = cov[y0:y1 + 1, x0:x1 + 1]; np.maximum(blk, c, out=blk)
    return cov


def inputs(xy, starts):
    """xy: (n_puntos, 2); starts: inicio de cada trazo. Devuelve (feats[24], glob[64,64], local[32,192]) o None."""
    xy = np.asarray(xy, np.float32).reshape(-1, 2); starts = [int(s) for s in starts]; n = len(starts); np_ = len(xy)
    if n == 0 or np_ == 0:
        return None
    ends = starts[1:] + [np_]
    bx = []
    for a, b in zip(starts, ends):
        if b <= a:
            return None
        s = xy[a:b]; bx.append((s[:, 0].min(), s[:, 1].min(), s[:, 0].max(), s[:, 1].max()))
    bx = np.asarray(bx, np.float32)
    ax0, ay0, ax1, ay1 = bx[:, 0].min(), bx[:, 1].min(), bx[:, 2].max(), bx[:, 3].max()
    ext = np.where(bx[:, 3] - bx[:, 1] > bx[:, 2] - bx[:, 0], bx[:, 3] - bx[:, 1], bx[:, 2] - bx[:, 0])
    md = _medianf(ext); thr = np.float32(0.25) * np.float32(md if md > 1e-3 else 1e-3)
    big = [bx[i, 3] - bx[i, 1] for i in range(n) if ext[i] >= thr]
    u = float(_medianf(big) if big else _medianf(ext)); u = u if u > 1e-2 else 1e-2
    w = max(float(ax1 - ax0), 1e-3); h = max(float(ay1 - ay0), 1e-3)
    sl = hb = vb = dg = turn = ncl = ndot = nsm = 0.0; nhb = 0
    L = np.zeros(n); lhs = np.zeros(n); cy = np.zeros(n)
    for s, (a, b) in enumerate(zip(starts, ends)):
        ln = tr = pang = pseg = 0.0
        for i in range(a, b - 1):
            dx = np.float32(xy[i + 1, 0] - xy[i, 0]); dy = np.float32(xy[i + 1, 1] - xy[i, 1])
            sg = float(np.float32(math.hypot(dx, dy))); ang = float(np.float32(math.atan2(dy, dx)))
            if i > a and sg > 1e-4 and pseg > 1e-4:
                da = ang - pang; tr += abs(math.atan2(math.sin(da), math.cos(da)))
            ln += sg; pang = ang; pseg = sg
        ex = xy[b - 1, 0] - xy[a, 0]; ey = xy[b - 1, 1] - xy[a, 1]; e2e = float(np.float32(math.hypot(ex, ey)))
        sw = float(bx[s, 2] - bx[s, 0]); sh = float(bx[s, 3] - bx[s, 1])
        L[s] = ln; straight = ln > 2 * u and e2e > 0.95 * ln
        if straight: sl += ln
        if straight and sh < 0.25 * sw: hb += ln
        if straight and sw < 0.25 * sh: vb += ln
        if straight and sh >= 0.25 * sw and sw >= 0.25 * sh: dg += ln
        if straight and sh < 0.25 * sw and sw > 1.5 * u: nhb += 1
        if ln > 1.5 * u and e2e < 0.15 * ln: ncl += 1
        mx = max(sw, sh)
        if mx < 0.3 * u: ndot += 1
        if mx < 0.6 * u: nsm += 1
        turn += tr; lhs[s] = math.log(sh if sh > 1e-3 else 1e-3); cy[s] = float(np.float32((bx[s, 3] + bx[s, 1]) / np.float32(2)))
    tot = max(L.sum(), 1e-3); lmax = L.max(); long4 = L[L > 4 * u].sum()
    lmed = _median(L); band = _median(cy)
    off = float(np.sum(np.abs(cy - band) > 0.6 * u)) / n
    nb = max(int(math.ceil(h / u)), 1); hit = [False] * nb; nrows = 0
    e0 = np.float32(ay0); e1 = np.float32(ay1 + np.float32(1e-3))
    for s in range(n):
        v = np.float32(cy[s])
        if not (e0 <= v <= e1):
            continue
        k = int((v - e0) / (e1 - e0) * nb); k = min(k, nb - 1)
        lo = e0 + (e1 - e0) * np.float32(k / nb); hi = e0 + (e1 - e0) * np.float32((k + 1) / nb)
        if v < lo and k > 0: k -= 1
        elif v >= hi and k < nb - 1: k += 1
        if not hit[k]: nrows += 1
        hit[k] = True
    cys = float(np.sqrt(np.mean((cy - cy.mean()) ** 2))); lsd = float(np.sqrt(np.mean((lhs - lhs.mean()) ** 2)))
    wu = w / u; area = w * h / u / u
    f = [math.log(w / h), math.log(h / u), math.log(w / u), math.log(n), n / wu,
         math.log(max(lmed, 1e-3) / u), math.log(max(lmax, 1e-3) / u), sl / tot, hb / tot, vb / tot,
         long4 / tot, math.log(tot / u / max(area, 1e-3)), math.log1p(nrows), ncl / n, ndot / n, lsd,
         turn / (tot / u), off, nhb / wu, dg / tot, math.log(area), lmax / max(w, h), cys / h, nsm / n]
    feats = np.asarray([v if math.isfinite(v) else 0.0 for v in f], np.float32)
    bw = max(float(ax1) - float(ax0), 1e-3); bh = max(float(ay1) - float(ay0), 1e-3); pad = 2.0
    sc = min((GW - 2 * pad) / bw, (GH - 2 * pad) / bh)
    glob = _view(xy, starts, sc, (GW - bw * sc) / 2 - float(ax0) * sc, (GH - bh * sc) / 2 - float(ay0) * sc, max(1.6 * sc / 2, 1.0), GH, GW)
    s2 = U_PX / u
    local = _view(xy, starts, s2, 4 - float(ax0) * s2, LH / 2.0 - (float(ay0) + float(ay1)) / 2 * s2, max(1.6 * U_PX / 12, 1.0), LH, LW)
    return feats, glob, local


# ---------------- red ----------------
def _torch():
    import torch
    return torch


def make_net(n_classes):
    torch = _torch(); nn = torch.nn

    def branch(chs):
        layers, cin = [], 1
        for c in chs:
            layers += [nn.Conv2d(cin, c, 3, padding=1), nn.ReLU(), nn.MaxPool2d(2)]; cin = c
        return nn.Sequential(*layers)

    class Net(nn.Module):
        def __init__(self):
            super().__init__()
            self.glob = branch([16, 32, 32, 64]); self.local = branch([16, 32, 64, 64])
            self.feats = nn.Linear(NF, 32); self.fc = nn.Linear(160, 64); self.out = nn.Linear(64, n_classes)

        def forward(self, f, g, l):
            g = self.glob(g).mean(dim=(2, 3)); l = self.local(l).mean(dim=(2, 3)); f = torch.relu(self.feats(f))
            return self.out(torch.relu(self.fc(torch.cat([g, l, f], 1))))
    return Net()


# orden de los pesos en el grafo ABNN (el mismo que el decisor de AbelNotes)
_ORDER = ["glob.0", "glob.3", "glob.6", "glob.9", "local.0", "local.3", "local.6", "local.9", "feats", "fc", "out"]
_OPS = dict(CONV=0, RELU=6, REDUCEMEAN=11, GEMM=12, CONCAT=19, MAXPOOL=22)
_A = dict(AXES=1, KERNEL=3, STRIDES=4, PADS=5, GROUP=6, ALPHA=8, BETA=9, TRANS_B=11, KEEPDIMS=12, DILATIONS=15, CEIL=16)


def load_abnn(path, n_classes=None):
    """Lee un .abnn del decisor (o uno exportado por save_abnn) en una Net de PyTorch."""
    torch = _torch()
    b = open(path, "rb").read(); o = 4
    ver, nv, ni, nn_ = struct.unpack_from("<4I", b, o); o += 16
    k = struct.unpack_from("<I", b, o)[0]; o += 4 + 4 * k + 4
    inits = {}
    for _ in range(ni):
        i, = struct.unpack_from("<i", b, o); o += 4; dt, nd = b[o], b[o + 1]; o += 2
        dims = struct.unpack_from(f"<{nd}q", b, o); o += 8 * nd; cnt = int(np.prod(dims)) if nd else 1
        arr = np.frombuffer(b, np.float32 if dt == 0 else np.int64, cnt, o).reshape(dims); o += arr.nbytes; inits[i] = arr
    ws = []  # pesos en orden de aparición en los nodos
    for _ in range(nn_):
        op, nin = b[o], b[o + 1]; o += 2; ii = struct.unpack_from(f"<{nin}i", b, o); o += 4 * nin
        no = b[o]; o += 1 + 4 * no; na = b[o]; o += 1
        for _ in range(na):
            t = b[o + 1]; o += 2
            if t == 0: o += 8
            elif t == 1: c = b[o]; o += 1 + 8 * c
            else: o += 4
        if op in (_OPS["CONV"], _OPS["GEMM"]):
            ws.append((inits[ii[1]], inits[ii[2]]))
    nc = n_classes or ws[-1][0].shape[0]
    net = make_net(nc); sd = {}
    for name, (w, bias) in zip(_ORDER, ws):
        sd[name + ".weight"] = torch.from_numpy(w.copy()); sd[name + ".bias"] = torch.from_numpy(bias.copy())
    if nc != ws[-1][0].shape[0]:  # otras clases: la última capa empieza de cero
        sd.pop("out.weight"); sd.pop("out.bias")
    net.load_state_dict(sd, strict=False)
    return net


def save_abnn(net, path):
    """Escribe la red en ABNN v2 (entradas: rasgos, vista global, franja), legible por ink/Router.kt y por AbelNotes."""
    sd = {k: v.detach().cpu().numpy().astype(np.float32) for k, v in net.state_dict().items()}
    inits = []; nodes = []; nid = [100]

    def val():
        nid[0] += 1; return nid[0]

    def init(a):
        i = val(); inits.append((i, a)); return i
    F, G, L = 0, 1, 2

    def attrs(**kw):
        return kw

    def conv(x, name):
        y = val(); nodes.append((_OPS["CONV"], [x, init(sd[name + ".weight"]), init(sd[name + ".bias"])], [y],
                                 dict(DILATIONS=[1, 1], GROUP=1, KERNEL=[3, 3], PADS=[1, 1, 1, 1], STRIDES=[1, 1]))); return y

    def un(op, x, **a):
        y = val(); nodes.append((_OPS[op], [x], [y], a)); return y

    def gemm(x, name):
        y = val(); nodes.append((_OPS["GEMM"], [x, init(sd[name + ".weight"]), init(sd[name + ".bias"])], [y], dict(ALPHA=1.0, BETA=1.0, TRANS_B=1))); return y
    outs = []
    for src, pre in ((G, "glob"), (L, "local")):
        x = src
        for k in (0, 3, 6, 9):
            x = un("MAXPOOL", un("RELU", conv(x, f"{pre}.{k}")), CEIL=0, DILATIONS=[1, 1], KERNEL=[2, 2], PADS=[0, 0, 0, 0], STRIDES=[2, 2])
        outs.append(un("REDUCEMEAN", x, AXES=[2, 3], KEEPDIMS=0))
    outs.append(un("RELU", gemm(F, "feats")))
    y = val(); nodes.append((_OPS["CONCAT"], outs, [y], dict(AXIS=1)))
    out = gemm(un("RELU", gemm(y, "fc")), "out")
    akey = dict(AXIS=0, **_A)
    buf = bytearray(b"ABNN") + struct.pack("<4I", 2, nid[0] + 1, len(inits), len(nodes))
    buf += struct.pack("<I3ii", 3, F, G, L, out)
    for i, a in inits:
        buf += struct.pack("<iBB", i, 0, a.ndim) + struct.pack(f"<{a.ndim}q", *a.shape) + a.astype("<f4").tobytes()
    for op, ins, outs_, a in nodes:
        buf += struct.pack("<BB", op, len(ins)) + struct.pack(f"<{len(ins)}i", *ins) + struct.pack("<B", len(outs_)) + struct.pack(f"<{len(outs_)}i", *outs_)
        buf += struct.pack("<B", len(a))
        for k, v in a.items():
            if isinstance(v, list): buf += struct.pack("<BBB", akey[k], 1, len(v)) + struct.pack(f"<{len(v)}q", *v)
            elif isinstance(v, float): buf += struct.pack("<BBf", akey[k], 2, v)
            else: buf += struct.pack("<BBq", akey[k], 0, v)
    open(path, "wb").write(bytes(buf))
