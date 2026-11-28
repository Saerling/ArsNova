"""Entrena de una vez todo lo que tenga muestras y deja ArsNova-modelos.zip para cargarlo en la app.

uso: python entrenar_todo.py LOTE [LOTE …] --abel abelnotes --app arsnova --out ArsNova-modelos.zip [--previos carpeta] [--rapido]

  LOTE      carpeta con un ArsNova-entrenamiento.zip descomprimido (arsnova/ = fórmulas, grupos/ = texto, decisor, figuras)
  --previos carpeta con tus modelos anteriores (de un ArsNova-modelos.zip): se sigue desde ellos en vez de desde los de serie
  --rapido  pocas épocas (para probar que todo funciona)
"""
import argparse, datetime, hashlib, json, re, shutil, subprocess, sys, zipfile
from pathlib import Path

ap = argparse.ArgumentParser()
ap.add_argument("lotes", nargs="+", type=Path)
ap.add_argument("--abel", type=Path, required=True, help="clon de github.com/abelnotes/abelnotes")
ap.add_argument("--app", type=Path, required=True, help="clon de github.com/Saerling/ArsNova")
ap.add_argument("--out", type=Path, default=Path("ArsNova-modelos.zip"))
ap.add_argument("--previos", type=Path)
ap.add_argument("--trabajo", type=Path, default=Path("trabajo"))
ap.add_argument("--rapido", action="store_true")
a = ap.parse_args()
T = a.app / "tools" / "entrenar"; ASSETS = a.app / "app" / "src" / "main" / "assets" / "models"; SRC = a.abel / "ml" / "src"
W = a.trabajo.resolve(); W.mkdir(parents=True, exist_ok=True); salida = W / "modelos"; salida.mkdir(exist_ok=True)
py = sys.executable


SALIDA = []   # últimas líneas de lo que imprimió el último paso: de ahí salen las métricas del informe


def run(*cmd, cwd=None):
    print("$", " ".join(str(c) for c in cmd), flush=True)
    global SALIDA; SALIDA = []
    p = subprocess.Popen([str(c) for c in cmd], cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
    for l in p.stdout:
        print(l, end="", flush=True); SALIDA.append(l.rstrip())
    if p.wait(): raise subprocess.CalledProcessError(p.returncode, cmd)


def metricas():
    """Líneas con números de validación del último paso (precisión, errores por letra, pérdida)."""
    k = [l.strip() for l in SALIDA if re.search(r"precisi|errores por letra|val(id)?|loss|p[eé]rdida|cer", l, re.I) and re.search(r"\d", l)]
    return k[:2] + k[-4:] if len(k) > 6 else k


INFORME = {"fecha": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"), "modelos": {}, "sin_entrenar": []}


def previo(nombre):
    p = a.previos / nombre if a.previos else None
    return p if p and p.exists() else None


def contar(glob, lineas=True):
    return sum(len([l for l in f.read_text().splitlines() if l.strip()]) for d in a.lotes for f in d.rglob(glob))


hecho, saltado = [], []

# ---- fórmulas ----
nf = contar("arsnova/labels.tsv")
if nf >= (5 if a.rapido else 30):
    base = previo("math_ink.ablm") or ASSETS / "math_ink.ablm"
    run(py, T / "ablm_a_pt.py", base, "--src", SRC, "--out", W / "base.pt", "--cache", W / "cache")
    run(py, T / "base_vacia.py", W / "cache")
    lotes = [str(f.parent) for d in a.lotes for f in d.rglob("arsnova/labels.tsv")]
    run(py, SRC / "build_user_cache.py", *lotes, "--cache", W / "cache", "--dest", W / "cache_ft", "--repeat", 6, "--mathwriting", 0,
        "--base-split", W / "cache" / "base", "--val-frac", 0.1)
    shutil.copy(W / "cache" / "vocab.json", W / "cache_ft" / "vocab.json")
    run(py, SRC / "train.py", "--cache", W / "cache_ft", "--train-split", "user_mix", "--valid-split", "user_val", "--init-from", W / "base.pt",
        "--epochs", 1 if a.rapido else 6, "--lr", "5e-5", "--warmup", 5 if a.rapido else 100, "--batch-size", 8 if a.rapido else 32, "--accum", 1,
        "--workers", 0 if a.rapido else 2, "--out", W / "formulas")
    # export_dart escribe weights.bin y luego se queja de los vectores de prueba (no hay): ese aviso no importa
    subprocess.run(stderr=subprocess.DEVNULL, args=[py, str(SRC / "export_dart.py"), "--checkpoint", str(W / "formulas" / "best.pt"), "--cache", str(W / "cache_ft"), "--out", str(W / "dart"), "--vectors", "0"])
    shutil.copy(W / "dart" / "weights.bin", salida / "math_ink.ablm"); hecho.append(f"fórmulas ({nf} muestras)")
    INFORME["modelos"]["formulas"] = {"muestras": nf, "metricas": metricas()}
else:
    saltado.append(f"fórmulas ({nf} muestras, hacen falta 30)")

# ---- decisor y figuras ----
grupos = [str(d) for d in a.lotes]
for tarea, minimo, base in (("decisor", 30, previo("decisor.abnn") or ASSETS / "region_router.abnn"), ("figuras", 55, ASSETS / "region_router.abnn")):
    n = contar(f"{tarea}.jsonl")
    if n >= (10 if a.rapido else minimo):
        run(py, T / "entrenar_grupos.py", tarea, *grupos, "--base", base, "--out", salida / f"{tarea}.abnn", *(["--epochs", 2, "--aug", 1] if a.rapido else []))
        hecho.append(f"{tarea} ({n} muestras)"); INFORME["modelos"][tarea] = {"muestras": n, "metricas": metricas()}
    else:
        saltado.append(f"{tarea} ({n} muestras, hacen falta {minimo})")

# ---- texto ----
nt = contar("texto.jsonl")
if nt >= (5 if a.rapido else 10):
    prev = previo("texto.abnn")
    base = (a.previos / "texto") if prev and previo("texto.json") else ASSETS / "handwriting_text"
    run(py, T / "entrenar_texto.py", *grupos, "--base", base, "--out", salida / "texto", *(["--epochs", 1] if a.rapido else []))
    hecho.append(f"texto ({nt} renglones)"); INFORME["modelos"]["texto"] = {"muestras": nt, "metricas": metricas()}
else:
    saltado.append(f"texto ({nt} renglones, hacen falta 10)")

# informe.json: qué se entrenó, con cuántas muestras, cómo salió y la huella de cada archivo. Va dentro del zip, la app lo guarda
# y se puede compartir o subir al repo para comparar un modelo con el anterior sin tener que mirar la tablet.
def huella(f): return {"bytes": f.stat().st_size, "sha256": hashlib.sha256(f.read_bytes()).hexdigest()[:16]}
INFORME["archivos"] = {f.name: huella(f) for f in sorted(salida.iterdir())}
INFORME["sin_entrenar"] = saltado
try: INFORME["app"] = subprocess.run(["git", "-C", str(a.app), "rev-parse", "--short", "HEAD"], capture_output=True, text=True).stdout.strip()
except Exception: pass
(salida / "informe.json").write_text(json.dumps(INFORME, ensure_ascii=False, indent=1))
with zipfile.ZipFile(a.out, "w") as z:
    for f in salida.iterdir(): z.write(f, f.name)
print("\n================================")
print("Entrenados:", ", ".join(hecho) or "ninguno")
if saltado: print("Sin entrenar (faltan muestras):", ", ".join(saltado))
print(f"Archivo para la app: {a.out}  → en ArsNova: Entrenar › Cargar modelos")
