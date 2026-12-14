# Videos tutoriales de SICOMED

Videos narrados que muestran cómo se usa cada pantalla. Un navegador hace los pasos solo sobre el SICOMED **local**
con datos de prueba. Se ven un recuadro rojo (como en el manual ilustrado), un cursor y subtítulos, y una voz en
español de México narra.

Lo que se sube a git son **los guiones**: `comun.py` y `videos/*.py`. Los videos (`salida/`), la voz guardada
(`cache/`) y el entorno de Python (`.venv/`) no se suben. Cada quien los genera en su máquina.

## Estado

| # | Video | Guion | Estado |
|---|---|---|---|
| 01 | Ventanilla: Entrega con receta | `videos/ventanilla_entrega.py` | En revisión |
| 02 | Ventanilla: Recetas parciales | `videos/ventanilla_recetas_parciales.py` | En revisión |
| 03 | Ventanilla: Devoluciones | `videos/ventanilla_devoluciones.py` | En revisión |
| 04 | Hospitalización: mapa de camas y carrito | `videos/hospitalizacion_carrito.py` | En revisión |
| 05 | Quimioterapia | `videos/quimioterapia.py` | En revisión |
| 06 | Quirófano: cajas y catálogo | `videos/quirofano.py` | En revisión |
| 07 | Solicitudes a Almacén | `videos/solicitudes_almacen.py` | En revisión |
| 08 | Recepción de despachos | `videos/recepcion_despachos.py` | En revisión |
| 09 | Devolución de stock (alta) | `videos/devolucion_stock.py` | En revisión |
| 10 | Existencias | `videos/existencias.py` | En revisión |
| 11 | Caducados y mermas | `videos/caducados_mermas.py` | En revisión |
| 12 | Hojas de baja | `videos/hojas_de_baja.py` | En revisión |
| 13 | Baja en Intelisis | `videos/baja_intelisis.py` | En revisión |
| 14 | Trazabilidad | `videos/trazabilidad.py` | En revisión |
| 15 | ¿Cómo devuelvo o cancelo? Cada caso | `videos/como_devuelvo.py` | En revisión |
| 16 | Tiempo real y a destiempo | `videos/tiempo_real_destiempo.py` | En revisión |
| 17 | Entrada directa | `videos/entrada_directa.py` | En revisión |
| 18 | Preguntas frecuentes (una tarjeta por pregunta) | `videos/preguntas_frecuentes.py` | En revisión |
| 19 | Reportes: cuáles hay y para qué sirven | `videos/reportes.py` | En revisión |
| 20 | Quimio: compartir frascos entre dos pacientes | `videos/quimio_compartir_frascos.py` | En revisión |

**Manual.** `manual_farmacia.py` genera `docs/manuales/Manual SICOMED Farmacia.pdf`: el manual completo de Farmacia (una
página por pantalla, pasos, "Ojo", el video de cada tema, casos especiales, preguntas frecuentes, reportes y glosario), con
capturas del local y nombres ficticios. Si cambia una pantalla, se corrige el texto en el script y se vuelve a generar:
`PYTHONPATH=. .venv/bin/python manual_farmacia.py`. Para una tarjeta de capítulo en un video: `v.capitulo("Pregunta 1", "texto")`.

Orden acordado: primero **Farmacia**, en el orden del manual `docs/manuales/Manual SICOMED Farmacia.pdf` (lo genera
`manual_farmacia.py`; reemplazó al manual ilustrado de despachadores). **Almacén y Supervisión todavía no**: van a tener ajustes.

**Privacidad.** La base local trae pacientes y médicos **reales** (espejo de Intelisis). `comun.py` cambia sus nombres
por nombres ficticios dentro del navegador del video (`PRIVACIDAD_JS`); la base no se toca. No abras en un video la
nota del médico ni PDFs que genere el backend: esos no pasan por el filtro.

**Volver a grabar.** Casi todos los guiones no guardan nada, o llegan a la confirmación y la cancelan. Los que sí
guardan: 01 (paciente y folio nuevos cada vez), 03 (devuelve 1 pieza de una entrega de prueba; ver el guion) y 04
(surte 1 pieza con S.S.E.).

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

Copia un guion de `videos/` y cambia los pasos. Empieza con
`with Video("02-nombre-del-archivo", titulo="Título que sale en la intro", modulo="Farmacia · Área") as v:`.
La intro (tarjeta de SICOMED con logo y narración) y el cierre se ponen solos.

Calidad: la página se dibuja a 1536×864 con zoom 1.25 y se graba cuadro por cuadro en 1920×1080 (Full HD). No se usa
la grabadora de Playwright porque comprime mucho y se ve pixeleado.

Los pasos disponibles:

- `v.ir("/farmacia/...")` abre una pantalla.
- `v.decir("texto", en="selector")` narra con subtítulo y, si se da `en`, resalta eso mientras habla.
- `v.clic("selector")` da clic con el cursor visible.
- `v.escribir("selector", "texto", enter=True)` escribe letra por letra.
- `v.pausa(segundos)` espera.

Recomendaciones:

- Antes de grabar, revisa el recorrido con capturas: es más barato que grabar y descubrir el error al final.
- Usa folio y expediente nuevos en cada corrida (ver `FOLIO` y `EXPEDIENTE` en el 01) para poder volver a grabar: si se repite
  el paciente, SICOMED avisa que ya se le entregó y el guion se atora.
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
