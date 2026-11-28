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
