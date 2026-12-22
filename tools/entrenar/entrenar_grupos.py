"""Entrena el decisor (texto / fórmula / dibujo) o el modelo de figuras con tus muestras de ArsNova.

uso:
  python entrenar_grupos.py decisor carpeta1 [carpeta2 …] --base region_router.abnn --out decisor.abnn
  python entrenar_grupos.py figuras carpeta1 [carpeta2 …] --base region_router.abnn --out figuras.abnn

Cada carpeta es un ArsNova-grupos.zip descomprimido (grupos/decisor.jsonl, grupos/figuras.jsonl).
El decisor parte del modelo que ya trae la app y se afina; el de figuras reutiliza lo que el decisor ya sabe ver
(sus capas de visión) y aprende sus clases desde cero. Solo usa tus muestras: sirve para una app de pago.
"""
import argparse, json, math, random, sys
from pathlib import Path
import numpy as np
import torch
sys.path.insert(0, str(Path(__file__).parent))
import grupos as G

CLASES = {
    "decisor": ["text", "formula", "circuit", "drawing"],
    "figuras": ["linea", "flecha", "circulo", "elipse", "rectangulo", "triangulo", "rombo", "pentagono", "hexagono", "estrella", "otro"],
}

ap = argparse.ArgumentParser()
ap.add_argument("tarea", choices=list(CLASES))
ap.add_argument("carpetas", nargs="+", type=Path)
ap.add_argument("--base", type=Path, required=True, help="region_router.abnn (o tu decisor anterior)")
ap.add_argument("--out", type=Path, required=True)
ap.add_argument("--epochs", type=int, default=0, help="0 = según la tarea")
ap.add_argument("--aug", type=int, default=6, help="copias deformadas de cada muestra")
ap.add_argument("--seed", type=int, default=0)
a = ap.parse_args()
random.seed(a.seed); np.random.seed(a.seed); torch.manual_seed(a.seed)
clases = CLASES[a.tarea]; idx = {c: i for i, c in enumerate(clases)}

muestras = []
for d in a.carpetas:
    for f in list(d.rglob(f"{a.tarea}.jsonl")):
        for line in f.read_text().splitlines():
            if not line.strip():
                continue
            m = json.loads(line)
            if m["label"] in idx:
                muestras.append((np.asarray(m["xy"], np.float32).reshape(-1, 2), m["starts"], idx[m["label"]]))
print(f"{len(muestras)} muestras:", {c: sum(1 for *_, y in muestras if y == i) for c, i in idx.items()})
assert len(muestras) >= 10, "muy pocas muestras"


def deformar(xy, rng):
    """Pequeños cambios como los de escribir otra vez: escala, inclinación, giro leve y temblor."""
    c = xy.mean(0); ang = rng.uniform(-0.12, 0.12); sh = rng.uniform(-0.15, 0.15)
    m = np.array([[math.cos(ang), -math.sin(ang)], [math.sin(ang), math.cos(ang)]]) @ np.array([[1, sh], [0, 1]]) @ np.diag(rng.uniform(0.85, 1.15, 2))
    out = (xy - c) @ m.T + c
    return (out + rng.normal(0, 0.004 * (np.ptp(xy, 0).max() + 1), out.shape)).astype(np.float32)


def tensores(lista, aug, rng):
    F, Gl, L, Y = [], [], [], []
    for xy, st, y in lista:
        for k in range(aug + 1):
            r = G.inputs(xy if k == 0 else deformar(xy, rng), st)
            if r is None:
                continue
            F.append(r[0]); Gl.append(r[1]); L.append(r[2]); Y.append(y)
    return (torch.tensor(np.stack(F)), torch.tensor(np.stack(Gl))[:, None], torch.tensor(np.stack(L))[:, None], torch.tensor(Y))


random.shuffle(muestras)
nv = max(1, len(muestras) // 6)
val, tr = muestras[:nv], muestras[nv:]
rng = np.random.default_rng(a.seed)
print("calculando entradas…")
Xtr = tensores(tr, a.aug, rng); Xva = tensores(val, 0, rng)

dev = "cuda" if torch.cuda.is_available() else "cpu"
net = G.load_abnn(a.base, n_classes=len(clases)).to(dev)


def precision(x):
    net.eval()
    with torch.no_grad():
        p = net(*(t.to(dev) for t in x[:3])).argmax(1).cpu()
    return float((p == x[3]).float().mean())


print(f"precisión antes: {precision(Xva) * 100:.1f}% (validación, {nv} muestras)")
epochs = a.epochs or (12 if a.tarea == "decisor" else 30)
lr = 3e-4 if a.tarea == "decisor" else 1e-3
opt = torch.optim.AdamW(net.parameters(), lr=lr, weight_decay=1e-3)
sched = torch.optim.lr_scheduler.OneCycleLR(opt, lr, total_steps=epochs * math.ceil(len(Xtr[3]) / 32))
# clases desparejas: cada una pesa lo mismo; una clase sin muestras pesa 0 (si no, el entrenamiento diverge)
cnt = torch.bincount(Xtr[3], minlength=len(clases)).float(); peso = torch.where(cnt > 0, cnt.sum() / (cnt.clamp(min=1) * (cnt > 0).sum()), torch.zeros_like(cnt)).to(dev)
mejor, estado = -1.0, None
for ep in range(epochs):
    net.train(); perm = torch.randperm(len(Xtr[3]))
    for i in range(0, len(perm), 32):
        b = perm[i:i + 32]
        loss = torch.nn.functional.cross_entropy(net(*(t[b].to(dev) for t in Xtr[:3])), Xtr[3][b].to(dev), weight=peso, label_smoothing=0.05)
        opt.zero_grad(); loss.backward(); opt.step(); sched.step()
    acc = precision(Xva)
    print(f"época {ep + 1}/{epochs}  pérdida {loss.item():.3f}  precisión {acc * 100:.1f}%")
    if acc >= mejor:
        mejor, estado = acc, {k: v.detach().clone() for k, v in net.state_dict().items()}
net.load_state_dict(estado); net.cpu()
G.save_abnn(net, a.out)
print(f"guardado {a.out}  (mejor precisión {mejor * 100:.1f}%)")
