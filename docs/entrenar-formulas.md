# Entrenar «A fórmula» con tu letra

El reconocedor de fórmulas (`ink/MathInk.kt`) viene con el modelo de AbelNotes, entrenado con la letra de su autor
(acierta ~56 % de fórmulas con esa letra y ~17 % con letras nuevas). Con unos cientos de muestras tuyas sube mucho.

1. **Junta muestras** en ArsNova:
   - *Ajustes › Escritura › Entrenar el reconocedor de fórmulas*: copia las fórmulas que salen (dictado).
   - Además, cada vez que conviertes tinta con «A fórmula» y **corriges** el resultado, la tinta y la corrección se guardan solas.
2. **Exporta** desde la página de dictado (`ArsNova-muestras.zip`).
3. **Entrena** en Google Colab, gratis con GPU T4:
   [abrir el cuaderno](https://colab.research.google.com/github/Saerling/ArsNova/blob/main/tools/entrenar/entrenar_formulas.ipynb).
   Sube el .zip (y tu `.ablm` anterior si quieres seguir desde él) y ejecuta las celdas.
4. **Carga** el `math_ink.ablm` que se descarga en *Ajustes › Escritura › Modelo de fórmulas*. «Original» vuelve al de serie.

## Qué hay debajo
- `tools/entrenar/ablm_a_pt.py` convierte el `.ablm` de la app en un checkpoint de PyTorch (comprobado: da las mismas
  salidas que el port en Kotlin) y prepara `vocab.json`.
- El entrenamiento usa los guiones de AbelNotes (`ml/src/build_user_cache.py`, `train.py`, `export_dart.py`) con tasa
  baja (5e-5) para afinar sin olvidar lo que ya sabe.
- Solo se aprenden los 228 símbolos del modelo: las muestras con símbolos que no conoce (`\ln`, `\sin`, `\text`…) se saltan.
- Tus muestras y el modelo resultante se quedan contigo; nada se sube a ningún sitio salvo a tu Colab.

# Entrenar el decisor y las figuras

Los dos modelos miran un grupo de trazos y dicen qué es: el **decisor** (texto, fórmula o dibujo, usado por
«Convertir página») y el de **figuras** (línea, flecha, círculo… u «otro»; con él, al dejar el lápiz quieto solo se
endereza lo que de verdad es una figura). Comparten entrada y red (`tools/entrenar/grupos.py`, comprobado igual
que el original de AbelNotes y que `ink/Router.kt`).

1. **Muestras del decisor:** en la vista LaTeX, tras «Convertir página», toca **Revisar**, corrige lo que esté mal y **Guardar**.
2. **Muestras de figuras:** *Ajustes › Escritura › Dibujar figuras* (pide primero las que tienen menos).
3. **Exporta** (*Exportar muestras del decisor y de figuras*) y abre
   [el cuaderno de Colab](https://colab.research.google.com/github/Saerling/ArsNova/blob/main/tools/entrenar/entrenar_grupos.ipynb).
4. **Carga** el `.abnn` en *Ajustes › Escritura › Cargar modelo entrenado* (la app reconoce cuál es por su número de clases).

Para una versión de pago: estos modelos solo aprenden de tus muestras, así que no arrastran licencias no comerciales.

# Lector de texto propio

*Ajustes › Escritura › Lector de texto propio* cambia ML Kit (Google) por un lector que corre con el motor de la
app (`ink/Abnn.kt`, port de `abnn.c` de AbelNotes, comprobado igual que el original en C) sobre el modelo de texto de
AbelNotes (PP-OCR de PaddleOCR, Apache-2.0). De serie lee mejor el inglés; se entrena con tu letra:

1. **Muestras:** *Dictado de texto* (frases con ñ, tildes, ¿¡, unidades) y, al **Revisar** tras «Convertir página»,
   corrige lo que dice cada renglón de texto.
2. **Entrena** en el mismo [cuaderno de Colab](https://colab.research.google.com/github/Saerling/ArsNova/blob/main/tools/entrenar/entrenar_grupos.ipynb)
   (sección 4, `tools/entrenar/entrenar_texto.py`): añade las letras que falten y descarga `texto.zip`.
3. **Carga** el `.zip` en *Cargar modelo entrenado*: queda activado.

# Otros formatos en «Convertir página»

Sin modelos nuevos que entrenar (`ink/Formatos.kt`, con pruebas en `FormatosTest`):
- **Tablas:** una cuadrícula de líneas rectas → `tabular`; lo escrito en cada celda se lee con el decisor, el lector de texto y el de fórmulas.
- **Listas:** renglones que empiezan con guion, viñeta (o un punto pequeño delante) o número → `itemize` / `enumerate`.
- **Química:** fórmulas hechas solo de elementos, subíndices y flechas salen en letra recta (`\mathrm{H_{2}SO_{4}}`).
- **Dibujos → TikZ:** cada trazo se endereza si es figura (línea, flecha, rectángulo, elipse, polígono) o se simplifica a una curva suave. La vista previa dibuja ese TikZ.
