"""Afina el lector de texto propio de ArsNova con tus renglones escritos a mano.

uso: python entrenar_texto.py carpeta1 [carpeta2 …] --base handwriting_text --out texto
     (lee base.abnn + base.json y escribe texto.abnn + texto.json)

Cada carpeta es un ArsNova-grupos.zip descomprimido (grupos/texto.jsonl: cada renglón con lo que dice).
Si tus renglones traen letras que el modelo no conoce (ñ, á, í, ó, ú, ü, ¿, ¡…), se le añaden: cada letra nueva
arranca de la más parecida (ñ desde n, á desde a…) y aprende con tus muestras. Solo usa tus muestras.
"""
import argparse, json, math, random, sys, unicodedata
from pathlib import Path
import numpy as np
import torch
sys.path.insert(0, str(Path(__file__).parent))
import abnn_torch as A

ap = argparse.ArgumentParser()
ap.add_argument("carpetas", nargs="+", type=Path)
ap.add_argument("--base", type=Path, required=True, help="ruta sin extensión: base.abnn y base.json")
ap.add_argument("--out", type=Path, required=True, help="ruta sin extensión de salida")
ap.add_argument("--epochs", type=int, default=10)
ap.add_argument("--lr", type=float, default=1e-4)
ap.add_argument("--seed", type=int, default=0)
a = ap.parse_args()
random.seed(a.seed); np.random.seed(a.seed); torch.manual_seed(a.seed)

m = A.leer(str(a.base) + ".abnn"); meta = json.load(open(str(a.base) + ".json"))
muestras = []
for d in a.carpetas:
    for f in d.rglob("texto.jsonl"):
        for line in f.read_text().splitlines():
            if line.strip():
                s = json.loads(line); xy = np.asarray(s["xy"], np.float32).reshape(-1, 2); st = s["starts"] + [len(xy)]
                txt = s["label"].strip()
                if txt: muestras.append(([xy[st[k]:st[k + 1]] for k in range(len(st) - 1) if st[k + 1] - st[k] >= 1], txt))
print(f"{len(muestras)} renglones")
assert len(muestras) >= 5, "muy pocas muestras"

# ---- letras nuevas ----
chars = list(meta["chars"])
nuevas = sorted({c for _, t in muestras for c in t if c not in chars})
gemm = [n for n in m["nodes"] if n[0] == "GEMM"][-1]; W_id, B_id, logits_id = gemm[1][1], gemm[1][2], gemm[2][0]
inits = dict(m["inits"])
if nuevas:
    W, B = inits[W_id], inits[B_id]; C = W.shape[1]
    def pariente(c):
        base = unicodedata.normalize("NFD", c)[0]
        for k in (base, base.lower(), base.upper(), {"¿": "?", "¡": "!"}.get(c, "")):
            if k in chars: return chars.index(k) + 1
        return None
    cols, bias = [], []
    for c in nuevas:
        p = pariente(c); cols.append(W[:, p] if p else W[:, 1:].mean(1)); bias.append(B[p] - 1.0 if p else B[1:].mean() - 2.0)
    inits[W_id] = np.concatenate([W, np.stack(cols, 1)], 1).astype(np.float32); inits[B_id] = np.concatenate([B, bias]).astype(np.float32)
    for i, v in inits.items():  # formas que llevan el número de clases (p. ej. [1, -1, 128])
        if v.dtype == np.int64 and v.ndim == 1 and len(v) >= 2 and v[-1] == C: inits[i] = np.concatenate([v[:-1], [C + len(nuevas)]]).astype(np.int64)
    chars += nuevas
    print("letras nuevas:", "".join(nuevas))
m2 = dict(m); m2["inits"] = inits
idx = {c: i + 1 for i, c in enumerate(chars)}

dev = "cuda" if torch.cuda.is_available() else "cpu"
net = A.Red(m2).to(dev)
for k in list(net.c): net.c[k] = net.c[k].to(dev)


def deformar(strokes, rng):
    pts = np.concatenate(strokes); c = pts.mean(0); ang = rng.uniform(-0.05, 0.05); sh = rng.uniform(-0.2, 0.2)
    M = np.array([[math.cos(ang), -math.sin(ang)], [math.sin(ang), math.cos(ang)]]) @ np.array([[1, sh], [0, 1]]) @ np.diag([rng.uniform(0.85, 1.15), rng.uniform(0.9, 1.1)])
    return [((s - c) @ M.T + c).astype(np.float32) for s in strokes]


def leer(strokes):
    with torch.no_grad():
        lg = net(A.texto_entrada(strokes, meta).to(dev), hasta=logits_id)
    s, prev = "", 0
    for t in lg.argmax(-1).reshape(-1).tolist():
        if t and t != prev and t - 1 < len(chars): s += chars[t - 1]
        prev = t
    return s.strip()


def cer(par):
    import difflib
    e = n = 0
    for st, t in par:
        p = leer(st); n += len(t)
        e += max(len(t), len(p)) - sum(b.size for b in difflib.SequenceMatcher(None, p, t).get_matching_blocks())
    return e / max(n, 1)


random.shuffle(muestras); nv = max(1, len(muestras) // 8); val, tr = muestras[:nv], muestras[nv:]
net.eval(); print(f"errores por letra antes: {cer(val) * 100:.1f}%  (validación, {nv} renglones)")
opt = torch.optim.AdamW(net.parameters(), lr=a.lr, weight_decay=1e-4); ctc = torch.nn.CTCLoss(blank=0, zero_infinity=True)
rng = np.random.default_rng(a.seed); mejor, estado = 9.9, None
for ep in range(a.epochs):
    net.train(); random.shuffle(tr); tot = 0.0
    for k, (st, t) in enumerate(tr):
        x = A.texto_entrada(deformar(st, rng) if k % 2 else st, meta).to(dev)
        lg = net(x, hasta=logits_id).reshape(-1, len(chars) + 1)
        y = torch.tensor([idx[c] for c in t if c in idx], device=dev)
        loss = ctc(lg.log_softmax(-1)[:, None], y[None], [lg.shape[0]], [len(y)]) / 8
        loss.backward(); tot += loss.item() * 8
        if (k + 1) % 8 == 0 or k == len(tr) - 1:
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.0); opt.step(); opt.zero_grad()
    net.eval(); e = cer(val)
    print(f"época {ep + 1}/{a.epochs}  pérdida {tot / len(tr):.3f}  errores por letra {e * 100:.1f}%")
    if e <= mejor: mejor, estado = e, net.pesos()
A.escribir(m2, estado, str(a.out) + ".abnn")
json.dump({**meta, "version": "arsnova-" + meta.get("version", ""), "chars": chars}, open(str(a.out) + ".json", "w"), ensure_ascii=False)
print(f"guardado {a.out}.abnn + .json  (errores por letra {mejor * 100:.1f}%)")
