# Entrenar ArsNova con tu letra (resumen)

Todo está en la pestaña **Entrenar** de la pantalla principal:

1. **Junta muestras** en cada tarjeta (fórmulas, texto, figuras; las del decisor salen de «Convertir página › Revisar»).
   La barra dice cuándo ya vale la pena entrenar.
2. **Exportar muestras** → `ArsNova-entrenamiento.zip`. **Abrir Colab** → `Entorno de ejecución › Ejecutar todo` → sube el zip.
   (Cuaderno: `tools/entrenar/entrenar_todo.ipynb`, que llama a `entrenar_todo.py`.)
3. **Cargar modelos** → elige `ArsNova-modelos.zip`. «Volver a los originales» lo deshace.

Detalles de cada modelo: `docs/entrenar-formulas.md`.

## Informe de modelos (para revisar y comparar)

Cada entrenamiento deja un `informe.json` dentro de `ArsNova-modelos.zip`: fecha, commit de la app, muestras por modelo, precisión o errores por letra antes y después, y la huella (tamaño y sha256) de cada archivo. La app lo guarda al cargar los modelos; en **Entrenar › paso 3 › Informe** se comparte como texto.

Para que el repo no quede desactualizado hay una celda opcional al final del cuaderno de Colab: con un token de GitHub en los secretos de Colab (`GITHUB_TOKEN`), sube `modelos/informe.json` al repo y el zip como archivo adjunto de la versión «modelos» (los pesos no van dentro del código, así el historial no engorda). Sin token no pasa nada: solo se descargan los modelos.
