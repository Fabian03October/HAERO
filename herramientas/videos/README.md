# Videos tutoriales de SICOMED

Videos narrados que muestran cómo se usa cada pantalla. Un navegador hace los pasos solo sobre el SICOMED **local**
con datos de prueba. Se ven un recuadro rojo (como en el manual ilustrado), un cursor y subtítulos, y una voz en
español de México narra.

Lo que se sube a git son **los guiones**: `comun.py` y `videos/*.py`. Los videos (`salida/`), la voz guardada
(`cache/`) y el entorno de Python (`.venv/`) no se suben. Cada quien los genera en su máquina.

## Estado

| # | Video | Guion | Estado |
|---|---|---|---|
| 01 | Ventanilla: Entrega con receta | `videos/ventanilla_entrega.py` | Primera versión, en revisión |

Orden acordado: primero **Farmacia**, en el orden del manual `docs/manuales/Manual ilustrado SICOMED Farmacia -
Despachadores.pdf`. **Almacén y Supervisión todavía no**: van a tener ajustes.

## Cómo generar un video

1. SICOMED local corriendo: frontend en `http://localhost:4200` y backend en 8080. Para grabar, el backend se
   arranca con `INTELISIS_HABILITADO=false`. Si no, cada búsqueda de paciente espera unos 15 s a Intelisis y el
   video se ve congelado. Por eso los videos enseñan "Capturar al paciente sin Intelisis".
2. Una sola vez, la instalación:
   ```
   brew install ffmpeg
   cd herramientas/videos
   python3 -m venv .venv
   .venv/bin/pip install playwright edge-tts
   .venv/bin/playwright install chromium
   ```
3. Generar, por ejemplo, el 01:
   ```
   cd herramientas/videos
   PYTHONPATH=. .venv/bin/python videos/ventanilla_entrega.py
   ```
   El video sale en `salida/01-ventanilla-entrega-con-receta.mp4`.

La sesión no usa contraseña. `comun.py` firma un token con el mismo secreto que el backend local (`JWT_SECRET`, o
`~/.hraeo/jwt-secret`). Solo sirve contra el local.

## Cómo escribir uno nuevo

Copia un guion de `videos/` y cambia los pasos. Los pasos disponibles:

- `v.ir("/farmacia/...")` abre una pantalla.
- `v.decir("texto", en="selector")` narra con subtítulo y, si se da `en`, resalta eso mientras habla.
- `v.clic("selector")` da clic con el cursor visible.
- `v.escribir("selector", "texto", enter=True)` escribe letra por letra.
- `v.pausa(segundos)` espera.

Recomendaciones:

- Antes de grabar, revisa el recorrido con capturas: es más barato que grabar y descubrir el error al final.
- Usa folios nuevos en cada corrida (ver `FOLIO` en el 01) para poder volver a grabar.
- Los selectores van por el texto o el placeholder que ve el usuario. Si cambia el texto de un botón en la
  pantalla, hay que cambiarlo también aquí.
- La voz se pide a Microsoft (edge-tts) y se guarda en `cache/`. Si el texto no cambia, no se vuelve a pedir. Solo
  se manda el texto de la narración, nunca datos de pacientes reales.
- Voz: `SICOMED_VOZ=es-MX-DaliaNeural` para voz de mujer; la predeterminada es `es-MX-JorgeNeural`.

## Datos de prueba del local

El 12/dic/2026 se cargaron datos de prueba en la base local, de todas las áreas de Farmacia, pasando por la API
como si alguien los capturara:

- recetas `PRUEBA-…` con expedientes 900xxx;
- surtidos de Hospitalización, sesiones de Quimio, cajas de Quirófano;
- devoluciones, pedidos, despachos y recepciones, altas, mermas, y entrada directa con estante `PENDIENTE`.

También hay un ejemplo de verificación con Intelisis: el 9/dic cuadra y el 10/dic tiene una diferencia de cada
tipo. Está en la copia local `intelisis_mov_farmacia_lote`, con folios desde 990001. Además se agregó el código de
barras de demostración `7501008491012` para la clave 010.000.0101.00.

Antes de cargar los datos se respaldó la base: `farmacia_antes_datos_prueba_20261212_1059.bak`, en el contenedor
`sqlserver`, carpeta `/var/opt/mssql/data/`.
